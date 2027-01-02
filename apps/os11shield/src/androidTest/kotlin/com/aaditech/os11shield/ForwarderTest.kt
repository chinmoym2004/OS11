package com.aaditech.os11shield

import android.content.Context
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Positions in [Forwarder.stats]. */
internal const val RUNNING = 0
internal const val TCP_TOTAL = 2
internal const val UDP_TOTAL = 6
internal const val PROTECT_FAILED = 8
internal const val FORBIDDEN = 14

/** Whether this build was made with -Pos11.forwarder. */
internal fun hasForwarder(context: Context): Boolean =
    ZipFile(context.applicationInfo.sourceDir).use { it.getEntry("lib/${Build.SUPPORTED_ABIS[0]}/libos11forwarder.so") != null }

/**
 * Packets through the forwarder of this app's own build, without a VPN. The packet lab in
 * prototypes/packet-stack tests the same code in depth.
 */
class ForwarderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ours = FileDescriptor()

    /** Without a VPN there is no tunnel that a socket could fall back into. */
    private val vpn = object : VpnService() {
        override fun protect(socket: Int) = true
    }

    private val device: Inet4Address by lazy {
        NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }.filterIsInstance<Inet4Address>().first()
    }

    @Before
    fun onlyWithTheForwarder() = assumeTrue(hasForwarder(instrumentation.targetContext))

    @After
    fun stop() {
        if (ours.valid()) {
            onMain { Forwarder.stop() }
            assertTrue(Forwarder.stats().all { it == 0L })
            Os.close(ours)
        }
    }

    @Test
    fun carriesUdpBothWays() {
        open()
        DatagramSocket(0, device).use { server ->
            thread {
                val packet = DatagramPacket(ByteArray(2000), 2000)
                try {
                    server.receive(packet)
                    server.send(packet)
                } catch (_: SocketException) {
                    // The test failed and closed the server.
                }
            }
            val data = ByteArray(1400) { it.toByte() }
            send(ip(device, UDP, udp(server.localPort, data)))
            val answer = receive()
            assertEquals(UDP, answer[9].toInt())
            assertArrayEquals(data, answer.copyOfRange(28, answer.size))
            assertEquals(1, Forwarder.stats()[UDP_TOTAL])
        }
    }

    @Test
    fun connectsToAServerButNotToLoopback() {
        open()
        ServerSocket(0, 5, device).use { assertEquals("SYN ACK", 0x12, connect(device, it.localPort)) }
        assertEquals("RST ACK for port 0", 0x14, connect(device, 0))
        val stats = Forwarder.stats()
        assertEquals(listOf(1L, 1L), listOf(stats[TCP_TOTAL], stats[FORBIDDEN]))
        // gVisor drops packets to loopback without an answer.
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 5, loopback).use {
            it.soTimeout = 1_000
            sendSyn(loopback, it.localPort)
            assertThrows(SocketTimeoutException::class.java) { it.accept() }
        }
        assertEquals(1, Forwarder.stats()[TCP_TOTAL])
    }

    /** With redirect, apps could reach servers that listen only on this device. Only the packet lab has it. */
    @Test
    fun refusesRedirect() {
        open()
        onMain { Forwarder.stop() }
        assertEquals(-1, startDirectly(redirect = true))
        assertEquals(0, Forwarder.stats()[RUNNING])
    }

    /** The second tunnel must be closed and the first must go on. */
    @Test
    fun refusesASecondTunnel() {
        open()
        assertEquals(-1, startDirectly(redirect = false))
        ServerSocket(0, 5, device).use { assertEquals(0x12, connect(device, it.localPort)) }
    }

    private fun open() {
        val theirs = FileDescriptor()
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_SEQPACKET, 0, ours, theirs)
        val tunnel = ParcelFileDescriptor.dup(theirs)
        Os.close(theirs)
        assertTrue(onMain { Forwarder.open(vpn, tunnel) })
    }

    /** Calls the native function itself, and checks that it closes the tunnel it refuses. */
    private fun startDirectly(redirect: Boolean): Int {
        val near = FileDescriptor()
        val far = FileDescriptor()
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_SEQPACKET, 0, near, far)
        val tunnel = ParcelFileDescriptor.dup(far)
        Os.close(far)
        val start = Forwarder::class.java.getDeclaredMethod(
            "start", VpnService::class.java, Int::class.java, Int::class.java, Boolean::class.java, Int::class.java,
        ).apply { isAccessible = true }
        val result = try {
            onMain { start.invoke(Forwarder, vpn, tunnel.detachFd(), Forwarder.MTU, redirect, 30) as Int }
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
        val poll = StructPollfd().apply { fd = near }
        assertEquals("the refused tunnel is still open", 1, Os.poll(arrayOf(poll), 1_000))
        assertFalse(poll.revents.toInt() and OsConstants.POLLHUP == 0)
        Os.close(near)
        return result
    }

    /** The TCP flags of the answer to a connection attempt. */
    private fun connect(to: InetAddress, port: Int): Int {
        sendSyn(to, port)
        while (true) {
            val answer = receive()
            if (answer[9].toInt() == TCP && ByteBuffer.wrap(answer).getShort(20) == port.toShort()) return answer[33].toInt()
        }
    }

    private fun sendSyn(to: InetAddress, port: Int) {
        val syn = ByteBuffer.allocate(20).putShort(CLIENT_PORT).putShort(port.toShort()).putInt(1000).putInt(0)
            .put(0x50).put(2).putShort(-1).putInt(0).array()
        send(ip(to, TCP, syn))
    }

    private fun udp(port: Int, data: ByteArray): ByteArray = ByteBuffer.allocate(8 + data.size)
        .putShort(CLIENT_PORT).putShort(port.toShort()).putShort((8 + data.size).toShort()).putShort(0).put(data).array()

    private fun ip(to: InetAddress, protocol: Int, body: ByteArray): ByteArray {
        val client = byteArrayOf(192.toByte(), 0, 2, 1)
        val at = if (protocol == TCP) 16 else 6
        val pseudo = client + to.address + byteArrayOf(0, protocol.toByte(), (body.size shr 8).toByte(), body.size.toByte())
        ByteBuffer.wrap(body).putShort(at, checksum(pseudo + body))
        val header = ByteBuffer.allocate(20).putShort(0x4500).putShort((20 + body.size).toShort()).putInt(0)
            .put(64).put(protocol.toByte()).putShort(0).put(client).put(to.address)
        header.putShort(10, checksum(header.array()))
        return header.array() + body
    }

    private fun checksum(bytes: ByteArray): Short {
        var sum = 0
        for (i in bytes.indices) sum += (bytes[i].toInt() and 255) shl if (i % 2 == 0) 8 else 0
        while (sum > 0xffff) sum = (sum and 0xffff) + (sum shr 16)
        return sum.inv().toShort()
    }

    private fun send(packet: ByteArray) = assertEquals(packet.size, Os.write(ours, packet, 0, packet.size))

    private fun receive(): ByteArray {
        val poll = StructPollfd().apply { fd = ours; events = OsConstants.POLLIN.toShort() }
        assertEquals("no answer", 1, Os.poll(arrayOf(poll), 5_000))
        val buffer = ByteArray(2000)
        return buffer.copyOf(Os.read(ours, buffer, 0, buffer.size))
    }

    private fun <T> onMain(run: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(run) }
        return checkNotNull(result).getOrThrow()
    }

    private companion object {
        const val TCP = 6
        const val UDP = 17
        const val CLIENT_PORT: Short = 30001
    }
}

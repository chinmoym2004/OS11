package com.aaditech.os11.packetlab

import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Sockets of this app through a real VPN interface, the forwarder and back to servers on loopback. */
@RunWith(Parameterized::class)
class ForwardingTest(private val stack: String) {
    private val lab = Lab(stack)
    private val servers = Servers()

    @Before fun start() = lab.startTestNetworks(udpIdleSeconds = 3)

    @After fun end() {
        lab.close()
        servers.close()
    }

    private fun InputStream.exactly(n: Int): ByteArray {
        val out = ByteArray(n)
        var at = 0
        while (at < n) {
            val read = read(out, at, n - at)
            if (read < 0) throw IOException("ended after $at of $n bytes")
            at += read
        }
        return out
    }

    private fun tcpEcho(to: InetAddress, on: InetAddress) {
        val data = Random(1).nextBytes(8 shl 20)
        connect(to, servers.tcpEcho(on)).use { socket ->
            val writer = thread { socket.getOutputStream().write(data) }
            assertArrayEquals(data, socket.getInputStream().exactly(data.size))
            writer.join()
        }
        assertEquals(data.size.toLong(), lab.stat(BYTES_UP))
        assertEquals(data.size.toLong(), lab.stat(BYTES_DOWN))
        waitFor("the connection to be forgotten", 20) { lab.stat(TCP_OPEN) == 0L }
    }

    @Test fun tcpEcho4() = tcpEcho(TEST_4, LOOPBACK_4)

    @Test fun tcpEcho6() = tcpEcho(TEST_6, LOOPBACK_6)

    /** A client that sends without end must stall while the server does not read, and lose nothing. */
    @Test fun slowServerStallsTheClient() {
        val read = CountDownLatch(1)
        val digest = MessageDigest.getInstance("SHA-256")
        val received = AtomicLong()
        val done = CountDownLatch(1)
        val port = servers.tcp(LOOPBACK_4) { socket ->
            read.await()
            val buffer = ByteArray(65536)
            while (true) {
                val n = socket.getInputStream().read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                received.addAndGet(n.toLong())
            }
            done.countDown()
        }
        val sent = MessageDigest.getInstance("SHA-256")
        val chunk = Random(2).nextBytes(65536)
        var total = 0L
        SocketChannel.open(InetSocketAddress(TEST_4, port)).use { channel ->
            channel.configureBlocking(false)
            var lastProgress = System.nanoTime()
            while (System.nanoTime() - lastProgress < 1_500_000_000 && total < 256L shl 20) {
                val n = channel.write(ByteBuffer.wrap(chunk))
                if (n > 0) {
                    sent.update(chunk, 0, n)
                    total += n
                    lastProgress = System.nanoTime()
                } else {
                    Thread.sleep(5)
                }
            }
            assertTrue("Nothing stopped the client: $total bytes", total < 64L shl 20)
            // Others are not held up.
            connect(TEST_4, servers.tcpEcho(LOOPBACK_4)).use {
                it.getOutputStream().write(7)
                assertEquals(7, it.getInputStream().read())
            }
            read.countDown()
            channel.shutdownOutput()
            assertTrue(done.await(20, TimeUnit.SECONDS))
        }
        assertEquals(total, received.get())
        assertArrayEquals(sent.digest(), digest.digest())
    }

    @Test fun slowClientStallsTheServer() {
        val written = AtomicLong()
        val size = 128 shl 20
        val port = servers.tcp(LOOPBACK_4) { socket ->
            val chunk = ByteArray(65536)
            while (written.get() < size) {
                socket.getOutputStream().write(chunk)
                written.addAndGet(chunk.size.toLong())
            }
        }
        connect(TEST_4, port).use { socket ->
            Thread.sleep(2000)
            val stalled = written.get()
            Thread.sleep(500)
            assertEquals("The server never stalled", stalled, written.get())
            assertTrue("$stalled bytes", stalled < 64 shl 20)
            var total = 0L
            val buffer = ByteArray(65536)
            while (true) {
                val n = socket.getInputStream().read(buffer)
                if (n < 0) break
                total += n
            }
            assertEquals(size.toLong(), total)
        }
    }

    /** The client ends its half first and still gets the answer. */
    @Test fun clientHalfClose() {
        val port = servers.tcp(LOOPBACK_4) { socket ->
            val request = socket.getInputStream().readBytes()
            Thread.sleep(300)
            socket.getOutputStream().write(MessageDigest.getInstance("SHA-256").digest(request))
        }
        val request = Random(3).nextBytes(300_000)
        connect(TEST_4, port).use {
            it.getOutputStream().write(request)
            it.shutdownOutput()
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(request), it.getInputStream().readBytes())
        }
    }

    /** The server ends its half first and still gets the rest. */
    @Test fun serverHalfClose() {
        val request = Random(4).nextBytes(300_000)
        val received = CountDownLatch(1)
        val port = servers.tcp(LOOPBACK_4) { socket ->
            socket.shutdownOutput()
            assertArrayEquals(request, socket.getInputStream().readBytes())
            received.countDown()
        }
        connect(TEST_4, port).use {
            assertEquals(-1, it.getInputStream().read())
            it.getOutputStream().write(request)
            it.shutdownOutput()
            assertTrue(received.await(10, TimeUnit.SECONDS))
        }
    }

    @Test fun closedPortIsRefused() {
        for ((test, loopback) in listOf(TEST_4 to LOOPBACK_4, TEST_6 to LOOPBACK_6)) {
            val port = java.net.ServerSocket(0, 1, loopback).use { it.localPort }
            val start = System.nanoTime()
            assertThrows(ConnectException::class.java) { connect(test, port) }
            assertTrue("Refused too late", System.nanoTime() - start < 2_000_000_000)
        }
    }

    private fun Socket.reset() {
        setSoLinger(true, 0)
        close()
    }

    @Test fun resetsAreNotMistakenForAnEnd() {
        val port = servers.tcp(LOOPBACK_4) {
            it.getInputStream().read()
            it.reset()
        }
        connect(TEST_4, port).use {
            it.getOutputStream().write(1)
            assertThrows(IOException::class.java) { assertNotEquals("An orderly end", -1, it.getInputStream().read()) }
        }

        val seen = CountDownLatch(1)
        val other = servers.tcp(LOOPBACK_4) {
            it.getInputStream().read()
            assertThrows(IOException::class.java) { it.getInputStream().read() }
            seen.countDown()
        }
        connect(TEST_4, other).run {
            getOutputStream().write(1)
            Thread.sleep(200)
            reset()
        }
        assertTrue("The server saw no reset", seen.await(10, TimeUnit.SECONDS))
    }

    private fun DatagramSocket.exchange(data: ByteArray, to: InetAddress, port: Int): ByteArray {
        send(DatagramPacket(data, data.size, to, port))
        val answer = DatagramPacket(ByteArray(65535), 65535)
        receive(answer)
        assertEquals(InetSocketAddress(to, port), answer.socketAddress)
        return answer.data.copyOf(answer.length)
    }

    private fun client() = DatagramSocket().apply { soTimeout = 3000 }

    @Test fun udpEcho() {
        for ((test, loopback) in listOf(TEST_4 to LOOPBACK_4, TEST_6 to LOOPBACK_6)) {
            val port = servers.udpEcho(loopback)
            val clients = List(20) { client() }
            for (size in listOf(1, 100, 1400, 0)) {
                clients.forEachIndexed { i, socket ->
                    val data = Random(i * 10_000 + size).nextBytes(size)
                    assertArrayEquals(data, socket.exchange(data, test, port))
                }
            }
            clients.forEach { it.close() }
        }
        assertEquals(40, lab.stat(UDP_TOTAL))
    }

    /** One socket, one port, two servers. Every answer must come from the server that was asked. */
    @Test fun udpAnswersKeepTheirAddress() {
        val port = servers.udpEcho(LOOPBACK_4)
        client().use { socket ->
            for (last in listOf(10, 11, 10, 12)) {
                val to = InetAddress.getByName("192.0.2.$last")
                assertArrayEquals(byteArrayOf(last.toByte()), socket.exchange(byteArrayOf(last.toByte()), to, port))
            }
        }
        assertEquals(3, lab.stat(UDP_TOTAL))
    }

    /** Sizes around the 1500-byte MTU and far above it. These need IP fragments both ways. */
    private fun largeUdp(to: InetAddress, on: InetAddress, sizes: List<Int>) {
        val port = servers.udpEcho(on)
        client().use { socket ->
            for (size in sizes) {
                val data = Random(size).nextBytes(size)
                try {
                    assertArrayEquals(data, socket.exchange(data, to, port))
                } catch (e: SocketTimeoutException) {
                    throw AssertionError("$size bytes got no answer", e)
                }
            }
        }
    }

    @Test fun largeUdp4() = largeUdp(TEST_4, LOOPBACK_4, listOf(1472, 1476, 4000, 20_000, 60_000))

    // gVisor's fdbased link drops an IPv4 fragment that carries fewer than 4 bytes.
    @Test fun udp4WithTinyLastFragment() = knownGap(stack == "gvisor", "$stack: IPv4 UDP of 1473 to 1475 bytes") {
        for (size in 1473..1475) largeUdp(TEST_4, LOOPBACK_4, listOf(size))
    }

    // smoltcp cannot join IPv6 fragments.
    @Test fun largeUdp6() = knownGap(stack == "smoltcp", "$stack: IPv6 UDP above 1452 bytes") {
        largeUdp(TEST_6, LOOPBACK_6, listOf(1452, 1453, 4000, 20_000, 60_000))
    }

    @Test fun idleUdpIsForgotten() {
        val port = servers.udpEcho(LOOPBACK_4)
        client().use { socket ->
            socket.exchange(byteArrayOf(1), TEST_4, port)
            assertEquals(1, lab.stat(UDP_OPEN))
            waitFor("the flow to expire", 8) { lab.stat(UDP_OPEN) == 0L }
            socket.exchange(byteArrayOf(2), TEST_4, port)
            assertEquals(2, lab.stat(UDP_TOTAL))
        }
    }

    @Test fun connectionsBeyondTheLimitAreRefused() {
        val port = servers.tcpEcho(LOOPBACK_4)
        val open = mutableListOf<Socket>()
        var refused = 0
        repeat(530) {
            try {
                open += connect(TEST_4, port)
            } catch (_: ConnectException) {
                refused++
            }
        }
        assertEquals(512, open.size)
        assertEquals(18, refused)
        assertTrue(lab.stat(TCP_OVER_LIMIT) >= 18)
        open.forEachIndexed { i, socket -> socket.getOutputStream().write(i % 251) }
        open.forEachIndexed { i, socket -> assertEquals(i % 251, socket.getInputStream().read()) }
        open.forEach { it.close() }
        waitFor("room for new connections", 20) { lab.stat(TCP_OPEN) == 0L }
        connect(TEST_4, port).close()
    }

    @Test fun stopEndsEverythingAndStartWorksAgain() {
        val port = servers.tcp(LOOPBACK_4) { socket ->
            // Stopping resets the connections, so the echo ends with an error.
            try {
                socket.getInputStream().copyTo(socket.getOutputStream())
            } catch (_: IOException) {
            }
        }
        var before = 0L
        repeat(6) { round ->
            val socket = connect(TEST_4, port)
            socket.getOutputStream().write(round)
            assertEquals(round, socket.getInputStream().read())
            client().use { it.exchange(byteArrayOf(1), TEST_4, servers.udpEcho(LOOPBACK_4)) }
            lab.service.stop()
            assertThrows(IOException::class.java) { if (socket.getInputStream().read() == -1) throw IOException("ended") }
            socket.close()
            // The first round leaves descriptors that the runtime opens once.
            val descriptors = lab.service.usage()[3]
            if (round == 0) before = descriptors
            if (round > 0) assertTrue("Descriptors grew from $before to $descriptors", descriptors <= before)
            lab.startTestNetworks()
        }
    }

    @Test fun pingsGetNoInventedAnswer() {
        for (command in listOf("ping -c 1 -W 1 192.0.2.10", "ping6 -c 1 -W 1 2001:db8::10")) {
            assertNotEquals(command, 0, Runtime.getRuntime().exec(command.split(" ").toTypedArray()).waitFor())
        }
        assertTrue(lab.stat(PINGS_DROPPED) >= 2)
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun stacks() = listOf("gvisor", "smoltcp")
    }
}

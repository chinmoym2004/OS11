package com.aaditech.os11.packetlab

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Packets that Android's own sockets would never send, written straight into the forwarder. */
@RunWith(Parameterized::class)
class PacketTest(private val stack: String) {
    private val lab = Lab(stack)
    private val servers = Servers()
    private val ours = FileDescriptor()

    private fun start(testNetworks: Boolean) {
        // Without this Android refuses to protect the forwarder's sockets.
        assertNull("VPN consent is missing", VpnService.prepare(instrumentation.targetContext))
        val theirs = FileDescriptor()
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_SEQPACKET, 0, ours, theirs)
        ParcelFileDescriptor.dup(theirs).use { assertTrue(lab.service.startPackets(it, testNetworks)) }
        Os.close(theirs)
    }

    @After fun end() {
        lab.close()
        servers.close()
        if (ours.valid()) Os.close(ours)
    }

    private fun checksum(vararg parts: ByteArray): Int {
        var sum = 0L
        for (part in parts) for (i in part.indices) sum += (part[i].toInt() and 255) shl if (i % 2 == 0) 8 else 0
        while (sum > 0xffff) sum = (sum and 0xffff) + (sum shr 16)
        return sum.toInt().inv() and 0xffff
    }

    /** An IP packet with correct checksums. [before] holds IPv6 extension headers, the first of type [first]. */
    private fun ip(from: InetAddress, to: InetAddress, protocol: Int, body: ByteArray, before: ByteArray = byteArrayOf(), first: Int = protocol): ByteArray {
        val pseudo = from.address + to.address + byteArrayOf(0, protocol.toByte(), (body.size shr 8).toByte(), body.size.toByte())
        val at = if (protocol == TCP) 16 else 6
        val sum = checksum(pseudo, body)
        body[at] = (sum shr 8).toByte()
        body[at + 1] = sum.toByte()
        val length = body.size + before.size
        if (from.address.size == 16) {
            return ByteBuffer.allocate(40 + length).putInt(0x60000000).putShort(length.toShort()).put(first.toByte()).put(64)
                .put(from.address).put(to.address).put(before).put(body).array()
        }
        val packet = ByteBuffer.allocate(20 + length).put(0x45).put(0).putShort((20 + length).toShort()).putInt(0)
            .put(64).put(protocol.toByte()).putShort(0).put(from.address).put(to.address).put(body).array()
        fixHeader(packet)
        return packet
    }

    private fun fixHeader(packet: ByteArray) {
        val size = ((packet[0].toInt() and 15) * 4).coerceIn(20, packet.size)
        packet[10] = 0
        packet[11] = 0
        val sum = checksum(packet.copyOf(size))
        packet[10] = (sum shr 8).toByte()
        packet[11] = sum.toByte()
    }

    private fun syn(from: Int, to: Int): ByteArray = ByteBuffer.allocate(24).putShort(from.toShort()).putShort(to.toShort())
        .putInt(1000).putInt(0).put(0x60).put(2).putShort(-1).putInt(0).put(2).put(4).putShort(1400).array()

    private fun udp(from: Int, to: Int, data: ByteArray): ByteArray = ByteBuffer.allocate(8 + data.size)
        .putShort(from.toShort()).putShort(to.toShort()).putShort((8 + data.size).toShort()).putShort(0).put(data).array()

    private fun send(packet: ByteArray) = Os.write(ours, packet, 0, packet.size)

    /** Sends and throws answers away. The forwarder stops reading while nobody takes its answers. */
    private fun sendIgnoringAnswers(packet: ByteArray) {
        val buffer = ByteArray(65535)
        val poll = StructPollfd().apply { fd = ours; events = (OsConstants.POLLIN or OsConstants.POLLOUT).toShort() }
        do {
            assertEquals("The forwarder neither reads nor answers", 1, Os.poll(arrayOf(poll), 5000))
            if (poll.revents.toInt() and OsConstants.POLLIN != 0) Os.read(ours, buffer, 0, buffer.size)
        } while (poll.revents.toInt() and OsConstants.POLLOUT == 0)
        send(packet)
    }

    /** The next packet for which [wanted] holds, or null when none comes. */
    private fun receive(timeoutMs: Int = 1500, wanted: (ByteArray) -> Boolean = { true }): ByteArray? {
        val end = System.nanoTime() + timeoutMs * 1_000_000L
        val buffer = ByteArray(65535)
        while (true) {
            val left = ((end - System.nanoTime()) / 1_000_000).toInt()
            val poll = StructPollfd().apply { fd = ours; events = OsConstants.POLLIN.toShort() }
            if (left <= 0 || Os.poll(arrayOf(poll), left) == 0) return null
            val packet = buffer.copyOf(Os.read(ours, buffer, 0, buffer.size))
            if (wanted(packet)) return packet
        }
    }

    private fun port(packet: ByteArray, at: Int) =
        ((packet[at].toInt() and 255) shl 8) or (packet[at + 1].toInt() and 255)

    /** The TCP flags of the answer to a connection attempt. */
    private fun answer(from: InetAddress, to: InetAddress, fromPort: Int, toPort: Int): Int? {
        val header = if (from.address.size == 4) 20 else 40
        send(ip(from, to, TCP, syn(fromPort, toPort)))
        return receive { it.size >= header + 20 && it[if (header == 20) 9 else 6].toInt() == TCP && port(it, header + 2) == fromPort }
            ?.get(header + 13)?.toInt()
    }

    private fun assertStillForwards() {
        assertEquals(0x12, answer(CLIENT_4, TEST_4, 40001, servers.tcpEcho(LOOPBACK_4)))
        assertEquals(0x12, answer(CLIENT_6, TEST_6, 40002, servers.tcpEcho(LOOPBACK_6)))
    }

    @Test fun survivesDamagedPackets() {
        start(testNetworks = true)
        // Nothing listens on port 9 of loopback, so whatever gets through ends there.
        val good = listOf(
            ip(CLIENT_4, TEST_4, TCP, syn(5000, 9)), ip(CLIENT_6, TEST_6, TCP, syn(5000, 9)),
            ip(CLIENT_4, TEST_4, UDP, udp(5000, 9, ByteArray(40))), ip(CLIENT_6, TEST_6, UDP, udp(5000, 9, ByteArray(40))),
            ip(CLIENT_6, TEST_6, UDP, udp(5000, 9, ByteArray(40)), byteArrayOf(17, 0, 1, 4, 0, 0, 0, 0), 0),
        )
        val random = Random(20270101)
        var refused = 0
        repeat(PACKETS) { i ->
            var packet = good[i % good.size].copyOf()
            repeat(random.nextInt(1, 5)) {
                // Mostly in the headers, where the lengths and offsets are.
                packet[random.nextInt(if (random.nextInt(4) == 0) packet.size else minOf(packet.size, 60))] = random.nextInt().toByte()
            }
            if (random.nextInt(4) == 0) packet = packet.copyOf(random.nextInt(1, packet.size + 40))
            // Without this nearly every IPv4 packet would stop at the first check.
            if (packet.size >= 20 && packet[0].toInt() shr 4 == 4 && random.nextInt(4) != 0) fixHeader(packet)
            try {
                sendIgnoringAnswers(packet)
            } catch (_: ErrnoException) {
                refused++
            }
        }
        assertEquals("The forwarder closed its end", 0, refused)
        waitFor("the packets to be read") { lab.stat(PACKETS_IN) >= PACKETS / 2 }
        report("$PACKETS damaged packets: ${lab.stat(MALFORMED)} counted as malformed")
        assertTrue(lab.stat(MALFORMED) > 0)
        assertStillForwards()
    }

    @Test fun dropsPacketsWithWrongChecksums() {
        start(testNetworks = true)
        for ((client, test, loopback) in listOf(Triple(CLIENT_4, TEST_4, LOOPBACK_4), Triple(CLIENT_6, TEST_6, LOOPBACK_6))) {
            val packet = ip(client, test, UDP, udp(5001, servers.udpEcho(loopback), byteArrayOf(1, 2, 3, 4)))
            send(packet)
            assertNotNull(receive())
            packet[packet.size - 1] = 9
            send(packet)
            assertNull("A damaged datagram was forwarded", receive(500))
        }
    }

    /** An app must not reach servers through the tunnel that listen for this device only. */
    @Test fun loopbackIsOutOfReach() {
        start(testNetworks = false)
        val mapped = ByteArray(10) + byteArrayOf(-1, -1, 127, 0, 0, 1)
        val targets = listOf(
            CLIENT_4 to LOOPBACK_4, CLIENT_4 to InetAddress.getByName("127.9.9.9"), CLIENT_4 to InetAddress.getByName("0.0.0.0"),
            CLIENT_6 to LOOPBACK_6, CLIENT_6 to InetAddress.getByName("::"),
            CLIENT_6 to java.net.Inet6Address.getByAddress(null, mapped, -1),
        )
        ServerSocket(0, 50, InetAddress.getByName("::")).use { server ->
            server.soTimeout = 1000
            targets.forEachIndexed { i, (from, to) ->
                val flags = answer(from, to, 6000 + i, server.localPort)
                assertTrue("$to answered with flags $flags", flags == null || flags and 2 == 0)
                send(ip(from, to, UDP, udp(6000 + i, servers.udpEcho(LOOPBACK_4), byteArrayOf(1))))
                assertNull("$to answered over UDP", receive(300) { it[if (it[0].toInt() shr 4 == 4) 9 else 6].toInt() == UDP })
            }
            assertTrue(runCatching { server.accept() }.isFailure)
        }
    }

    /** The last fragment holds 1 to 4 bytes. It may also arrive first. */
    @Test fun ipv4TinyLastFragment() {
        start(testNetworks = true)
        val port = servers.udpEcho(LOOPBACK_4)
        for (tail in 1..4) for (lastFirst in listOf(false, true)) {
            val data = ByteArray(8 + tail) { (it + tail).toByte() }
            val whole = ip(CLIENT_4, TEST_4, UDP, udp(5003, port, data))
            val fragments = listOf(0 to 16, 16 to 16 + tail).map { (from, to) ->
                (whole.copyOf(20) + whole.copyOfRange(20 + from, 20 + to)).also {
                    it[3] = it.size.toByte()
                    it[5] = (tail * 2 + if (lastFirst) 1 else 0).toByte()
                    it[6] = if (from == 0) 0x20 else 0
                    it[7] = (from / 8).toByte()
                    fixHeader(it)
                }
            }
            for (fragment in if (lastFirst) fragments.reversed() else fragments) send(fragment)
            val answer = receive { it[9].toInt() == UDP }
            assertNotNull("A last fragment of $tail bytes was lost, sent first: $lastFirst", answer)
            assertArrayEquals(data, answer!!.copyOfRange(28, answer.size))
        }
    }

    /** Cuts good packets at every length, with the old length field and with a matching one. */
    @Test fun survivesShortPackets() {
        start(testNetworks = true)
        val port = servers.udpEcho(LOOPBACK_4)
        val packets = listOf(
            ip(CLIENT_4, TEST_4, UDP, udp(5004, port, ByteArray(8))), ip(CLIENT_4, TEST_4, TCP, syn(5005, port)),
            ip(CLIENT_6, TEST_6, UDP, udp(5006, port, ByteArray(8))), ip(CLIENT_6, TEST_6, TCP, syn(5007, port)),
        )
        for (packet in packets) for (size in 1 until packet.size) {
            val short = packet.copyOf(size)
            send(short)
            if (packet[0].toInt() == 0x45 && size >= 20) {
                short[3] = size.toByte()
                fixHeader(short)
                send(short)
            } else if (packet[0].toInt() == 0x60 && size >= 40) {
                short[5] = (size - 40).toByte()
                send(short)
            }
        }
        assertStillForwards()
        assertEquals("A cut packet became a UDP flow", 0, lab.stat(UDP_TOTAL))
        assertEquals("Data from a cut packet was forwarded", 0, lab.stat(BYTES_UP))
    }

    /** Connections that the server accepted and whose client then says nothing more. */
    private fun openUnfinished(count: Int) {
        // The forwarder may end these with a reset.
        val port = servers.tcp(LOOPBACK_4) {
            try {
                it.getInputStream().read()
            } catch (_: SocketException) {
            }
        }
        repeat(count) { send(ip(CLIENT_4, TEST_4, TCP, syn(20_000 + it, port))) }
        waitFor("$count unfinished connections") { lab.stat(TCP_OPEN) == count.toLong() }
        // The server accepted once the client gets its answer.
        repeat(count) { assertNotNull("No answer to a connection", receive { it[9].toInt() == TCP && it[33].toInt() == 0x12 }) }
    }

    @Test fun stopsWithUnfinishedConnections() {
        start(testNetworks = true)
        openUnfinished(32)
        val stop = thread { lab.service.stop() }
        stop.join(5000)
        assertFalse("Stopping hangs", stop.isAlive)
    }

    @Test fun unfinishedConnectionsFreeTheirSlots() {
        start(testNetworks = true)
        openUnfinished(32)
        waitFor("the slots to be free", 20) { lab.stat(TCP_OPEN) == 0L }
        assertStillForwards()
    }

    @Test fun portZeroIsForbidden() {
        start(testNetworks = true)
        send(ip(CLIENT_4, TEST_4, TCP, syn(5010, 0)))
        send(ip(CLIENT_4, TEST_4, UDP, udp(5011, 0, byteArrayOf(1))))
        waitFor("both to be refused") { lab.stat(FORBIDDEN) == 2L }
        assertStillForwards()
    }

    /** Nobody reads the answers to these packets. The forwarder may drop them or stop reading, not store them all. */
    @Test fun unreadAnswersUseLittleMemory() {
        start(testNetworks = true)
        val stray = ip(CLIENT_4, TEST_4, TCP, syn(5012, 80).also { it[13] = 0x10 })
        val before = lab.service.usage()[1]
        var sent = 0
        val writable = StructPollfd().apply { fd = ours; events = OsConstants.POLLOUT.toShort() }
        while (sent < 300_000 && Os.poll(arrayOf(writable), 500) == 1) {
            send(stray)
            sent++
        }
        val grown = lab.service.usage()[1] - before
        report("$sent packets with unread answers: $grown KiB more private dirty memory")
        assertTrue("$sent packets took $grown KiB", grown < 12_000)
        do { val answer = receive(200) } while (answer != null)
        assertStillForwards()
    }

    private fun sendsNoFlow(what: String, from: InetAddress, to: InetAddress, damage: (ByteArray, Int) -> Unit) {
        val port = servers.udpEcho(if (from == CLIENT_4) LOOPBACK_4 else LOOPBACK_6)
        // More than the flow limit, each from its own port.
        repeat(600) { i -> send(ip(from, to, UDP, udp(10_000 + i, port, byteArrayOf(1, 2, 3, 4))).also { damage(it, it.size - 12) }) }
        send(ip(from, to, UDP, udp(5008, port, byteArrayOf(5))))
        assertNotNull("No room for a good datagram after: $what", receive { it[if (from == CLIENT_4) 9 else 6].toInt() == UDP })
        assertEquals("More flows than the good one after: $what", 1, lab.stat(UDP_TOTAL))
    }

    private fun damagedUdpOpensNoFlow(from: InetAddress, to: InetAddress) {
        val faults = listOf<Pair<String, (ByteArray, Int) -> Unit>>(
            "a wrong checksum" to { packet, _ -> packet[packet.size - 1] = 9 },
            "a length field that is too large" to { packet, at -> packet[at + 5] = 13 },
            "a length field that is too small" to { packet, at -> packet[at + 5] = 7 },
        )
        for ((what, damage) in faults) {
            start(testNetworks = true)
            sendsNoFlow(what, from, to, damage)
            lab.service.stop()
            Os.close(ours)
        }
    }

    @Test fun damagedUdp4OpensNoFlow() = damagedUdpOpensNoFlow(CLIENT_4, TEST_4)

    @Test fun damagedUdp6OpensNoFlow() = damagedUdpOpensNoFlow(CLIENT_6, TEST_6)

    private fun sendWithoutChecksum(from: InetAddress, to: InetAddress, port: Int) = send(
        ip(from, to, UDP, udp(5009, port, byteArrayOf(1, 2))).also {
            it[it.size - 4] = 0
            it[it.size - 3] = 0
        },
    )

    /** On IPv4 a checksum of 0 means that there is none. */
    @Test fun udp4WithoutChecksum() {
        start(testNetworks = true)
        sendWithoutChecksum(CLIENT_4, TEST_4, servers.udpEcho(LOOPBACK_4))
        assertNotNull("IPv4 without a checksum was lost", receive { it[9].toInt() == UDP })
    }

    /** IPv6 requires one. */
    @Test fun udp6WithoutChecksum() = knownGap(stack == "smoltcp", "$stack: accepts UDP over IPv6 without a checksum") {
        start(testNetworks = true)
        sendWithoutChecksum(CLIENT_6, TEST_6, servers.udpEcho(LOOPBACK_6))
        assertNull("IPv6 without a checksum was answered", receive(500)?.size)
        assertEquals("It became a UDP flow", 0, lab.stat(UDP_TOTAL))
    }

    private fun assertDelivered(what: String, first: Int, before: ByteArray, port: Int) {
        send(ip(CLIENT_6, TEST_6, UDP, udp(5002, port, what.toByteArray()), before, first))
        val answer = receive { it[6].toInt() == UDP }
        assertNotNull("Not delivered: $what", answer)
        assertEquals(what, answer!!.decodeToString(48, answer.size))
    }

    @Test fun ipv6HopByHopHeader() {
        start(testNetworks = true)
        assertDelivered("hop-by-hop options", 0, byteArrayOf(17, 0, 1, 4, 0, 0, 0, 0), servers.udpEcho(LOOPBACK_6))
    }

    @Test fun ipv6DestinationOptions() = knownGap(stack == "smoltcp", "$stack: IPv6 destination options") {
        start(testNetworks = true)
        assertDelivered("destination options", 60, byteArrayOf(17, 0, 1, 4, 0, 0, 0, 0), servers.udpEcho(LOOPBACK_6))
    }

    @Test fun ipv6AtomicFragment() = knownGap(stack == "smoltcp", "$stack: IPv6 atomic fragments") {
        start(testNetworks = true)
        assertDelivered("a fragment header", 44, byteArrayOf(17, 0, 0, 0, 0, 0, 0, 1), servers.udpEcho(LOOPBACK_6))
    }

    companion object {
        private const val TCP = 6
        private const val UDP = 17
        private const val PACKETS = 20_000
        private val CLIENT_4 = InetAddress.getByName(LabVpnService.ADDRESS_4)
        private val CLIENT_6 = InetAddress.getByName(LabVpnService.ADDRESS_6)

        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun stacks() = listOf("gvisor", "smoltcp")
    }
}

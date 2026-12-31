package com.aaditech.os11.packetlab

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Prints numbers. It fails only when something does not work at all. */
@RunWith(Parameterized::class)
class MeasurementTest(private val stack: String) {
    private val lab = if (stack == "direct") null else Lab(stack)
    private val servers = Servers()
    private val target: InetAddress = if (lab == null) LOOPBACK_4 else TEST_4

    @After fun end() {
        lab?.close()
        servers.close()
    }

    private fun say(what: String) = report("$stack: $what")

    private fun usage(): LongArray = lab?.service?.usage() ?: LongArray(4)

    /** Moves data for [SECONDS] and gives Mbit/s and forwarder CPU ms per MB. */
    private fun rate(transfer: (Long) -> Long): String {
        val cpu = usage()[2]
        val packets = lab?.stat(PACKETS_IN) ?: 0
        val start = System.nanoTime()
        val bytes = transfer(start + SECONDS * 1_000_000_000L)
        val seconds = (System.nanoTime() - start) / 1e9
        val rate = "%.0f Mbit/s".format(bytes * 8 / seconds / 1e6)
        if (lab == null) return rate
        return "%s, %.2f CPU ms/MB, %.0f packets read per MB"
            .format(rate, (usage()[2] - cpu) / (bytes / 1e6), (lab.stat(PACKETS_IN) - packets) / (bytes / 1e6))
    }

    private fun receiveUntil(socket: Socket, end: Long): Long {
        val buffer = ByteArray(65536)
        var total = 0L
        while (System.nanoTime() < end) total += socket.getInputStream().read(buffer).also { check(it > 0) }
        return total
    }

    @Test fun speed() {
        lab?.startTestNetworks()
        val chunk = ByteArray(65536)
        val source = servers.tcp(LOOPBACK_4) { while (true) runCatching { it.getOutputStream().write(chunk) }.getOrElse { return@tcp } }
        val sink = servers.tcp(LOOPBACK_4) { socket ->
            var total = 0L
            val buffer = ByteArray(65536)
            while (true) total += socket.getInputStream().read(buffer).also { if (it < 0) return@tcp socket.getOutputStream().write(java.nio.ByteBuffer.allocate(8).putLong(total).array()) }
        }
        repeat(ROUNDS) {
            say("download " + rate { end -> connect(target, source).use { receiveUntil(it, end) } })
            say("upload " + rate { end ->
                connect(target, sink).use { socket ->
                    while (System.nanoTime() < end) socket.getOutputStream().write(chunk)
                    socket.shutdownOutput()
                    java.nio.ByteBuffer.wrap(socket.getInputStream().readBytes()).long
                }
            })
        }

        val echo = servers.tcpEcho(LOOPBACK_4)
        connect(target, echo).use { socket ->
            say("TCP round trip " + quantiles(2000) { socket.getOutputStream().write(1); socket.getInputStream().read() })
        }
        say("connect " + quantiles(200) { connect(target, echo).close() })
        val udp = servers.udpEcho(LOOPBACK_4)
        DatagramSocket().use { socket ->
            socket.soTimeout = 3000
            val packet = DatagramPacket(ByteArray(1200), 1200, target, udp)
            say("UDP round trip " + quantiles(2000) { socket.send(packet); socket.receive(packet) })
        }
    }

    private fun quantiles(times: Int, block: () -> Unit): String {
        val micros = LongArray(times) {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1000
        }.sorted()
        return "p50 ${micros[times / 2]} us, p95 ${micros[times * 95 / 100]} us"
    }

    @Test fun memory() {
        val lab = lab ?: return
        fun memory(what: String) = usage().let { say("memory $what: ${it[0]} KiB proportional, ${it[1]} KiB private dirty") }
        memory("before start")
        lab.startTestNetworks()
        Thread.sleep(1000)
        memory("idle")
        fun idleCpu(what: String) {
            val before = usage()[2]
            Thread.sleep(5000)
            say("CPU over 5 s, $what: ${usage()[2] - before} ms")
        }
        idleCpu("no connections")
        val echo = servers.tcpEcho(LOOPBACK_4)
        val open = List(200) { connect(TEST_4, echo).apply { getOutputStream().write(1); getInputStream().read() } }
        memory("200 connections")
        idleCpu("200 connections")
        open.forEach { it.close() }
        waitFor("the connections to end", 20) { lab.stat(TCP_OPEN) == 0L }
        val chunk = ByteArray(65536)
        val source = servers.tcp(LOOPBACK_4) { while (true) runCatching { it.getOutputStream().write(chunk) }.getOrElse { return@tcp } }
        var peak = 0L
        val sockets = List(8) { connect(TEST_4, source) }
        val end = System.nanoTime() + 3_000_000_000L
        val readers = sockets.map { Thread { receiveUntil(it, end) }.apply { start() } }
        while (System.nanoTime() < end) peak = maxOf(peak, usage()[1]).also { Thread.sleep(100) }
        readers.forEach { it.join() }
        sockets.forEach { it.close() }
        say("memory peak with 8 downloads: $peak KiB private dirty")
        Thread.sleep(2000)
        memory("afterwards")
        assertTrue(peak > 0)
    }

    companion object {
        private const val SECONDS = 3
        private const val ROUNDS = 3

        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun stacks() = listOf("direct", "gvisor", "smoltcp")
    }
}

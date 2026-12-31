package com.aaditech.os11.packetlab

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

const val RUNNING = 0
const val TCP_OPEN = 1
const val TCP_OVER_LIMIT = 3
const val UDP_OPEN = 5
const val UDP_TOTAL = 6
const val PROTECT_FAILED = 8
const val PACKETS_IN = 9
const val MALFORMED = 10
const val BYTES_UP = 11
const val BYTES_DOWN = 12
const val PINGS_DROPPED = 13
const val FORBIDDEN = 14

/** Addresses that exist only behind the forwarder. It leads them to loopback. */
val TEST_4: InetAddress = InetAddress.getByName("192.0.2.10")
val TEST_6: InetAddress = InetAddress.getByName("2001:db8::10")
val LOOPBACK_4: InetAddress = InetAddress.getByName("127.0.0.1")
val LOOPBACK_6: InetAddress = InetAddress.getByName("::1")

val instrumentation get() = InstrumentationRegistry.getInstrumentation()

fun shell(command: String): String =
    ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
        .use { it.readBytes().decodeToString() }

/** Written to the output of `am instrument -r`. */
fun report(line: String) = instrumentation.sendStatus(0, Bundle().apply { putString("lab", line) })

/**
 * Runs [check]. Where [expected] is true the stack is known to fail it, so it must fail: a gap that
 * closes, or one that appears elsewhere, turns the test red.
 */
fun knownGap(expected: Boolean, what: String, check: () -> Unit) {
    if (!expected) return check()
    val failure = try {
        check()
        null
    } catch (e: AssertionError) {
        e
    }
    if (failure == null) throw AssertionError("The known gap has closed: $what")
    report("KNOWN GAP $what (${failure.message})")
}

fun waitFor(what: String, seconds: Int = 10, condition: () -> Boolean) {
    val end = SystemClock.elapsedRealtime() + seconds * 1000
    while (!condition()) {
        assertTrue("Timed out: $what", SystemClock.elapsedRealtime() < end)
        Thread.sleep(20)
    }
}

/** The forwarder's process, new for every test. */
class Lab(val stack: String) : Closeable {
    private val context: Context = instrumentation.targetContext
    private val gone = CountDownLatch(1)
    private val connected = CountDownLatch(1)
    private lateinit var binder: IBinder
    val service: ILab by lazy { ILab.Stub.asInterface(binder) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            binder = service
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) = Unit
    }

    init {
        shell("cmd appops set ${context.packageName} ACTIVATE_VPN allow")
        val intent = Intent(context, LabVpnService::class.java).setAction(LabVpnService.ACTION_LAB)
        assertTrue(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        assertTrue(connected.await(10, TimeUnit.SECONDS))
        binder.linkToDeath({ gone.countDown() }, 0)
        service.load(stack)
    }

    fun startTestNetworks(udpIdleSeconds: Int = 30) {
        assertNull("VPN consent is missing", VpnService.prepare(context))
        assertTrue(service.startTestNetworks(udpIdleSeconds))
        waitForRoute(TEST_4, LabVpnService.ADDRESS_4)
        waitForRoute(TEST_6, LabVpnService.ADDRESS_6)
    }

    fun startAllTraffic() {
        assertNull("VPN consent is missing", VpnService.prepare(context))
        assertTrue(service.startAllTraffic())
        waitForRoute(InetAddress.getByName("10.0.2.2"), LabVpnService.ADDRESS_4)
        // Clients drop their connections when the default network changes under them.
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        waitFor("the VPN to become the default network") {
            connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                ?.run { hasTransport(NetworkCapabilities.TRANSPORT_VPN) && hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } == true
        }
    }

    /** Connecting a UDP socket sends nothing, but it does choose the route. */
    private fun waitForRoute(to: InetAddress, from: String) = waitFor("route to $to") {
        try {
            DatagramSocket().use { it.connect(to, 9); it.localAddress == InetAddress.getByName(from) }
        } catch (_: IOException) {
            false
        } catch (_: java.io.UncheckedIOException) {
            false
        }
    }

    fun stat(index: Int) = service.stats()[index]

    override fun close() {
        if (binder.isBinderAlive) {
            assertTrue("The forwarder died", service.stats().let { it[RUNNING] == 1L || it.all { v -> v == 0L } })
            service.exit()
        }
        context.unbindService(connection)
        assertTrue(gone.await(10, TimeUnit.SECONDS))
    }
}

/** Servers on this device's loopback. Failures in them surface when the test ends. */
class Servers : Closeable {
    private val open = Collections.synchronizedList(mutableListOf<Closeable>())
    private val failures = Collections.synchronizedList(mutableListOf<Throwable>())

    @Volatile private var closing = false

    private fun guarded(block: () -> Unit) = thread {
        try {
            block()
        } catch (e: Throwable) {
            if (!closing) failures += e
        }
    }

    fun tcp(on: InetAddress, serve: (Socket) -> Unit): Int {
        val server = ServerSocket(0, 1024, on).also { open += it }
        guarded {
            while (true) {
                val socket = server.accept().also { open += it }
                guarded { socket.use(serve) }
            }
        }
        return server.localPort
    }

    fun tcpEcho(on: InetAddress) = tcp(on) { it.getInputStream().copyTo(it.getOutputStream(), 65536) }

    fun udpEcho(on: InetAddress): Int {
        val socket = DatagramSocket(0, on).also { open += it }
        socket.receiveBufferSize = 1 shl 20
        guarded {
            val packet = DatagramPacket(ByteArray(65535), 65535)
            while (true) {
                packet.length = 65535
                socket.receive(packet)
                socket.send(packet)
            }
        }
        return socket.localPort
    }

    override fun close() {
        closing = true
        synchronized(open) { for (item in open) try { item.close() } catch (_: IOException) { } }
        failures.firstOrNull()?.let { throw AssertionError("A test server failed", it) }
    }
}

fun connect(to: InetAddress, port: Int, timeoutMs: Int = 10_000) = Socket().apply {
    try {
        soTimeout = 20_000
        tcpNoDelay = true
        connect(InetSocketAddress(to, port), timeoutMs)
    } catch (e: IOException) {
        close()
        throw e
    }
}

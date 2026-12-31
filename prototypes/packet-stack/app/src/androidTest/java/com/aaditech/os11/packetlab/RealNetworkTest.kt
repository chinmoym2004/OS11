package com.aaditech.os11.packetlab

import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Everything the emulator sends goes through the tunnel. The forwarder's own sockets must leave
 * outside it, or nothing here works. The host runs ../echo.py.
 */
@RunWith(Parameterized::class)
class RealNetworkTest(stack: String) {
    private val lab = Lab(stack)
    private val host = InetAddress.getByName("10.0.2.2")
    private val port = InstrumentationRegistry.getArguments().getString("echoPort")?.toInt() ?: 0

    @Before fun start() = lab.startAllTraffic()

    @After fun end() = lab.close()

    @Test fun hostEchoesTcpAndUdp() {
        assumeTrue("No host server: pass -e echoPort", port != 0)
        val data = Random(5).nextBytes(4 shl 20)
        connect(host, port).use { socket ->
            val writer = thread { socket.getOutputStream().write(data); socket.shutdownOutput() }
            assertArrayEquals(data, socket.getInputStream().readBytes())
            writer.join()
        }
        assertTrue("The traffic went around the tunnel", lab.stat(BYTES_DOWN) >= data.size)
        DatagramSocket().use { socket ->
            socket.soTimeout = 5000
            val sent = data.copyOf(1200)
            val answer = DatagramPacket(ByteArray(2000), 2000)
            socket.send(DatagramPacket(sent, sent.size, host, port))
            socket.receive(answer)
            assertArrayEquals(sent, answer.data.copyOf(answer.length))
        }
        assertEquals(0, lab.stat(PROTECT_FAILED))
    }

    @Test fun nameAndHttps() {
        val before = lab.stat(UDP_TOTAL)
        val connection = URL("https://example.com/").openConnection() as HttpsURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        assertEquals(200, connection.responseCode)
        assertTrue(connection.inputStream.readBytes().isNotEmpty())
        assertTrue("No lookup in the tunnel", lab.stat(UDP_TOTAL) > before)
        assertTrue(lab.stat(BYTES_DOWN) > 1000)
    }

    @Test fun quic() {
        assumeTrue("HttpEngine needs Android 14", Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = HttpEngine.Builder(context).setEnableQuic(true).addQuicHint(QUIC_HOST, 443, 443).build()
        val executor = Executors.newSingleThreadExecutor()
        // The engine races QUIC against TCP, so a first answer over HTTP/2 is not a failure.
        val protocols = (1..5).map {
            val protocol = CompletableFuture<String>()
            engine.newUrlRequestBuilder("https://$QUIC_HOST/", executor, Request(protocol)).build().start()
            protocol.get(20, TimeUnit.SECONDS)
        }
        engine.shutdown()
        executor.shutdown()
        report("${lab.stack}: $protocols")
        assertTrue("$protocols", "h3" in protocols)
        assertTrue("The traffic went around the tunnel", lab.stat(UDP_TOTAL) >= 2 && lab.stat(BYTES_DOWN) > 1000)
    }

    private class Request(private val protocol: CompletableFuture<String>) : UrlRequest.Callback {
        override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) = request.followRedirect()

        override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) = request.read(ByteBuffer.allocateDirect(65536))

        override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
            buffer.clear()
            request.read(buffer)
        }

        override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
            protocol.complete(info.negotiatedProtocol)
        }

        override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
            protocol.completeExceptionally(error)
        }

        override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
            protocol.cancel(false)
        }
    }

    companion object {
        private const val QUIC_HOST = "cloudflare-quic.com"

        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun stacks() = listOf("gvisor", "smoltcp")
    }
}

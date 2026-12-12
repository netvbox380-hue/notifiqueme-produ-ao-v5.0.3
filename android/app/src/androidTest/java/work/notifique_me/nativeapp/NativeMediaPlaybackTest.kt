package work.notifique_me.nativeapp

import android.widget.VideoView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.api.NativeMediaPlayback
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Operational homologation of private video playback without a WebView.
 *
 * A real MP4 is served by an HTTP server bound to the device loopback. The
 * server requires the same Authorization header the native client keeps in
 * memory, advertises Accept-Ranges and answers byte-range requests with
 * 206 + Content-Range. The platform VideoView is bound through the production
 * [bindProtectedMedia] helper, so headers, metadata and seek requests follow
 * the same code path used by the Inbox and History players.
 */
@RunWith(AndroidJUnit4::class)
class NativeMediaPlaybackTest {

    @Test
    fun privateVideoPlaysWithInMemoryAuthorizationAndByteRanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val asset = instrumentation.context.assets.open("private_media.mp4").use { it.readBytes() }
        assertTrue("fixture must be a real MP4", asset.size > 1_000)

        PrivateMediaServer(asset).use { server ->
            server.start()

            val prepared = CountDownLatch(1)
            var duration = 0
            var error: String? = null
            lateinit var view: VideoView

            instrumentation.runOnMainSync {
                view = VideoView(instrumentation.targetContext)
                view.bindProtectedMedia(
                    NativeMediaPlayback(
                        "http://127.0.0.1:${server.port}/api/media?fileKey=uploads/1/1/private.mp4",
                        mapOf("Authorization" to "Bearer native-test-token", "Cache-Control" to "no-store"),
                    ),
                )
                view.setOnPreparedListener { player ->
                    duration = player.duration
                    prepared.countDown()
                }
                view.setOnErrorListener { _, what, extra ->
                    error = "MediaPlayer error $what/$extra"
                    prepared.countDown()
                    true
                }
            }

            assertTrue("player prepared or reported an error", prepared.await(20, TimeUnit.SECONDS))
            assertNull(error, error)
            assertTrue("decoded duration must be positive", duration > 0)

            instrumentation.runOnMainSync { view.start() }
            assertTrue("player must reach the playing state", waitFor {
                var playing = false
                instrumentation.runOnMainSync { playing = view.isPlaying }
                playing
            })

            instrumentation.runOnMainSync { view.seekTo(duration / 2) }
            assertTrue("seek must request a byte range served with 206", waitFor {
                server.served.any { it.range != null && it.status == 206 && it.contentRange != null }
            })

            instrumentation.runOnMainSync { view.stopPlayback() }

            assertTrue(server.served.isNotEmpty())
            assertTrue(
                "every media request must carry the in-memory Authorization header",
                server.served.all { it.authorization == "Bearer native-test-token" },
            )
            assertEquals("no request may bypass the loopback server", 0, server.unauthenticated)
        }
    }

    @Test
    fun mediaServerRejectsRequestsWithoutAuthorizationAndServesExplicitRange() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val asset = instrumentation.context.assets.open("private_media.mp4").use { it.readBytes() }

        PrivateMediaServer(asset).use { server ->
            server.start()

            val denied = URL("http://127.0.0.1:${server.port}/api/media?fileKey=uploads/1/1/private.mp4")
                .openConnection() as HttpURLConnection
            denied.connectTimeout = 5_000
            denied.readTimeout = 5_000
            assertEquals(401, denied.responseCode)
            denied.disconnect()

            val ranged = URL("http://127.0.0.1:${server.port}/api/media?fileKey=uploads/1/1/private.mp4")
                .openConnection() as HttpURLConnection
            ranged.setRequestProperty("Authorization", "Bearer native-test-token")
            ranged.setRequestProperty("Range", "bytes=0-99")
            assertEquals(206, ranged.responseCode)
            assertEquals("bytes 0-99/${asset.size}", ranged.getHeaderField("Content-Range"))
            assertEquals("100", ranged.getHeaderField("Content-Length"))
            assertEquals("bytes", ranged.getHeaderField("Accept-Ranges"))
            val body = ranged.inputStream.use { it.readBytes() }
            assertEquals(100, body.size)
            assertTrue(body.contentEquals(asset.copyOfRange(0, 100)))
            ranged.disconnect()
        }
    }

    private fun waitFor(timeoutMs: Long = 15_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return condition()
    }

    private data class Served(
        val method: String,
        val authorization: String?,
        val range: String?,
        val status: Int,
        val contentRange: String?,
    )

    private class PrivateMediaServer(private val payload: ByteArray) : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        val port: Int get() = socket.localPort
        val served: MutableList<Served> = Collections.synchronizedList(mutableListOf())
        @Volatile var unauthenticated: Int = 0

        fun start() {
            pool.execute {
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        return@execute
                    }
                    pool.execute { client.use { handle(it) } }
                }
            }
        }

        private fun handle(client: Socket) {
            client.soTimeout = 10_000
            val input = BufferedInputStream(client.getInputStream())
            val requestLine = readLine(input) ?: return
            val method = requestLine.split(' ').firstOrNull() ?: "GET"
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val index = line.indexOf(':')
                if (index > 0) headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
            }

            val authorization = headers["authorization"]
            val range = headers["range"]
            val output = client.getOutputStream()

            if (authorization != "Bearer native-test-token") {
                unauthenticated++
                served += Served(method, authorization, range, 401, null)
                writeResponse(output, "401 Unauthorized", listOf("Content-Length" to "0"))
                return
            }

            var start = 0
            var end = payload.size - 1
            var partial = false
            if (range != null && range.startsWith("bytes=")) {
                val spec = range.removePrefix("bytes=").split(',').first()
                val bounds = spec.split('-', limit = 2)
                val first = bounds.getOrNull(0)?.trim()?.toIntOrNull()
                val last = bounds.getOrNull(1)?.trim()?.toIntOrNull()
                if (first != null) {
                    start = first.coerceIn(0, payload.size - 1)
                    end = (last ?: payload.size - 1).coerceIn(start, payload.size - 1)
                    partial = true
                } else if (last != null) {
                    start = (payload.size - last).coerceAtLeast(0)
                    partial = true
                }
            }

            val length = end - start + 1
            val contentRange = if (partial) "bytes $start-$end/${payload.size}" else null
            served += Served(method, authorization, range, if (partial) 206 else 200, contentRange)

            val responseHeaders = mutableListOf(
                "Content-Type" to "video/mp4",
                "Accept-Ranges" to "bytes",
                "Content-Length" to length.toString(),
            )
            if (contentRange != null) responseHeaders += "Content-Range" to contentRange
            writeResponse(
                output,
                if (partial) "206 Partial Content" else "200 OK",
                responseHeaders,
                if (method == "HEAD") null else payload.copyOfRange(start, end + 1),
            )
        }

        private fun writeResponse(
            output: OutputStream,
            status: String,
            headers: List<Pair<String, String>>,
            body: ByteArray? = null,
        ) {
            val head = StringBuilder("HTTP/1.1 $status\r\n")
            headers.forEach { (name, value) -> head.append(name).append(": ").append(value).append("\r\n") }
            head.append("Connection: close\r\n\r\n")
            output.write(head.toString().toByteArray())
            if (body != null) output.write(body)
            output.flush()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val line = StringBuilder()
            var previous = -1
            while (true) {
                val current = input.read()
                if (current < 0) return if (line.isEmpty()) null else line.toString()
                if (current == '\n'.code) {
                    if (previous == '\r'.code && line.isNotEmpty()) line.deleteCharAt(line.length - 1)
                    return line.toString()
                }
                line.append(current.toChar())
                previous = current
            }
        }

        override fun close() {
            socket.close()
            pool.shutdownNow()
        }
    }
}

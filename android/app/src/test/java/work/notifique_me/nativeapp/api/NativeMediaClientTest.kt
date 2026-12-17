package work.notifique_me.nativeapp.api

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeSession
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class NativeMediaClientTest {
    private val nativeDeviceToken = "D".repeat(42) + "A"
    private val firstSession = NativeSession("access-one", "R".repeat(42) + "A", nativeDeviceToken, Long.MAX_VALUE)
    private val secondSession = NativeSession("access-two", "S".repeat(42) + "A", nativeDeviceToken, Long.MAX_VALUE)

    private class Provider(private val sessions: List<NativeSession>) : TrpcSessionProvider {
        val rejectedTokens = mutableListOf<String?>()
        private var index = 0
        override fun current(rejectedAccessToken: String?): NativeSession {
            rejectedTokens += rejectedAccessToken
            return sessions[minOf(index++, sessions.lastIndex)]
        }
    }

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val headers: Map<String, String> = emptyMap(),
        private val payload: ByteArray = byteArrayOf(),
    ) : HttpURLConnection(url) {
        var wasDisconnected = false
        val requestHeaders = mutableMapOf<String, String>()
        override fun connect() = Unit
        override fun disconnect() { wasDisconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = ByteArrayInputStream(payload)
        override fun getErrorStream() = ByteArrayInputStream(payload)
        override fun getHeaderField(name: String): String? = headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        override fun setRequestProperty(key: String, value: String) { requestHeaders[key] = value }
    }

    @Test fun acceptsOnlyUploadKeysAndSameOriginMediaProxyUrls() {
        assertEquals("uploads/12/34/abc.png", NativeMediaClient.fileKeyFromImageUrl(
            "uploads/12/34/abc.png", "https://api.example.com",
        ))
        assertEquals("uploads/12/34/abc.png", NativeMediaClient.fileKeyFromImageUrl(
            "/api/media?fileKey=uploads%2F12%2F34%2Fabc.png", "https://api.example.com",
        ))
        assertEquals("uploads/12/34/abc.png", NativeMediaClient.fileKeyFromImageUrl(
            "https://api.example.com/api/media?fileKey=uploads%2F12%2F34%2Fabc.png",
            "https://api.example.com/",
        ))
        assertEquals("uploads/12/34/abc.png", NativeMediaClient.fileKeyFromImageUrl(
            "https://api.example.com/uploads/12/34/abc.png", "https://api.example.com",
        ))
        assertNull(NativeMediaClient.fileKeyFromImageUrl(
            "https://attacker.example/api/media?fileKey=uploads%2F12%2F34%2Fabc.png",
            "https://api.example.com",
        ))
        assertNull(NativeMediaClient.fileKeyFromImageUrl(
            "//attacker.example/api/media?fileKey=uploads%2F12%2F34%2Fabc.png",
            "https://api.example.com",
        ))
        assertNull(NativeMediaClient.fileKeyFromImageUrl(
            "/api/media?fileKey=uploads%2F..%2Fsecrets.png", "https://api.example.com",
        ))
        assertNull(NativeMediaClient.fileKeyFromImageUrl(
            "/api/media?fileKey=uploads%2F12%2F34%2Fa.png&fileKey=uploads%2F12%2F34%2Fb.png",
            "https://api.example.com",
        ))
        assertFalse(NativeMediaClient.isValidUploadKey("uploads/../secrets.png"))
        assertFalse(NativeMediaClient.isValidUploadKey("uploads/12/\\secret.png"))
        assertTrue(NativeMediaClient.isExternalHttpsImageUrl("https://cdn.example.net/photo.png", "https://api.example.com"))
        assertFalse(NativeMediaClient.isExternalHttpsImageUrl("http://cdn.example.net/photo.png", "https://api.example.com"))
        assertFalse(NativeMediaClient.isExternalHttpsImageUrl("https://api.example.com/api/media?fileKey=x", "https://api.example.com"))
        assertTrue(NativeMediaClient.isLikelyVideoUrl("uploads/12/34/clip.mp4", "https://api.example.com"))
        assertTrue(NativeMediaClient.isLikelyVideoUrl(
            "/api/media?fileKey=uploads%2F12%2F34%2Fclip.webm", "https://api.example.com",
        ))
        assertFalse(NativeMediaClient.isLikelyVideoUrl("uploads/12/34/photo.png", "https://api.example.com"))
    }

    @Test fun downloadsImageWithNativeHeadersAndNoRedirectOrTokenInUrl() {
        val provider = Provider(listOf(firstSession))
        lateinit var connection: FakeConnection
        lateinit var requestedUrl: URL
        val imageBytes = byteArrayOf(1, 2, 3, 4)
        val client = NativeMediaClient("https://api.example.com", provider) { url ->
            requestedUrl = url
            FakeConnection(url, 200, mapOf("Content-Type" to "image/png", "Content-Length" to "4"), imageBytes)
                .also { connection = it }
        }

        assertArrayEquals(imageBytes, client.downloadImage("uploads/12/34/photo.png"))
        assertEquals("Bearer access-one", connection.requestHeaders["Authorization"])
        assertEquals(nativeDeviceToken, connection.requestHeaders["x-native-device"])
        assertEquals("no-store", connection.requestHeaders["Cache-Control"])
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(requestedUrl.toString().startsWith("https://api.example.com/api/media?fileKey="))
        assertFalse(requestedUrl.toString().contains("access-one"))
        assertTrue(connection.wasDisconnected)
        assertEquals(listOf(null), provider.rejectedTokens)
    }

    @Test fun retriesOnceAfterUnauthorizedUsingRejectedAccessToken() {
        val provider = Provider(listOf(firstSession, secondSession))
        val connections = mutableListOf<FakeConnection>()
        val client = NativeMediaClient("https://api.example.com", provider) { url ->
            FakeConnection(
                url,
                if (connections.isEmpty()) 401 else 200,
                mapOf("Content-Type" to "image/webp"),
                byteArrayOf(8, 9),
            ).also(connections::add)
        }

        assertArrayEquals(byteArrayOf(8, 9), client.downloadImage("uploads/12/34/photo.webp"))
        assertEquals("Bearer access-one", connections[0].requestHeaders["Authorization"])
        assertEquals("Bearer access-two", connections[1].requestHeaders["Authorization"])
        assertEquals(listOf(null, "access-one"), provider.rejectedTokens)
        assertTrue(connections.all { it.wasDisconnected })
    }

    @Test fun rejectsUnsupportedMimeAndOversizedResponse() {
        val provider = Provider(listOf(firstSession))
        val wrongMime = NativeMediaClient("https://api.example.com", provider) { url ->
            FakeConnection(url, 200, mapOf("Content-Type" to "text/html"), byteArrayOf(1))
        }
        assertThrows(NativeAuthException::class.java) {
            wrongMime.downloadImage("uploads/12/34/photo.png")
        }

        val oversized = NativeMediaClient("https://api.example.com", provider) { url ->
            FakeConnection(url, 200, mapOf("Content-Type" to "image/png", "Content-Length" to "16777217"))
        }
        val error = assertThrows(NativeAuthException::class.java) {
            oversized.downloadImage("uploads/12/34/photo.png")
        }
        assertEquals(413, error.httpStatus)
    }

    @Test fun rejectsInvalidFileKeysBeforeOpeningNetwork() {
        var opened = false
        val client = NativeMediaClient("https://api.example.com", Provider(listOf(firstSession))) { url ->
            opened = true
            FakeConnection(url, 200, mapOf("Content-Type" to "image/png"), byteArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) { client.downloadImage("uploads/../x.png") }
        assertFalse(opened)
    }

    @Test fun identifiesAudioAndBuildsAuthenticatedPlaybackWithoutUrlToken() {
        assertTrue(NativeMediaClient.isLikelyAudioUrl("uploads/12/34/voice.mp3", "https://api.example.com"))
        assertTrue(NativeMediaClient.isLikelyAudioUrl("/api/media?fileKey=uploads%2F12%2F34%2Fvoice.wav", "https://api.example.com"))
        assertFalse(NativeMediaClient.isLikelyAudioUrl("uploads/12/34/clip.mp4", "https://api.example.com"))

        val playback = NativeMediaClient("https://api.example.com", Provider(listOf(firstSession)))
            .authenticatedPlayback("uploads/12/34/voice.mp3")
        assertEquals("Bearer access-one", playback.headers["Authorization"])
        assertEquals(nativeDeviceToken, playback.headers["x-native-device"])
        assertTrue(playback.url.startsWith("https://api.example.com/api/media?fileKey="))
        assertFalse(playback.url.contains("access-one"))
    }

    @Test fun downloadsProtectedMediaToTempFileWithRotationAndCleansUpOnFailure() {
        val provider = Provider(listOf(firstSession, secondSession))
        val connections = mutableListOf<FakeConnection>()
        val payload = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        val client = NativeMediaClient("https://api.example.com", provider) { url ->
            FakeConnection(
                url,
                if (connections.isEmpty()) 401 else 200,
                mapOf("Content-Type" to "video/mp4", "Content-Length" to payload.size.toString()),
                payload,
            ).also(connections::add)
        }
        val cacheDir = java.nio.file.Files.createTempDirectory("nm-media-test").toFile()
        try {
            val file = client.downloadProtectedMediaToTempFile(cacheDir, "uploads/1/4/clip.mp4", maxBytes = 1024)
            try {
                assertTrue(file.isFile)
                assertArrayEquals(payload, file.readBytes())
                assertEquals("Bearer access-one", connections[0].requestHeaders["Authorization"])
                assertEquals("Bearer access-two", connections[1].requestHeaders["Authorization"])
            } finally {
                file.delete()
            }

            val failingClient = NativeMediaClient("https://api.example.com", Provider(listOf(firstSession))) { url ->
                FakeConnection(url, 403, mapOf("Content-Type" to "application/json"), byteArrayOf())
            }
            assertThrows(NativeAuthException::class.java) {
                failingClient.downloadProtectedMediaToTempFile(cacheDir, "uploads/1/4/clip.mp4", maxBytes = 1024)
            }
            assertEquals(0, cacheDir.listFiles()?.size ?: 0)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test fun excludesDocumentsAudioAndVideoFromInlineImagePreview() {
        assertTrue(NativeMediaClient.isLikelyImagePreviewKey("uploads/1/4/photo.jpg"))
        assertTrue(NativeMediaClient.isLikelyImagePreviewKey("uploads/1/4/photo.webp"))
        assertFalse(NativeMediaClient.isLikelyImagePreviewKey("uploads/1/91/relatorio.pdf"))
        assertFalse(NativeMediaClient.isLikelyImagePreviewKey("uploads/1/4/clip.mp4"))
        assertFalse(NativeMediaClient.isLikelyImagePreviewKey("uploads/1/4/voice.mp3"))
        assertFalse(NativeMediaClient.isLikelyImagePreviewKey("uploads/../bad.jpg"))
    }

    @Test fun propagatesTransient503RefreshFailureWithoutMaskingAs401() {
        val provider = object : TrpcSessionProvider {
            override fun current(rejectedAccessToken: String?): NativeSession {
                if (rejectedAccessToken != null) throw NativeAuthException(503, "Serviço temporariamente indisponível")
                return firstSession
            }
        }
        val client = NativeMediaClient("https://api.example.com", provider) { url ->
            FakeConnection(url, 401, mapOf("Content-Type" to "application/json"))
        }
        val err = assertThrows(NativeAuthException::class.java) {
            client.downloadImage("uploads/1/4/photo.jpg")
        }
        assertEquals(503, err.httpStatus)
    }
}

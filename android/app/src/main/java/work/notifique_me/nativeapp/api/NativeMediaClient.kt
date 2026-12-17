package work.notifique_me.nativeapp.api

import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal data class NativeMediaPlayback(
    val url: String,
    val headers: Map<String, String>,
)

/** Downloads an already-authorized image through the existing private /api/media proxy. */
internal class NativeMediaClient(
    baseUrl: String,
    private val sessions: TrpcSessionProvider,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val origin: URI

    init {
        val parsed = URI(baseUrl.trimEnd('/') + "/")
        require(parsed.scheme.equals("https", true) && parsed.userInfo == null &&
            parsed.query == null && parsed.fragment == null && parsed.host.isNotBlank() && parsed.path == "/")
        origin = URI(parsed.toString().removeSuffix("/"))
    }

    /** A 401 causes one serialized session rotation, matching TrpcClient's contract. */
    fun downloadImage(fileKey: String): ByteArray {
        require(isValidUploadKey(fileKey)) { "Chave de arquivo inválida" }
        val initial = sessions.current(null)
        return try {
            execute(fileKey, initial)
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            val rotated = try {
                sessions.current(initial.accessToken)
            } catch (refreshError: NativeAuthException) {
                throw if (refreshError.isUnauthorized) error else refreshError
            }
            execute(fileKey, rotated)
        }
    }

    /**
     * Returns a protected media URL plus in-memory request headers. MediaPlayer/VideoView
     * issues metadata and byte-range requests with these headers. Tokens never enter the URL
     * or persistent storage.
     */
    fun authenticatedPlayback(fileKey: String): NativeMediaPlayback {
        require(isValidUploadKey(fileKey)) { "Chave de arquivo inválida" }
        val session = sessions.current(null)
        val encoded = URLEncoder.encode(fileKey, StandardCharsets.UTF_8.name())
        val url = "${origin}/api/media?fileKey=$encoded"
        val headers = buildMap {
            put("Authorization", "Bearer ${session.accessToken}")
            put("Cache-Control", "no-store")
            put("Accept", "audio/*,video/*")
            session.deviceToken?.let { put("x-native-device", it) }
        }
        return NativeMediaPlayback(url, headers)
    }

    /**
     * Downloads a bounded protected media file (e.g. video fallback for thumbnail extraction on
     * OEM devices whose Stagefright HTTP client rejects custom Authorization headers) into a
     * temporary cache file. Caller is responsible for deleting the returned file in finally.
     */
    fun downloadProtectedMediaToTempFile(
        cacheDir: File,
        fileKey: String,
        maxBytes: Long = MAX_IMAGE_BYTES,
    ): File {
        require(isValidUploadKey(fileKey)) { "Chave de arquivo inválida" }
        val initial = sessions.current(null)
        return try {
            executeToFile(cacheDir, fileKey, initial, maxBytes)
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            val rotated = try {
                sessions.current(initial.accessToken)
            } catch (refreshError: NativeAuthException) {
                throw if (refreshError.isUnauthorized) error else refreshError
            }
            executeToFile(cacheDir, fileKey, rotated, maxBytes)
        }
    }

    private fun executeToFile(
        cacheDir: File,
        fileKey: String,
        session: NativeSession,
        maxBytes: Long,
    ): File {
        val ext = fileKey.substringAfterLast('.', "mp4").lowercase().filter { it.isLetterOrDigit() }.take(6).ifBlank { "mp4" }
        val tempFile = File.createTempFile("nm-media-cache-", ".$ext", cacheDir)
        val encoded = URLEncoder.encode(fileKey, StandardCharsets.UTF_8.name())
        val url = URL("${origin}/api/media?fileKey=$encoded")
        val connection = openConnection(url).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "video/*,audio/*,image/*")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Notifique-me-Android")
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            session.deviceToken?.let { setRequestProperty("x-native-device", it) }
        }
        var succeeded = false
        return try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw NativeAuthException(status, "Não foi possível baixar a mídia ($status)")
            }
            val declaredLength = connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (declaredLength != null && declaredLength > maxBytes) {
                throw NativeAuthException(413, "Mídia excede limite de prévia local")
            }
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) {
                            throw NativeAuthException(413, "Mídia excede limite de prévia local")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (total <= 0L) throw IOException("Resposta de mídia vazia")
            succeeded = true
            tempFile
        } finally {
            connection.disconnect()
            if (!succeeded) runCatching { tempFile.delete() }
        }
    }

    private fun execute(fileKey: String, session: NativeSession): ByteArray {
        val encoded = URLEncoder.encode(fileKey, StandardCharsets.UTF_8.name())
        val url = URL("${origin}/api/media?fileKey=$encoded")
        val connection = openConnection(url).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "image/jpeg,image/png,image/gif,image/webp")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Notifique-me-Android")
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            session.deviceToken?.let { setRequestProperty("x-native-device", it) }
        }
        return try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val message = when (status) {
                    401 -> "Autenticação necessária"
                    403 -> "Sem acesso a esta imagem"
                    404 -> "Imagem não encontrada"
                    429 -> "Muitas tentativas. Aguarde e tente novamente."
                    in 500..599 -> "Serviço temporariamente indisponível"
                    else -> "Não foi possível carregar a imagem"
                }
                throw NativeAuthException(status, message)
            }

            val mimeType = connection.getHeaderField("Content-Type")
                ?.substringBefore(';')?.trim()?.lowercase()
            if (mimeType !in ALLOWED_IMAGE_TYPES) {
                throw NativeAuthException(415, "O arquivo não é uma imagem compatível")
            }
            val declaredLength = connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (declaredLength != null && declaredLength > MAX_IMAGE_BYTES) {
                throw NativeAuthException(413, "A imagem é grande demais para a visualização")
            }

            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size().toLong() + count > MAX_IMAGE_BYTES) {
                        throw NativeAuthException(413, "A imagem é grande demais para a visualização")
                    }
                    output.write(buffer, 0, count)
                }
            }
            if (output.size() == 0) throw IOException("Resposta de imagem vazia")
            output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
        private val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
        private val FILE_KEY_PATTERN = Regex("^uploads/[A-Za-z0-9._/-]{1,480}$")
        private val VIDEO_SUFFIXES = listOf(".mp4", ".webm", ".ogg", ".mov", ".m4v")
        private val AUDIO_SUFFIXES = listOf(".mp3", ".wav", ".ogg", ".m4a", ".aac", ".webm")
        private val NON_IMAGE_SUFFIXES = listOf(
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".csv", ".zip", ".rar", ".7z",
        )

        fun isLikelyImagePreviewKey(fileKey: String): Boolean {
            if (!isValidUploadKey(fileKey)) return false
            val normalized = fileKey.lowercase()
            if (VIDEO_SUFFIXES.any { normalized.endsWith(it) }) return false
            if (AUDIO_SUFFIXES.any { normalized.endsWith(it) }) return false
            if (NON_IMAGE_SUFFIXES.any { normalized.endsWith(it) }) return false
            return true
        }

        fun isValidUploadKey(fileKey: String): Boolean =
            fileKey.length <= 488 && FILE_KEY_PATTERN.matches(fileKey) &&
                fileKey.split('/').none { it.isEmpty() || it == "." || it == ".." }

        /** Accept raw upload keys or this API's own media-proxy URL; reject foreign origins. */
        fun fileKeyFromImageUrl(raw: String?, baseUrl: String): String? {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return null
            if (isValidUploadKey(value)) return value
            return runCatching {
                val api = URI(baseUrl.trimEnd('/') + "/")
                if (!api.scheme.equals("https", true) || api.host.isNullOrBlank() ||
                    api.userInfo != null || api.query != null || api.fragment != null || api.path != "/") return null
                val candidate = URI(value).let { parsed ->
                    if (parsed.isAbsolute) parsed else api.resolve(parsed)
                }
                if (!candidate.scheme.equals("https", true) ||
                    !candidate.host.equals(api.host, ignoreCase = true) ||
                    effectivePort(candidate) != effectivePort(api) ||
                    candidate.userInfo != null) return null
                if (candidate.path.startsWith("/uploads/") && candidate.rawQuery == null && candidate.fragment == null) {
                    return ("uploads/" + candidate.path.removePrefix("/uploads/"))
                        .takeIf(::isValidUploadKey)
                }
                if (candidate.path != "/api/media") return null
                val keys = candidate.rawQuery.orEmpty().split('&').mapNotNull { pair ->
                    val parts = pair.split('=', limit = 2)
                    if (parts.size != 2 || URLDecoderCompat.decode(parts[0]) != "fileKey") null
                    else URLDecoderCompat.decode(parts[1])
                }
                keys.singleOrNull()?.takeIf(::isValidUploadKey)
            }.getOrNull()
        }

        /** External images are never given native session headers by the Compose client. */
        fun isExternalHttpsImageUrl(raw: String?, baseUrl: String): Boolean {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return false
            return runCatching {
                val image = URI(value)
                val api = URI(baseUrl.trimEnd('/') + "/")
                image.isAbsolute && image.scheme.equals("https", true) && image.host.isNotBlank() &&
                    image.userInfo == null && image.host.equals(api.host, ignoreCase = true).not()
            }.getOrDefault(false)
        }

        fun isLikelyVideoUrl(raw: String?, baseUrl: String): Boolean {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return false
            val path = fileKeyFromImageUrl(value, baseUrl) ?: runCatching { URI(value).path }.getOrNull() ?: value
            val normalized = path.lowercase()
            return VIDEO_SUFFIXES.any { suffix -> normalized.endsWith(suffix) }
        }

        fun isLikelyAudioUrl(raw: String?, baseUrl: String): Boolean {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return false
            val path = fileKeyFromImageUrl(value, baseUrl) ?: runCatching { URI(value).path }.getOrNull() ?: value
            val normalized = path.lowercase()
            return AUDIO_SUFFIXES.any { suffix -> normalized.endsWith(suffix) }
        }

        private fun effectivePort(uri: URI): Int = when {
            uri.port >= 0 -> uri.port
            uri.scheme.equals("https", true) -> 443
            else -> -1
        }
    }
}

private object URLDecoderCompat {
    fun decode(value: String): String = java.net.URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}

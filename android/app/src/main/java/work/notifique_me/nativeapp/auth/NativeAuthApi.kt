package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

internal sealed interface NativeLoginResult {
    data class Authenticated(val session: NativeSession) : NativeLoginResult
    data class DeviceAuthorizationRequired(val challengeToken: String, val setupRequired: Boolean,
        val initialAuthorizationKey: String?, val message: String) : NativeLoginResult
}
internal class NativeAuthException(val httpStatus: Int, message: String) : Exception(message) {
    val isUnauthorized get() = httpStatus == 401
    val isForbidden get() = httpStatus == 403
    val isRateLimited get() = httpStatus == 429
    val isUnavailable get() = httpStatus == 503
}

/** HTTPS-only native transport. Redirects are disabled to prevent credential forwarding. */
internal class NativeAuthApi(baseUrl: String) {
    private val origin: String
    init {
        val parsed = URL(baseUrl.trimEnd('/') + "/")
        require(parsed.protocol.equals("https", true) && parsed.userInfo == null &&
            parsed.query == null && parsed.ref == null && parsed.host.isNotBlank())
        origin = parsed.toString().removeSuffix("/")
    }

    fun login(loginId: String, password: String): NativeLoginResult {
        require(loginId.length in 1..254 && password.length in 1..1024)
        val json = request("POST", "/api/native/auth/login",
            JSONObject().put("loginId", loginId).put("password", password))
        if (json.optBoolean("requiresDeviceAuthorization")) {
            val challenge = json.optString("challengeToken")
            require(challenge.isNotBlank())
            return NativeLoginResult.DeviceAuthorizationRequired(challenge, json.optBoolean("setupRequired"),
                json.optString("authorizationKey").takeIf { it.isNotBlank() }, json.optString("message"))
        }
        return NativeLoginResult.Authenticated(json.toSession())
    }

    fun authorizeDevice(challengeToken: String, authorizationKey: String, deviceName: String): NativeSession {
        val json = request("POST", "/api/native/auth/authorize-device", JSONObject()
            .put("challengeToken", challengeToken).put("authorizationKey", authorizationKey)
            .put("deviceName", deviceName.take(160)))
        return json.toSession()
    }

    fun refresh(session: NativeSession): NativeSession = request("POST", "/api/native/auth/refresh",
        JSONObject().put("refreshToken", session.refreshToken), session.deviceToken).toSession(session.deviceToken)

    fun me(session: NativeSession): JSONObject =
        request("GET", "/api/native/auth/me", null, session.deviceToken, session.accessToken)

    fun logout(session: NativeSession) {
        request("POST", "/api/native/auth/logout", JSONObject().put("refreshToken", session.refreshToken), session.deviceToken)
    }

    private fun JSONObject.toSession(device: String? = optString("deviceToken").takeIf { it.isNotBlank() }): NativeSession {
        val lifetime = getLong("expiresIn")
        require(lifetime in 1..900)
        return NativeSession(getString("accessToken"), getString("refreshToken"), device,
            System.currentTimeMillis() + lifetime * 1000)
    }

    private fun request(method: String, path: String, body: JSONObject? = null,
        device: String? = null, access: String? = null): JSONObject {
        require(path.startsWith("/api/native/auth/") && !path.contains(".."))
        val connection = (URL(origin + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Notifique-me-Android")
            if (device != null) setRequestProperty("x-native-device", device)
            if (access != null) setRequestProperty("Authorization", "Bearer $access")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 64 * 1024) throw NativeAuthException(502, "Resposta inválida")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status !in 200..299) throw NativeAuthException(status, when (status) {
                401 -> "Autenticação necessária"
                403 -> "Acesso não autorizado"
                429 -> "Muitas tentativas. Aguarde e tente novamente."
                503 -> "Serviço temporariamente indisponível"
                else -> "Não foi possível concluir a solicitação"
            })
            if (bytes.isEmpty()) return JSONObject()
            return runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }
                .getOrElse { throw NativeAuthException(502, "Resposta inválida") }
        } finally { connection.disconnect() }
    }
}

/** Synchronizes refresh and stores the rotated pair before returning it. Call from IO dispatcher. */
internal class NativeSessionManager(private val api: NativeAuthApi, private val store: SessionStore) {
    @Synchronized fun current(): NativeSession? = store.read()
    @Synchronized fun save(session: NativeSession) = store.write(session)

    @Synchronized fun refreshIfNeeded(force: Boolean = false): NativeSession {
        val current = store.read() ?: throw NativeAuthException(401, "Sessão ausente")
        if (!force && current.accessExpiresAtMs - System.currentTimeMillis() > 60_000L) return current
        return try { api.refresh(current).also(store::write) }
        catch (error: NativeAuthException) {
            if (error.isUnauthorized || error.isForbidden) store.clear()
            throw error
        }
    }

    @Synchronized fun logout() {
        val current = store.read() ?: return
        try { api.logout(current) } finally { store.clear() }
    }
}

package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

internal sealed interface NativeLoginResult {
    data class Authenticated(val session: NativeSession) : NativeLoginResult
    data class DeviceAuthorizationRequired(val challengeToken: String, val setupRequired: Boolean,
        val initialAuthorizationKey: String?, val message: String) : NativeLoginResult {
        override fun toString() = "DeviceAuthorizationRequired(redacted)"
    }
}
internal class NativeAuthException(val httpStatus: Int, message: String) : Exception(message) {
    val isUnauthorized get() = httpStatus == 401
    val isForbidden get() = httpStatus == 403
    val isRateLimited get() = httpStatus == 429
    val isUnavailable get() = httpStatus == 503
    val isTransient get() = httpStatus == 408 || httpStatus == 425 || httpStatus == 429 || httpStatus in 500..599
}
internal data class NativeInstallationRegistration(val installationId: String, val transportEnabled: Boolean)

/** HTTPS-only native transport. Redirects are disabled to prevent credential forwarding. */
internal interface NativeInboxRemote {
    fun inbox(session: NativeSession): NativeInboxPage
    fun inbox(session: NativeSession, limit: Int = 50, beforeDeliveryId: Long? = null): NativeInboxPage =
        if (beforeDeliveryId == null) inbox(session) else throw UnsupportedOperationException("Cursor pagination is not supported")
}

internal interface SessionRemote {
    fun refresh(session: NativeSession): NativeSession
    fun logout(session: NativeSession)
}

internal interface NativeAuthRemote : SessionRemote {
    fun login(loginId: String, password: String): NativeLoginResult
    fun authorizeDevice(challengeToken: String, authorizationKey: String, deviceName: String): NativeSession
    fun me(session: NativeSession): JSONObject
    fun registerInstallation(session: NativeSession): NativeInstallationRegistration
    fun revokeInstallation(session: NativeSession)
    fun unbindFcmToken(session: NativeSession)
}

internal class NativeAuthApi(baseUrl: String) : NativeAuthRemote, NativeInboxRemote {
    private companion object {
        const val MAX_AUTH_RESPONSE_BYTES = 64 * 1024
        // 50 rows x 100,000 UTF-16 chars, including worst-case JSON escaping.
        const val MAX_INBOX_RESPONSE_BYTES = 32 * 1024 * 1024
    }
    private val origin: String
    init {
        val parsed = URL(baseUrl.trimEnd('/') + "/")
        require(parsed.protocol.equals("https", true) && parsed.userInfo == null &&
            parsed.query == null && parsed.ref == null && parsed.host.isNotBlank() && parsed.path == "/")
        origin = parsed.toString().removeSuffix("/")
    }

    override fun login(loginId: String, password: String): NativeLoginResult {
        require(loginId.length in 1..254 && password.length in 1..1024)
        val json = request("POST", "/api/native/auth/login",
            JSONObject().put("loginId", loginId).put("password", password))
        if (json.optBoolean("requiresDeviceAuthorization")) {
            val challenge = json.optString("challengeToken")
            require(challenge.isNotBlank())
            return NativeLoginResult.DeviceAuthorizationRequired(challenge, json.optBoolean("setupRequired"),
                json.optString("authorizationKey").takeIf { !json.isNull("authorizationKey") && it.isNotBlank() }, json.optString("message"))
        }
        return NativeLoginResult.Authenticated(json.toSession())
    }

    override fun authorizeDevice(challengeToken: String, authorizationKey: String, deviceName: String): NativeSession {
        val json = request("POST", "/api/native/auth/authorize-device", JSONObject()
            .put("challengeToken", challengeToken).put("authorizationKey", authorizationKey)
            .put("deviceName", deviceName.take(160)))
        return json.toSession().also { require(it.deviceToken != null) }
    }

    override fun refresh(session: NativeSession): NativeSession = request(
        "POST",
        "/api/native/auth/refresh",
        JSONObject()
            .put("refreshToken", session.refreshToken)
            .apply { session.pendingRefreshAttemptId?.let { put("clientRequestId", it) } },
        session.deviceToken,
    ).toSession(session.deviceToken, session.installationId, session.installationRevoked)

    override fun me(session: NativeSession): JSONObject =
        request("GET", "/api/native/auth/me", null, session.deviceToken, session.accessToken)

    override fun registerInstallation(session: NativeSession): NativeInstallationRegistration {
        val json = request("POST", "/api/native/auth/installation/register", JSONObject(), session.deviceToken, session.accessToken)
        require(json.getBoolean("success"))
        val installationId = json.getString("installationId").also {
            require(java.util.UUID.fromString(it).toString() == it)
        }
        return NativeInstallationRegistration(installationId, json.optBoolean("transportEnabled", false))
    }

    fun bindFcmToken(session: NativeSession, token: String): Boolean {
        require(token.matches(Regex("[!-~]{1,4096}")))
        val json = request("POST", "/api/native/auth/installation/fcm-token",
            JSONObject().put("token", token), session.deviceToken, session.accessToken)
        require(json.getBoolean("success"))
        return json.optBoolean("transportEnabled", false)
    }


    override fun unbindFcmToken(session: NativeSession) {
        val json = request("POST", "/api/native/auth/installation/fcm-token/unbind",
            JSONObject(), session.deviceToken, session.accessToken)
        require(json.getBoolean("success"))
    }
    /** Fetches only the authenticated user's inbox; cursor is a server delivery ID. */
    override fun inbox(session: NativeSession): NativeInboxPage = inbox(session, limit = 50, beforeDeliveryId = null)

    override fun inbox(session: NativeSession, limit: Int, beforeDeliveryId: Long?): NativeInboxPage {
        require(limit in 1..100 && (beforeDeliveryId == null || beforeDeliveryId > 0))
        val query = buildString {
            append("?limit=").append(limit)
            beforeDeliveryId?.let { append("&beforeDeliveryId=").append(it) }
        }
        return NativeInboxPage.parse(request("GET", "/api/native/auth/inbox$query", null,
            session.deviceToken, session.accessToken, MAX_INBOX_RESPONSE_BYTES))
    }

    /** Mark-read is scoped again by the backend to the bearer user and tenant. */
    fun markInboxRead(session: NativeSession, deliveryId: Long) {
        require(deliveryId > 0)
        val result = request("POST", "/api/native/auth/inbox/read",
            JSONObject().put("deliveryId", deliveryId), session.deviceToken, session.accessToken)
        require(result.getBoolean("success"))
    }

    override fun revokeInstallation(session: NativeSession) {
        val json = request("POST", "/api/native/auth/installation/revoke", JSONObject(), session.deviceToken, session.accessToken)
        require(json.getBoolean("success"))
    }

    override fun logout(session: NativeSession) {
        val response = request("POST", "/api/native/auth/logout", JSONObject().put("refreshToken", session.refreshToken), session.deviceToken)
        require(response.getBoolean("success"))
    }

    private fun JSONObject.toSession(device: String? = optString("deviceToken").takeIf { !isNull("deviceToken") && it.isNotBlank() },
        installationId: String? = null, installationRevoked: Boolean = false): NativeSession {
        val lifetime = getLong("expiresIn")
        require(lifetime in 1..900)
        return NativeSession(getString("accessToken"), getString("refreshToken"), device,
            System.currentTimeMillis() + lifetime * 1000, installationId = installationId,
            installationRevoked = installationRevoked)
    }

    private fun request(method: String, path: String, body: JSONObject? = null,
        device: String? = null, access: String? = null, maxResponseBytes: Int = MAX_AUTH_RESPONSE_BYTES): JSONObject {
        require(path.startsWith("/api/native/auth/") && !path.contains(".."))
        val connection = (URL(origin + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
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
            if (body != null) {
                val payload = body.toString().toByteArray(StandardCharsets.UTF_8)
                try {
                    // Streaming disables automatic POST replay on authentication/redirect failures.
                    connection.setFixedLengthStreamingMode(payload.size)
                    connection.outputStream.use { it.write(payload) }
                } finally { payload.fill(0) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maxResponseBytes) throw NativeAuthException(502, "Resposta inválida")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status !in 200..299) {
                val serverMessage = runCatching {
                    JSONObject(String(bytes, StandardCharsets.UTF_8)).optString("error")
                }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 160 }
                throw NativeAuthException(status, when (status) {
                    401 -> "Autenticação necessária"
                    403 -> serverMessage ?: "Acesso não autorizado"
                    429 -> "Muitas tentativas. Aguarde e tente novamente."
                    503 -> "Serviço temporariamente indisponível"
                    else -> "Não foi possível concluir a solicitação"
                })
            }
            if (bytes.isEmpty()) return JSONObject()
            return runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }
                .getOrElse { throw NativeAuthException(502, "Resposta inválida") }
        } finally { connection.disconnect() }
    }
}

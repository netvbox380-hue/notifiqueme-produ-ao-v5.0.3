package work.notifique_me.nativeapp.api

import org.json.JSONArray
import org.json.JSONObject
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeSession
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Erro de chamada tRPC. [code] é o código tRPC devolvido pelo servidor (UNAUTHORIZED, FORBIDDEN,
 * TOO_MANY_REQUESTS...). A autorização continua sendo decidida SOMENTE pelo backend; o app apenas
 * reage ao resultado e nunca replica regras de perfil/tenant.
 */
internal class TrpcException(val httpStatus: Int, val code: String, message: String) : Exception(message) {
    val isUnauthorized get() = httpStatus == 401 || code == "UNAUTHORIZED"
    val isForbidden get() = httpStatus == 403 || code == "FORBIDDEN"
    val isRateLimited get() = httpStatus == 429 || code == "TOO_MANY_REQUESTS"
}

/**
 * Fonte de sessão válida para o cliente tRPC. Implementada sobre o NativeSessionManager existente
 * (ver ManagedTrpcSessions). [rejectedAccessToken] pede uma rotação única da credencial recusada;
 * `null` quando não há token recusado a apresentar.
 *
 * O parâmetro não tem valor padrão: um método abstrato de interface funcional não pode declará-lo.
 * Todo chamador passa o argumento explicitamente.
 */
internal fun interface TrpcSessionProvider {
    fun current(rejectedAccessToken: String?): NativeSession
}

/** Envelope para inputs que precisam dos metadados de tipo do transformer SuperJSON. */
internal data class TrpcSuperJsonInput(val json: Any?, val meta: JSONObject)

/**
 * Cliente tRPC v10 com transformer superjson, compatível com /api/trpc do backend existente.
 *
 * Formato (sem batch):
 *  - query:    GET  /api/trpc/<router.procedure>?input=<urlencoded {"json": <input>}>
 *  - mutation: POST /api/trpc/<router.procedure>  corpo {"json": <input>}
 *  - sucesso:  {"result":{"data":{"json": <dados>, "meta": {...}}}}
 *  - erro:     {"error":{"json":{"message","code","data":{"code","httpStatus"}}}}
 *
 * Datas chegam como string ISO com "meta.values" do superjson; os modelos de tela as tratam como
 * texto ISO. Tipos como BigInt/Map/Set não são usados pelos routers consumidos pelo app.
 *
 * Segurança: HTTPS obrigatório, sem redirecionamento, sem cache, limite de tamanho de resposta,
 * caminho de procedimento validado por lista de caracteres (sem ".." nem barras).
 */
internal class TrpcClient(baseUrl: String, private val sessions: TrpcSessionProvider) {
    private companion object {
        const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        const val PROCEDURE_PATTERN = "^[A-Za-z][A-Za-z0-9]*(\\.[A-Za-z][A-Za-z0-9]*)+"
    }

    private val origin: String

    init {
        val parsed = URL(baseUrl.trimEnd('/') + "/")
        require(
            parsed.protocol.equals("https", true) && parsed.userInfo == null &&
                parsed.query == null && parsed.ref == null && parsed.host.isNotBlank() && parsed.path == "/"
        ) { "Origem de API inválida" }
        origin = parsed.toString().removeSuffix("/")
    }

    /** Valida o nome do procedimento sem aceitar barras, ".." ou sufixos de query. */
    private fun requireProcedure(procedure: String) {
        require(Regex(PROCEDURE_PATTERN).matches(procedure)) { "Procedimento inválido" }
    }

    fun query(procedure: String, input: Any? = null): Any? = call("GET", procedure, input)

    fun mutation(procedure: String, input: Any? = null): Any? = call("POST", procedure, input)

    /** Uploada bytes para a URL presignada devolvida por upload.createPutUrl. */
    fun putBytes(putUrl: String, bytes: ByteArray, headers: Map<String, String>) {
        val parsed = URL(putUrl)
        require(parsed.protocol.equals("https", true) && parsed.userInfo == null) { "URL de upload inválida" }
        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = false
            useCaches = false
            doOutput = true
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("Upload recusado pelo armazenamento ($status)")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Executa a chamada e repete UMA única vez após 401, reutilizando a rotação serializada do
     * NativeSessionManager: chamadas concorrentes que recebem 401 convergem para a mesma rotação,
     * porque o manager devolve a sessão já rotacionada sem nova chamada de rede.
     */
    private fun call(method: String, procedure: String, input: Any?): Any? {
        requireProcedure(procedure)
        val session = sessions.current(null)
        try {
            return execute(method, procedure, input, session)
        } catch (error: TrpcException) {
            if (!error.isUnauthorized) throw error
            val rotated = try {
                sessions.current(session.accessToken)
            } catch (_: NativeAuthException) {
                // A renovação falhou: propaga o erro original de autorização.
                throw error
            }
            return execute(method, procedure, input, rotated)
        }
    }

    private fun execute(method: String, procedure: String, input: Any?, session: NativeSession): Any? {
        val envelope = when (input) {
            is TrpcSuperJsonInput -> JSONObject()
                .put("json", input.json ?: JSONObject.NULL)
                .put("meta", input.meta)
            else -> JSONObject().put("json", input ?: JSONObject.NULL)
        }
        val query = if (method == "GET" && input != null)
            "?input=" + URLEncoder.encode(envelope.toString(), "UTF-8") else ""
        val connection = (URL("$origin/api/trpc/$procedure$query").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Notifique-me-Android")
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            // Obrigatório para admin/revendedor/proprietário: o backend revalida o aparelho confiável.
            session.deviceToken?.let { setRequestProperty("x-native-device", it) }
            if (method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (method == "POST") {
                val payload = envelope.toString().toByteArray(StandardCharsets.UTF_8)
                try {
                    connection.setFixedLengthStreamingMode(payload.size)
                    connection.outputStream.use { it.write(payload) }
                } finally { payload.fill(0) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { readLimited(it) } ?: ByteArray(0)
            val body = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull()
            if (status !in 200..299 || body?.has("error") == true) throw toException(status, body)
            val data = body?.optJSONObject("result")?.optJSONObject("data")
                ?: throw TrpcException(502, "BAD_RESPONSE", "Resposta inválida")
            return unwrap(data.opt("json"))
        } finally { connection.disconnect() }
    }

    private fun readLimited(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) throw TrpcException(502, "BAD_RESPONSE", "Resposta inválida")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun toException(status: Int, body: JSONObject?): TrpcException {
        val error = body?.optJSONObject("error")?.optJSONObject("json")
        val data = error?.optJSONObject("data")
        val code = data?.optString("code").orEmpty().ifBlank { error?.optString("code").orEmpty() }
        val http = data?.optInt("httpStatus", status) ?: status
        // Mensagens do servidor já são escritas para o usuário final (pt-BR) pelos routers.
        val message = when {
            http == 429 -> "Muitas tentativas. Aguarde e tente novamente."
            error?.optString("message").isNullOrBlank() -> "Não foi possível concluir a solicitação"
            else -> error!!.optString("message")
        }
        return TrpcException(http, code.ifBlank { "UNKNOWN" }, message)
    }

    private fun unwrap(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        else -> value
    }
}

/** Atalhos tipados para ler campos opcionais sem estourar em dados ausentes. */
internal fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() }

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

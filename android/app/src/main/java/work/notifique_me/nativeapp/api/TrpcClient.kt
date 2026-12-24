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
        putStream(putUrl, bytes.size.toLong(), headers) { bytes.inputStream() }
    }

    /** Uploada um fluxo (ex.: vídeo/áudio via ContentResolver) sem carregar o arquivo inteiro em RAM. */
    fun putStream(
        putUrl: String,
        contentLength: Long,
        headers: Map<String, String>,
        openStream: () -> java.io.InputStream,
    ) {
        val parsed = URL(putUrl)
        require(parsed.protocol.equals("https", true) && parsed.userInfo == null) { "URL de upload inválida" }
        require(contentLength >= 0L) { "Tamanho de upload inválido" }
        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 20_000
            readTimeout = 180_000
            instanceFollowRedirects = false
            useCaches = false
            doOutput = true
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            connection.setFixedLengthStreamingMode(contentLength)
            openStream().use { input ->
                connection.outputStream.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            val status = connection.responseCode
            val responseStream = if (status in 200..299) connection.inputStream else connection.errorStream
            // Drena o corpo da resposta para permitir reuso de conexão TLS keep-alive no pool.
            runCatching {
                responseStream?.use { stream ->
                    val drain = ByteArray(1024)
                    while (stream.read(drain) >= 0) {
                        // discard
                    }
                }
            }
            if (status !in 200..299) {
                connection.disconnect()
                throw IOException("Upload recusado pelo armazenamento ($status)")
            }
        } catch (error: Throwable) {
            connection.disconnect()
            throw error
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
            } catch (refreshError: NativeAuthException) {
                // Só propaga 401 quando a própria renovação confirmou sessão expirada/revogada.
                // Falhas transitórias (502/503/504/429) ou 403 jamais devem fingir "Sessão expirada".
                if (refreshError.isUnauthorized) throw error
                val code = when {
                    refreshError.isForbidden -> "FORBIDDEN"
                    refreshError.isRateLimited -> "TOO_MANY_REQUESTS"
                    refreshError.isTransient -> "SERVICE_UNAVAILABLE"
                    else -> "INTERNAL_SERVER_ERROR"
                }
                throw TrpcException(
                    refreshError.httpStatus,
                    code,
                    refreshError.message ?: "Serviço temporariamente indisponível. Tente novamente.",
                )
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
            connectTimeout = 15_000
            readTimeout = 30_000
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
        } catch (error: Throwable) {
            connection.disconnect()
            throw error
        }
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
        val code = data?.stringOrNull("code") ?: error?.stringOrNull("code") ?: "UNKNOWN"
        val http = data?.optInt("httpStatus", status) ?: status
        val rawMessage = error?.stringOrNull("message")
        val formatted = formatTrpcErrorMessage(rawMessage)
        // Mensagens do servidor já são escritas para o usuário final (pt-BR) pelos routers;
        // erros estruturados de validação (Zod JSONArray) são traduzidos aqui.
        val message = when {
            http == 429 -> "Muitas tentativas. Aguarde e tente novamente."
            formatted.isNullOrBlank() -> "Não foi possível concluir a solicitação"
            else -> formatted
        }
        return TrpcException(http, code, message)
    }

    private fun unwrap(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        else -> value
    }
}

/** Atalhos tipados para ler e gravar campos opcionais sem enviar null indevido. */
internal fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() && it != "null" }

internal fun JSONObject.putIfNotBlank(key: String, value: String?): JSONObject = apply {
    if (!value.isNullOrBlank()) put(key, value)
}

internal fun JSONObject.putIfPositive(key: String, value: Long?): JSONObject = apply {
    if (value != null && value > 0) put(key, value)
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

private val ZOD_FIELD_LABELS = mapOf(
    "imageUrl" to "Imagem/anexo",
    "email" to "E-mail",
    "payerEmail" to "E-mail de cobrança",
    "title" to "Título",
    "content" to "Mensagem",
    "body" to "Conteúdo",
    "password" to "Senha",
    "loginId" to "Login",
    "name" to "Nome",
    "slug" to "Slug",
    "description" to "Descrição",
    "scheduledFor" to "Data e hora",
    "targetIds" to "Destinatários",
    "brandLogoUrl" to "URL da logo",
    "brandPrimaryColor" to "Cor primária",
    "mercadoPagoLink" to "Link Mercado Pago",
    "category" to "Categoria",
    "segment" to "Segmento",
)

/** Translates raw tRPC Zod JSONArray validation errors into readable pt-BR messages. */
internal fun formatTrpcErrorMessage(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
    if (!trimmed.startsWith("[")) return trimmed
    val array = runCatching { JSONArray(trimmed) }.getOrNull() ?: return trimmed
    if (array.length() == 0) return trimmed
    val parts = mutableListOf<String>()
    for (index in 0 until array.length()) {
        val issue = array.optJSONObject(index) ?: continue
        val pathArray = issue.optJSONArray("path")
        val fieldKey = pathArray?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> arr.opt(i)?.toString()?.takeIf(String::isNotBlank) }.lastOrNull()
        }
        val fieldLabel = fieldKey?.let { ZOD_FIELD_LABELS[it] ?: it }
        val issueMsg = issue.stringOrNull("message").orEmpty()
        val issueCode = issue.stringOrNull("code").orEmpty()
        val receivedRaw = issue.optString("received", "")
        val friendly = when {
            issueCode == "invalid_type" && receivedRaw == "null" ->
                "campo obrigatório ou formato inválido"
            issueCode == "invalid_type" && receivedRaw == "undefined" ->
                "campo obrigatório"
            issueMsg.equals("Invalid email", ignoreCase = true) -> "e-mail inválido"
            issueMsg.equals("Invalid url", ignoreCase = true) -> "URL inválida"
            issueMsg.equals("Required", ignoreCase = true) -> "campo obrigatório"
            issueMsg.startsWith("String must contain at least ") -> {
                val n = issueMsg.removePrefix("String must contain at least ").substringBefore(" ")
                "deve ter pelo menos $n caractere(s)"
            }
            issueMsg.startsWith("String must contain at most ") -> {
                val n = issueMsg.removePrefix("String must contain at most ").substringBefore(" ")
                "excede o limite de $n caractere(s)"
            }
            issueMsg.isNotBlank() -> issueMsg
            else -> "valor inválido"
        }
        parts += if (fieldLabel != null) "$fieldLabel: $friendly" else friendly
    }
    return parts.distinct().joinToString(" • ").ifBlank { "Dados inválidos. Verifique os campos informados." }
}

package work.notifique_me.nativeapp.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.NativeMediaClient
import work.notifique_me.nativeapp.api.NativeMediaPlayback
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.TrpcSuperJsonInput
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class NativeSentMessage(
    val id: Long,
    val title: String,
    val content: String,
    val createdAt: String?,
    val recipientLabel: String,
    val delivered: Int,
    val read: Int,
    val failed: Int,
    val attachmentCount: Int,
    val singleRecipientId: Long? = null,
    val singleRecipientName: String? = null,
    val groupNames: List<String> = emptyList(),
    val targetIds: List<Long> = emptyList(),
    val targetType: String? = null,
    val images: Int = 0,
    val videos: Int = 0,
    val files: Int = 0,
)

internal data class NativeDelivery(
    val deliveryId: Long,
    val userId: Long,
    val name: String,
    val email: String?,
    val status: String,
    val isRead: Boolean,
    val deliveredAt: String?,
    val readAt: String?,
    val errorMessage: String?,
    val feedback: String?,
    val groupNames: List<String>,
)

internal data class NativeFeedbackSummary(
    val counts: Map<String, Int>,
    val total: Int,
)

internal data class NativeFeedbackResponder(
    val name: String,
    val email: String?,
    val feedback: String,
    val feedbackAt: String?,
    val isRead: Boolean,
)

private data class NativeHistoryDetail(
    val summary: NativeDeliverySummary,
    val deliveries: List<NativeDelivery>,
    val attachments: List<NativeInboxAttachment>,
    val responders: List<NativeFeedbackResponder>,
)

internal data class NativeDeliverySummary(
    val total: Int,
    val sent: Int,
    val read: Int,
    val failed: Int,
    val pending: Int,
)

internal sealed interface NativeMessagesUiState {
    data object Hidden : NativeMessagesUiState
    data object Loading : NativeMessagesUiState
    data class Failed(val message: String) : NativeMessagesUiState
    data class Loaded(
        val messages: List<NativeSentMessage>,
        val total: Int,
        val offset: Int = 0,
        val pageSize: Int = 100,
        val selectedId: Long? = null,
        val summary: NativeDeliverySummary? = null,
        val feedbackSummary: Map<Long, NativeFeedbackSummary> = emptyMap(),
        val feedbackResponders: List<NativeFeedbackResponder> = emptyList(),
        val deliveries: List<NativeDelivery> = emptyList(),
        val attachments: List<NativeInboxAttachment> = emptyList(),
        val attachmentsLoading: Boolean = false,
        val attachmentsError: String? = null,
        val attachmentPreviewTitle: String? = null,
        val attachmentPreviewBytes: ByteArray? = null,
        val attachmentPreviewLoading: Boolean = false,
        val attachmentPreviewError: String? = null,
        val attachmentPlaybackTitle: String? = null,
        val attachmentPlayback: NativeMediaPlayback? = null,
        val attachmentPlaybackIsAudio: Boolean = false,
        val detailLoading: Boolean = false,
        val pageLoading: Boolean = false,
        val purgeLoading: Boolean = false,
        val purgeMessage: String? = null,
        val error: String? = null,
        val search: String = "",
    ) : NativeMessagesUiState
}

/**
 * Native outbox for the authenticated sender. Server-side tRPC procedures remain the
 * authority for role, tenant, creator and recipient scope; this client never broadens it.
 */
internal class NativeMessagesViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeMessagesUiState>(NativeMessagesUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var purgeBusy = false
    private var generation = 0
    /** Owner-only tenant filter. Null keeps the admin scope decided by the server. */
    private var tenantFilter: Long? = null
    private var previewJob: kotlinx.coroutines.Job? = null
    private var previewGeneration = 0

    fun clear() {
        generation++
        busy = false
        purgeBusy = false
        tenantFilter = null
        previewGeneration++
        previewJob?.cancel()
        previewJob = null
        mutableState.value = NativeMessagesUiState.Hidden
    }

    fun refresh(ownerTenantId: Long? = null) {
        val tenantChanged = ownerTenantId != tenantFilter
        tenantFilter = ownerTenantId
        if (tenantChanged) {
            generation++
            busy = false
            purgeBusy = false
            mutableState.value = NativeMessagesUiState.Loading
        }
        loadPage(0)
    }

    /**
     * Global history search. The backend filters title, content, recipients and
     * groups across every page; this client only forwards the term and keeps
     * the authenticated admin/tenant scope decided by the server.
     */
    fun search(query: String) {
        val normalized = query.trim().take(120)
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.search == normalized) return
        mutableState.value = current.copy(search = normalized, error = null)
        loadPage(0)
    }

    fun loadPage(requestedOffset: Int) {
        val mgr = manager ?: run {
            mutableState.value = NativeMessagesUiState.Failed("Servidor não configurado.")
            return
        }
        val offset = requestedOffset.coerceAtLeast(0)
        val previousLoaded = mutableState.value as? NativeMessagesUiState.Loaded
        val pageSize = previousLoaded?.pageSize ?: 100
        val searchTerm = previousLoaded?.search.orEmpty()
        if (busy) return
        busy = true
        val request = ++generation
        val previous = mutableState.value as? NativeMessagesUiState.Loaded
        mutableState.value = if (previous == null) NativeMessagesUiState.Loading
            else previous.copy(error = null, pageLoading = true)
        viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val input = JSONObject().put("limit", pageSize).put("offset", offset)
                        .put("tenantId", tenantFilter ?: JSONObject.NULL)
                    if (searchTerm.isNotBlank()) input.put("search", searchTerm)
                    val result = client.query("notifications.list", input)
                        as? JSONObject ?: throw IllegalStateException("Resposta inválida do servidor.")
                    val rows = result.optJSONArray("data")?.objects().orEmpty().map(::parseMessage)
                    val feedback = if (rows.isEmpty()) emptyMap() else {
                        val response = client.query(
                            "notifications.feedbackSummary",
                            JSONObject().put("notificationIds", JSONArray().apply { rows.forEach { put(it.id) } }),
                        ) as? JSONObject ?: throw IllegalStateException("Resposta inválida para feedback.")
                        parseFeedbackSummary(response)
                    }
                    Triple(rows, result.optInt("total", rows.size), feedback)
                }
                if (request == generation) {
                    val selectedId = (mutableState.value as? NativeMessagesUiState.Loaded)?.selectedId
                        ?.takeIf { id -> page.first.any { it.id == id } }
                    mutableState.value = NativeMessagesUiState.Loaded(
                        messages = page.first,
                        total = page.second,
                        offset = offset,
                        pageSize = pageSize,
                        selectedId = selectedId,
                        feedbackSummary = page.third,
                        pageLoading = false,
                        purgeMessage = (mutableState.value as? NativeMessagesUiState.Loaded)?.purgeMessage,
                        search = searchTerm,
                    )
                    if (selectedId != null) loadDetails(selectedId)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(error = message, pageLoading = false)
                        ?: NativeMessagesUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    fun openDetails(notificationId: Long) {
        if (notificationId <= 0) return
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        mutableState.value = current.copy(
            selectedId = notificationId,
            summary = null,
            feedbackResponders = emptyList(),
            deliveries = emptyList(),
            attachments = emptyList(),
            attachmentsLoading = true,
            attachmentsError = null,
            attachmentPreviewTitle = null,
            attachmentPreviewBytes = null,
            attachmentPreviewLoading = false,
            attachmentPreviewError = null,
            attachmentPlaybackTitle = null,
            attachmentPlayback = null,
            attachmentPlaybackIsAudio = false,
            detailLoading = true,
            error = null,
        )
        loadDetails(notificationId)
    }

    fun closeDetails() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        mutableState.value = current.copy(
            selectedId = null,
            summary = null,
            feedbackResponders = emptyList(),
            deliveries = emptyList(),
            attachments = emptyList(),
            attachmentsLoading = false,
            attachmentsError = null,
            attachmentPreviewTitle = null,
            attachmentPreviewBytes = null,
            attachmentPreviewLoading = false,
            attachmentPreviewError = null,
            attachmentPlaybackTitle = null,
            attachmentPlayback = null,
            attachmentPlaybackIsAudio = false,
            detailLoading = false,
        )
    }

    fun openAttachment(attachment: NativeInboxAttachment) {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.selectedId == null || current.attachments.none { it.id == attachment.id }) return
        val rawUrl = attachment.mediaUrl ?: run {
            mutableState.value = current.copy(attachmentPreviewError = "Anexo sem arquivo disponível.")
            return
        }
        val fileKey = NativeMediaClient.fileKeyFromImageUrl(rawUrl, apiOrigin)
        if (fileKey == null) {
            mutableState.value = current.copy(attachmentPreviewError = "Anexo inválido ou não autorizado.")
            return
        }
        previewGeneration++
        val request = previewGeneration
        previewJob?.cancel()
        mutableState.value = current.copy(
            attachmentPreviewTitle = attachment.filename,
            attachmentPreviewBytes = null,
            attachmentPreviewLoading = true,
            attachmentPreviewError = null,
            attachmentPlaybackTitle = null,
            attachmentPlayback = null,
            attachmentPlaybackIsAudio = false,
        )
        val mgr = manager ?: run {
            mutableState.value = current.copy(attachmentPreviewTitle = attachment.filename, attachmentPreviewLoading = false, attachmentPreviewError = "Servidor não configurado.")
            return
        }
        val isVideo = NativeMediaClient.isLikelyVideoUrl(rawUrl, apiOrigin)
        val isAudio = NativeMediaClient.isLikelyAudioUrl(rawUrl, apiOrigin) && !isVideo
        previewJob = viewModelScope.launch {
            try {
                if (isVideo || isAudio) {
                    val playback = withContext(Dispatchers.IO) {
                        NativeMediaClient(apiOrigin, ManagedTrpcSessions(mgr)).authenticatedPlayback(fileKey)
                    }
                    val latest = mutableState.value as? NativeMessagesUiState.Loaded
                    if (request == previewGeneration && latest?.selectedId == current.selectedId) {
                        mutableState.value = latest.copy(
                            attachmentPreviewLoading = false,
                            attachmentPlaybackTitle = attachment.filename,
                            attachmentPlayback = playback,
                            attachmentPlaybackIsAudio = isAudio,
                        )
                    }
                } else {
                    val bytes = withContext(Dispatchers.IO) {
                        NativeMediaClient(apiOrigin, ManagedTrpcSessions(mgr)).downloadImage(fileKey)
                    }
                    val latest = mutableState.value as? NativeMessagesUiState.Loaded
                    if (request == previewGeneration && latest?.selectedId == current.selectedId) {
                        mutableState.value = latest.copy(
                            attachmentPreviewLoading = false,
                            attachmentPreviewTitle = attachment.filename,
                            attachmentPreviewBytes = bytes,
                        )
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val latest = mutableState.value as? NativeMessagesUiState.Loaded
                if (request == previewGeneration && latest?.selectedId == current.selectedId) {
                    mutableState.value = latest.copy(attachmentPreviewLoading = false, attachmentPreviewError = friendlyMessage(error))
                }
            } finally {
                if (request == previewGeneration) previewJob = null
            }
        }
    }

    fun closeAttachmentPreview() {
        previewGeneration++
        previewJob?.cancel()
        previewJob = null
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        mutableState.value = current.copy(
            attachmentPreviewTitle = null,
            attachmentPreviewBytes = null,
            attachmentPreviewLoading = false,
            attachmentPreviewError = null,
            attachmentPlaybackTitle = null,
            attachmentPlayback = null,
            attachmentPlaybackIsAudio = false,
        )
    }

    fun nextPage() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.offset + current.pageSize < current.total) loadPage(current.offset + current.pageSize)
    }

    fun previousPage() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.offset > 0) loadPage((current.offset - current.pageSize).coerceAtLeast(0))
    }

    fun purgeSent(mode: String, from: String? = null, to: String? = null, days: Int? = null) {
        val mgr = manager ?: run {
            mutableState.value = NativeMessagesUiState.Failed("Servidor não configurado.")
            return
        }
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (purgeBusy) return
        if (mode !in setOf("all", "range", "older_than_days")) {
            mutableState.value = current.copy(purgeMessage = "Modo de limpeza inválido.")
            return
        }
        val input = try {
            buildPurgeInput(mode, from, to, days)
        } catch (error: RuntimeException) {
            mutableState.value = current.copy(purgeMessage = error.message ?: "Período inválido.")
            return
        }
        purgeBusy = true
        val requestGen = generation
        val targetTenant = tenantFilter
        mutableState.value = current.copy(purgeLoading = true, purgeMessage = null, error = null)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)).mutation("notifications.purgeSent", input)
                        as? JSONObject ?: throw IllegalStateException("Resposta inválida do servidor.")
                }
                if (requestGen != generation || targetTenant != tenantFilter) return@launch
                val deleted = result.optInt("deletedNotifications", 0)
                val batches = result.optInt("batches", 0)
                (mutableState.value as? NativeMessagesUiState.Loaded)?.let {
                    mutableState.value = it.copy(
                        purgeLoading = false,
                        purgeMessage = "Limpeza aceita: $deleted mensagem(ns), $batches lote(s).",
                    )
                }
                loadPage(current.offset)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (requestGen != generation || targetTenant != tenantFilter) return@launch
                val message = friendlyMessage(error)
                (mutableState.value as? NativeMessagesUiState.Loaded)?.let {
                    mutableState.value = it.copy(purgeLoading = false, purgeMessage = message)
                }
            } finally {
                if (requestGen == generation) purgeBusy = false
            }
        }
    }

    private fun buildPurgeInput(mode: String, from: String?, to: String?, days: Int?): Any {
        val json = JSONObject().put("tenantId", tenantFilter ?: JSONObject.NULL).put("mode", mode)
        if (mode == "older_than_days") {
            require(days != null && days in 1..3650) { "Informe entre 1 e 3650 dias." }
            json.put("days", days)
            return json
        }
        if (mode == "range") {
            require(!from.isNullOrBlank() && !to.isNullOrBlank()) { "Informe as duas datas do período." }
            val fromInstant = LocalDate.parse(from).atStartOfDay(ZoneOffset.UTC).toInstant()
            val toInstant = LocalDate.parse(to).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusNanos(1)
            require(!fromInstant.isAfter(toInstant)) { "A data inicial deve ser anterior à final." }
            json.put("from", DateTimeFormatter.ISO_INSTANT.format(fromInstant))
                .put("to", DateTimeFormatter.ISO_INSTANT.format(toInstant))
            val values = JSONObject()
                .put("from", org.json.JSONArray().put("Date"))
                .put("to", org.json.JSONArray().put("Date"))
            return TrpcSuperJsonInput(json, JSONObject().put("values", values))
        }
        return json
    }

    private fun loadDetails(notificationId: Long) {
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val detail = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query(
                        "notifications.deliveryMap",
                        JSONObject().put("notificationId", notificationId),
                    ) as? JSONObject ?: throw IllegalStateException("Resposta inválida do servidor.")
                    val summaryJson = result.optJSONObject("summary") ?: JSONObject()
                    val items = result.optJSONArray("items")?.objects().orEmpty().map(::parseDelivery)
                    val summary = NativeDeliverySummary(
                        total = summaryJson.optInt("total"),
                        sent = summaryJson.optInt("sent"),
                        read = summaryJson.optInt("read"),
                        failed = summaryJson.optInt("failed"),
                        pending = summaryJson.optInt("pending"),
                    )
                    val attachmentsResponse = client.query(
                        "files.listByNotificationId",
                        JSONObject().put("notificationId", notificationId),
                    ) as? JSONObject ?: throw IllegalStateException("Resposta inválida para os anexos.")
                    val attachments = attachmentsResponse.optJSONArray("data")?.objects().orEmpty().mapNotNull { row ->
                        val id = row.optLong("id")
                        if (id <= 0) return@mapNotNull null
                        val filename = row.optString("filename").takeUnless { it.isBlank() || it == "null" } ?: "Anexo $id"
                        val fileKey = row.optString("fileKey").takeUnless { it.isBlank() || it == "null" }
                        val url = row.optString("url").takeUnless { it.isBlank() || it == "null" }
                        NativeInboxAttachment(id, filename, fileKey ?: url)
                    }
                    val respondersResponse = client.query(
                        "notifications.feedbackResponders",
                        JSONObject()
                            .put("notificationIds", JSONArray().put(notificationId))
                            .put("limitPerNotification", 100),
                    ) as? JSONObject ?: throw IllegalStateException("Resposta inválida para respondentes.")
                    NativeHistoryDetail(summary, items, attachments, parseFeedbackResponders(respondersResponse, notificationId))
                }
                val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return@launch
                if (request == generation && current.selectedId == notificationId) {
                    mutableState.value = current.copy(
                        summary = detail.summary,
                        feedbackResponders = detail.responders,
                        deliveries = detail.deliveries,
                        attachments = detail.attachments,
                        attachmentsLoading = false,
                        attachmentsError = null,
                        detailLoading = false,
                        error = null,
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return@launch
                if (request == generation && current.selectedId == notificationId) {
                    val message = friendlyMessage(error)
                    mutableState.value = current.copy(
                        detailLoading = false,
                        attachmentsLoading = false,
                        attachmentsError = message,
                        error = message,
                    )
                }
            }
        }
    }

    private fun parseMessage(json: JSONObject): NativeSentMessage {
        val attachments = json.optJSONArray("attachments")?.objects().orEmpty()
        val images = attachments.count { (it.stringOrNull("mimeType") ?: it.stringOrNull("mime")).orEmpty().startsWith("image/") }
        val videos = attachments.count { (it.stringOrNull("mimeType") ?: it.stringOrNull("mime")).orEmpty().startsWith("video/") }
        val single = json.optJSONObject("singleRecipient")
        val groupNames = json.optJSONArray("groupNames")?.let { array ->
            (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { it.isNotBlank() } }
        }.orEmpty()
        val targetIds = json.optJSONArray("targetIds")?.let { array ->
            (0 until array.length()).map { array.optLong(it) }.filter { it > 0 }
        }.orEmpty()
        return NativeSentMessage(
            id = json.optLong("id"),
            title = json.stringOrNull("title") ?: "Sem título",
            content = json.stringOrNull("content").orEmpty(),
            createdAt = json.stringOrNull("createdAt"),
            recipientLabel = json.stringOrNull("recipientLabel") ?: "Destinatários",
            delivered = json.optInt("delivered"),
            read = json.optInt("read"),
            failed = json.optInt("failed"),
            attachmentCount = attachments.size,
            singleRecipientId = single?.optLong("id")?.takeIf { it > 0 },
            singleRecipientName = single?.stringOrNull("name") ?: single?.stringOrNull("openId"),
            groupNames = groupNames,
            targetIds = targetIds,
            targetType = json.stringOrNull("targetType"),
            images = images,
            videos = videos,
            files = attachments.size - images - videos,
        )
    }

    private fun parseFeedbackSummary(json: JSONObject): Map<Long, NativeFeedbackSummary> {
        val byId = json.optJSONObject("byId") ?: return emptyMap()
        val result = mutableMapOf<Long, NativeFeedbackSummary>()
        val keys = byId.keys()
        while (keys.hasNext()) {
            val id = keys.next().toLongOrNull() ?: continue
            val row = byId.optJSONObject(id.toString()) ?: continue
            val counts = mutableMapOf<String, Int>()
            val countKeys = row.keys()
            while (countKeys.hasNext()) {
                val key = countKeys.next()
                if (key != "total") counts[key] = row.optInt(key)
            }
            result[id] = NativeFeedbackSummary(counts, row.optInt("total"))
        }
        return result
    }

    private fun parseFeedbackResponders(json: JSONObject, notificationId: Long): List<NativeFeedbackResponder> {
        val items = json.optJSONObject("byId")
            ?.optJSONObject(notificationId.toString())
            ?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { index ->
            val row = items.optJSONObject(index) ?: return@mapNotNull null
            val feedback = row.stringOrNull("feedback") ?: return@mapNotNull null
            NativeFeedbackResponder(
                name = row.stringOrNull("name") ?: row.stringOrNull("openId") ?: "Usuário",
                email = row.stringOrNull("email"),
                feedback = feedback,
                feedbackAt = row.stringOrNull("feedbackAt"),
                isRead = row.optBoolean("isRead"),
            )
        }
    }

    private fun parseDelivery(json: JSONObject): NativeDelivery = NativeDelivery(
        deliveryId = json.optLong("deliveryId"),
        userId = json.optLong("userId"),
        name = json.stringOrNull("name") ?: "Usuário",
        email = json.stringOrNull("email"),
        status = json.stringOrNull("status") ?: "pending",
        isRead = json.optBoolean("isRead"),
        deliveredAt = json.stringOrNull("deliveredAt"),
        readAt = json.stringOrNull("readAt"),
        errorMessage = json.stringOrNull("errorMessage"),
        feedback = json.stringOrNull("feedback"),
        groupNames = json.optJSONArray("groupNames")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotBlank() }
            }
        }.orEmpty(),
    )

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Você não tem acesso a estas mensagens."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível carregar as mensagens."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão expirou. Entre novamente."
            403 -> "Você não tem acesso a estas mensagens."
            429 -> "Muitas consultas. Aguarde e tente novamente."
            else -> "Não foi possível consultar as mensagens."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> "Não foi possível carregar as mensagens com segurança."
    }
}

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
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException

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
        val deliveries: List<NativeDelivery> = emptyList(),
        val detailLoading: Boolean = false,
        val pageLoading: Boolean = false,
        val error: String? = null,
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
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeMessagesUiState.Hidden
    }

    fun refresh() = loadPage(0)

    fun loadPage(requestedOffset: Int) {
        val mgr = manager ?: run {
            mutableState.value = NativeMessagesUiState.Failed("Servidor não configurado.")
            return
        }
        val offset = requestedOffset.coerceAtLeast(0)
        val pageSize = (mutableState.value as? NativeMessagesUiState.Loaded)?.pageSize ?: 100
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
                    val result = client.query(
                        "notifications.list",
                        JSONObject().put("limit", pageSize).put("offset", offset).put("tenantId", JSONObject.NULL),
                    ) as? JSONObject ?: throw IllegalStateException("Resposta inválida do servidor.")
                    val rows = result.optJSONArray("data")?.objects().orEmpty().map(::parseMessage)
                    rows to result.optInt("total", rows.size)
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
                        pageLoading = false,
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
            deliveries = emptyList(),
            detailLoading = true,
            error = null,
        )
        loadDetails(notificationId)
    }

    fun closeDetails() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        mutableState.value = current.copy(selectedId = null, summary = null, deliveries = emptyList(), detailLoading = false)
    }

    fun nextPage() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.offset + current.pageSize < current.total) loadPage(current.offset + current.pageSize)
    }

    fun previousPage() {
        val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return
        if (current.offset > 0) loadPage((current.offset - current.pageSize).coerceAtLeast(0))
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
                    NativeDeliverySummary(
                        total = summaryJson.optInt("total"),
                        sent = summaryJson.optInt("sent"),
                        read = summaryJson.optInt("read"),
                        failed = summaryJson.optInt("failed"),
                        pending = summaryJson.optInt("pending"),
                    ) to items
                }
                val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return@launch
                if (request == generation && current.selectedId == notificationId) {
                    mutableState.value = current.copy(
                        summary = detail.first,
                        deliveries = detail.second,
                        detailLoading = false,
                        error = null,
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val current = mutableState.value as? NativeMessagesUiState.Loaded ?: return@launch
                if (request == generation && current.selectedId == notificationId) {
                    mutableState.value = current.copy(detailLoading = false, error = friendlyMessage(error))
                }
            }
        }
    }

    private fun parseMessage(json: JSONObject): NativeSentMessage {
        val attachments = json.optJSONArray("attachments")?.length() ?: 0
        return NativeSentMessage(
            id = json.optLong("id"),
            title = json.optString("title", "Sem título"),
            content = json.optString("content"),
            createdAt = json.stringOrNull("createdAt"),
            recipientLabel = json.optString("recipientLabel", "Destinatários"),
            delivered = json.optInt("delivered"),
            read = json.optInt("read"),
            failed = json.optInt("failed"),
            attachmentCount = attachments,
        )
    }

    private fun parseDelivery(json: JSONObject): NativeDelivery = NativeDelivery(
        deliveryId = json.optLong("deliveryId"),
        userId = json.optLong("userId"),
        name = json.optString("name", "Usuário"),
        email = json.stringOrNull("email"),
        status = json.optString("status", "pending"),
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

package work.notifique_me.nativeapp.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import org.json.JSONObject
import work.notifique_me.nativeapp.NativeInboxSyncCoordinator
import java.io.IOException

internal data class NativePersonalAnnouncement(val body: String)
internal data class NativeInboxBranding(
    val brandName: String,
    val brandLogoUrl: String?,
    val supportPhone: String?,
)
internal data class NativeReferralInvite(
    val inviteUrl: String,
    val playStoreUrl: String,
    val iphoneUrl: String,
)

internal sealed interface NativeInboxUiState {
    data object Hidden : NativeInboxUiState
    data object Loading : NativeInboxUiState
    data object SessionExpired : NativeInboxUiState
    data class Failed(val message: String) : NativeInboxUiState
    data class Loaded(
        val items: List<NativeInboxItem>,
        val unreadCount: Int,
        val nextOffset: Int?,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: String? = null,
        val announcement: NativePersonalAnnouncement? = null,
        val announcementError: String? = null,
        val branding: NativeInboxBranding? = null,
        val brandingError: String? = null,
        val referralInvite: NativeReferralInvite? = null,
        val isCreatingReferral: Boolean = false,
        val actionError: String? = null,
        val isMarkingAllRead: Boolean = false,
        val isClearingAll: Boolean = false,
        val messageActionError: String? = null,
    ) : NativeInboxUiState
}

/** Foreground Inbox and background reconciliation share one process-wide session/network lock. */
internal class NativeInboxViewModel(application: Application) : AndroidViewModel(application) {
    private val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi)
    private val store = KeystoreSessionStore(application)
    private val manager = api?.let { NativeSessionManager(it, store) }
    private val mutableState = MutableStateFlow<NativeInboxUiState>(NativeInboxUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private val markReadQueue = NativeInboxReadQueue()
    private var generation = 0
    private var requestJob: Job? = null
    private var referralJob: Job? = null

    fun clear() {
        generation++
        requestJob?.cancel()
        requestJob = null
        referralJob?.cancel()
        referralJob = null
        busy = false
        markReadQueue.clear()
        mutableState.value = NativeInboxUiState.Hidden
    }

    fun refresh() {
        if (api == null || manager == null) {
            mutableState.value = NativeInboxUiState.Failed("Servidor não configurado nesta versão.")
            return
        }
        if (busy) return
        busy = true
        val previous = mutableState.value as? NativeInboxUiState.Loaded
        mutableState.value = previous?.copy(isRefreshing = true, error = null) ?: NativeInboxUiState.Loading
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val page = fetchPage(0)
                        val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(manager))
                        val announcement = try {
                            val response = client.query("tenant.myAnnouncement") as? JSONObject
                                ?: throw IllegalStateException("Resposta inválida do aviso pessoal.")
                            val body = response.optString("body").takeUnless {
                                response.isNull("body") || it.isBlank() || it == "null"
                            }
                            val enabled = response.optBoolean("enabled")
                            (if (enabled && body != null) NativePersonalAnnouncement(body) else null) to null
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            null to friendlyMessage(error)
                        }
                        val branding = try {
                            val response = client.query("tenant.getSubscription") as? JSONObject
                                ?: throw IllegalStateException("Resposta inválida dos dados da empresa.")
                            val data = response.optJSONObject("branding")
                            val name = data?.optString("brandName").orEmpty()
                                .takeUnless { it.isBlank() || it == "null" }
                                ?: response.optString("name").takeUnless { it.isBlank() || it == "null" }
                                ?: "Notifique-me"
                            NativeInboxBranding(
                                brandName = name,
                                brandLogoUrl = resolveTenantLogo(data?.optString("brandLogoUrl")),
                                supportPhone = data?.optString("supportPhone")?.takeUnless { it.isBlank() || it == "null" },
                            ) to null
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            null to friendlyMessage(error)
                        }
                        Triple(page, announcement, branding)
                    }
                }
                mutableState.value = NativeInboxUiState.Loaded(
                    items = snapshot.first.items,
                    unreadCount = snapshot.first.unreadCount,
                    nextOffset = snapshot.first.nextOffset,
                    announcement = snapshot.second.first,
                    announcementError = snapshot.second.second,
                    branding = snapshot.third.first,
                    brandingError = snapshot.third.second,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(isRefreshing = false, error = message)
                        ?: NativeInboxUiState.Failed(message)
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                    drainQueuedMarkReads()
                }
            }
        }
    }

    fun loadMore() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val offset = current.nextOffset ?: return
        if (busy || current.isLoadingMore) return
        busy = true
        mutableState.value = current.copy(isLoadingMore = true, error = null)
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        fetchPage(offset)
                    }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: current
                val known = latest.items.mapTo(mutableSetOf()) { it.deliveryId }
                mutableState.value = latest.copy(
                    items = latest.items + page.items.filterNot { it.deliveryId in known },
                    unreadCount = page.unreadCount,
                    nextOffset = page.nextOffset,
                    isLoadingMore = false,
                    error = null,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: current
                    mutableState.value = latest.copy(isLoadingMore = false, error = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                    drainQueuedMarkReads()
                }
            }
        }
    }

    fun markRead(deliveryId: Long) {
        if (deliveryId <= 0 || manager == null) return
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.items.none { it.deliveryId == deliveryId && !it.isRead }) return
        if (markReadQueue.enqueue(deliveryId)) drainQueuedMarkReads()
    }

    private fun drainQueuedMarkReads() {
        if (busy) return
        if (manager == null) {
            markReadQueue.clear()
            return
        }
        while (true) {
            val current = mutableState.value as? NativeInboxUiState.Loaded
            if (current == null) {
                markReadQueue.clear()
                return
            }
            val deliveryId = markReadQueue.takeNext() ?: return
            if (current.items.none { it.deliveryId == deliveryId && !it.isRead }) {
                markReadQueue.complete(deliveryId)
                continue
            }
            busy = true
            mutableState.value = current.copy(error = null)
            val requestGeneration = ++generation
            requestJob = viewModelScope.launch {
                try {
                    val unreadCount = withContext(Dispatchers.IO) {
                        NativeInboxSyncCoordinator.runForeground {
                            val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(manager))
                            client.mutation("notifications.markAsRead", JSONObject().put("deliveryId", deliveryId))
                            val count = client.query("notifications.inboxCount") as? JSONObject
                                ?: throw IllegalStateException("Contagem de avisos inválida.")
                            count.getInt("count")
                        }
                    }
                    val readAt = java.util.Date()
                    mutableState.value = current.copy(
                        items = current.items.map { item ->
                            if (item.deliveryId == deliveryId) item.copy(isRead = true, readAt = readAt) else item
                        },
                        unreadCount = unreadCount,
                        error = null,
                    )
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if ((error is NativeAuthException && error.httpStatus == 401) ||
                        (error is TrpcException && error.isUnauthorized)) {
                        mutableState.value = NativeInboxUiState.SessionExpired
                    } else {
                        mutableState.value = current.copy(error = friendlyMessage(error))
                    }
                } finally {
                    markReadQueue.complete(deliveryId)
                    if (requestGeneration == generation) {
                        busy = false
                        requestJob = null
                        drainQueuedMarkReads()
                    }
                }
            }
            return
        }
    }

    fun setFeedback(deliveryId: Long, feedbackKey: String) {
        if (deliveryId <= 0 || busy || manager == null ||
            !feedbackKey.matches(Regex("^[a-z0-9_]{1,80}$"))) return
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val item = current.items.firstOrNull { it.deliveryId == deliveryId } ?: return
        val allowedFeedback = item.feedbackOptions.ifEmpty { NATIVE_LEGACY_FEEDBACK_OPTIONS }
        if (item.feedback != null || allowedFeedback.none { it.key == feedbackKey }) return
        busy = true
        mutableState.value = current.copy(messageActionError = null)
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(manager))
                        val result = client.mutation(
                            "notifications.setFeedback",
                            JSONObject().put("deliveryId", deliveryId).put("feedback", feedbackKey),
                        ) as? JSONObject ?: throw IllegalStateException("Resposta inválida ao enviar resposta.")
                        require(result.optBoolean("success"))
                    }
                }
                mutableState.value = current.copy(
                    items = current.items.map { row ->
                        if (row.deliveryId == deliveryId) row.copy(feedback = feedbackKey, feedbackAt = java.util.Date()) else row
                    },
                    messageActionError = null,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    mutableState.value = current.copy(messageActionError = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                    drainQueuedMarkReads()
                }
            }
        }
    }

    fun markAllRead() = mutateInboxMessages("notifications.markAllAsRead")

    fun clearAll() = mutateInboxMessages("notifications.clearAll")

    private fun mutateInboxMessages(procedure: String) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (busy || current.items.isEmpty()) return
        val isClear = procedure == "notifications.clearAll"
        busy = true
        mutableState.value = current.copy(
            isMarkingAllRead = !isClear,
            isClearingAll = isClear,
            messageActionError = null,
        )
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val client = TrpcClient(
                            BuildConfig.API_ORIGIN,
                            ManagedTrpcSessions(manager ?: throw NativeAuthException(401, "Sessão ausente")),
                        )
                        val result = client.mutation(procedure) as? JSONObject
                            ?: throw IllegalStateException("Resposta inválida ao atualizar as mensagens.")
                        require(result.optBoolean("success"))
                    }
                }
                val now = java.util.Date()
                mutableState.value = current.copy(
                    items = if (isClear) emptyList() else current.items.map { item ->
                        item.copy(isRead = true, readAt = item.readAt ?: now)
                    },
                    unreadCount = 0,
                    nextOffset = if (isClear) null else current.nextOffset,
                    isMarkingAllRead = false,
                    isClearingAll = false,
                    messageActionError = null,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is NativeAuthException && error.httpStatus == 401 ||
                    error is TrpcException && error.isUnauthorized) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    mutableState.value = current.copy(
                        isMarkingAllRead = false,
                        isClearingAll = false,
                        messageActionError = friendlyMessage(error),
                    )
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                    drainQueuedMarkReads()
                }
            }
        }
    }

    fun createReferral() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.isCreatingReferral) return
        mutableState.value = current.copy(isCreatingReferral = true, actionError = null, referralInvite = null)
        referralJob?.cancel()
        referralJob = viewModelScope.launch {
            try {
                val invite = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(
                            manager ?: throw NativeAuthException(401, "Sessão ausente"),
                        ))
                        val response = client.mutation("referrals.createInvite") as? JSONObject
                            ?: throw IllegalStateException("Resposta inválida ao criar convite.")
                        val inviteUrl = response.optString("inviteUrl")
                        val playStoreUrl = response.optString("playStoreUrl")
                        val iphoneUrl = response.optString("iphoneUrl")
                        require(isHttpsUrl(inviteUrl) && isHttpsUrl(playStoreUrl) && isHttpsUrl(iphoneUrl))
                        NativeReferralInvite(inviteUrl, playStoreUrl, iphoneUrl)
                    }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                mutableState.value = latest.copy(isCreatingReferral = false, referralInvite = invite, actionError = null)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                mutableState.value = latest.copy(isCreatingReferral = false, actionError = friendlyMessage(error))
            } finally {
                referralJob = null
            }
        }
    }

    fun consumeReferralInvite() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.referralInvite != null) mutableState.value = current.copy(referralInvite = null)
    }

    private fun resolveTenantLogo(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return runCatching {
            val origin = java.net.URI(BuildConfig.API_ORIGIN)
            val parsed = java.net.URI(value)
            when {
                !parsed.isAbsolute && value.startsWith("/") && !value.startsWith("//") ->
                    BuildConfig.API_ORIGIN.trimEnd('/') + value
                parsed.isAbsolute && parsed.scheme == "https" &&
                    parsed.host.equals(origin.host, ignoreCase = true) && parsed.port == origin.port -> value
                else -> null
            }
        }.getOrNull()
    }

    private fun isHttpsUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.rawQuery?.contains("token=") != true
    }.getOrDefault(false)

    private fun fetchPage(offset: Int): NativeInboxPage {
        val client = TrpcClient(
            BuildConfig.API_ORIGIN,
            ManagedTrpcSessions(manager ?: throw NativeAuthException(401, "Sessão ausente")),
        )
        val inbox = client.query(
            "notifications.inboxList",
            JSONObject().put("limit", NATIVE_INBOX_PAGE_SIZE).put("offset", offset),
        ) as? JSONObject ?: throw IllegalStateException("Resposta da caixa de avisos inválida.")
        val count = client.query("notifications.inboxCount") as? JSONObject
            ?: throw IllegalStateException("Contagem de avisos inválida.")
        return NativeInboxPage.parseTrpc(inbox, count, limit = NATIVE_INBOX_PAGE_SIZE, offset = offset)
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão não está mais válida. Entre novamente."
            error.isForbidden -> error.message ?: "Este recurso não está disponível para esta conta."
            error.isRateLimited -> "Muitas consultas. Aguarde um pouco e tente novamente."
            else -> error.message ?: "Não foi possível concluir a solicitação."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão não está mais válida. Entre novamente."
            403 -> "A caixa de avisos não está disponível para esta conta."
            429 -> "Muitas consultas. Aguarde um pouco e tente novamente."
            in 500..599 -> "Serviço temporariamente indisponível. Tente novamente."
            else -> "Não foi possível consultar seus avisos."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> "Não foi possível atualizar seus avisos com segurança."
    }

    private companion object {
        const val NATIVE_INBOX_PAGE_SIZE = 20
    }
}

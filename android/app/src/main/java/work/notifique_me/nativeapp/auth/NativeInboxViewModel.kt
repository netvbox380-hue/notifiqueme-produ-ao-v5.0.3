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
import org.json.JSONObject
import work.notifique_me.nativeapp.NativeInboxSyncCoordinator
import java.io.IOException

internal data class NativePersonalAnnouncement(val body: String)

internal sealed interface NativeInboxUiState {
    data object Hidden : NativeInboxUiState
    data object Loading : NativeInboxUiState
    data object SessionExpired : NativeInboxUiState
    data class Failed(val message: String) : NativeInboxUiState
    data class Loaded(
        val items: List<NativeInboxItem>,
        val unreadCount: Int,
        val nextBeforeDeliveryId: Long?,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: String? = null,
        val announcement: NativePersonalAnnouncement? = null,
        val announcementError: String? = null,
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
    private var generation = 0
    private var requestJob: Job? = null

    fun clear() {
        generation++
        requestJob?.cancel()
        requestJob = null
        busy = false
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
                        val session = manager.refreshIfNeeded()
                        val page = fetchPage(session, null)
                        val announcement = try {
                            val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(manager))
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
                        Triple(page, announcement.first, announcement.second)
                    }
                }
                mutableState.value = NativeInboxUiState.Loaded(
                    items = snapshot.first.items,
                    unreadCount = snapshot.first.unreadCount,
                    nextBeforeDeliveryId = snapshot.first.nextBeforeDeliveryId,
                    announcement = snapshot.second,
                    announcementError = snapshot.third,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is NativeAuthException && error.httpStatus == 401) {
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
                }
            }
        }
    }

    fun loadMore() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val cursor = current.nextBeforeDeliveryId ?: return
        if (busy || current.isLoadingMore) return
        busy = true
        mutableState.value = current.copy(isLoadingMore = true, error = null)
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val session = manager?.refreshIfNeeded() ?: throw NativeAuthException(401, "Sessão ausente")
                        fetchPage(session, cursor)
                    }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: current
                val known = latest.items.mapTo(mutableSetOf()) { it.deliveryId }
                mutableState.value = latest.copy(
                    items = latest.items + page.items.filterNot { it.deliveryId in known },
                    unreadCount = page.unreadCount,
                    nextBeforeDeliveryId = page.nextBeforeDeliveryId,
                    isLoadingMore = false,
                    error = null,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is NativeAuthException && error.httpStatus == 401) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: current
                    mutableState.value = latest.copy(isLoadingMore = false, error = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                }
            }
        }
    }

    fun markRead(deliveryId: Long) {
        if (deliveryId <= 0 || busy || api == null || manager == null) return
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.items.none { it.deliveryId == deliveryId && !it.isRead }) return
        busy = true
        mutableState.value = current.copy(error = null)
        val requestGeneration = ++generation
        requestJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val session = manager.refreshIfNeeded()
                        try {
                            api.markInboxRead(session, deliveryId)
                        } catch (unauthorized: NativeAuthException) {
                            if (!unauthorized.isUnauthorized) throw unauthorized
                            api.markInboxRead(manager.refreshIfNeeded(session.accessToken), deliveryId)
                        }
                        fetchPageAfterRead()
                    }
                }
                mutableState.value = NativeInboxUiState.Loaded(page.items, page.unreadCount, page.nextBeforeDeliveryId)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is NativeAuthException && error.httpStatus == 401) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    mutableState.value = current.copy(error = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) {
                    busy = false
                    requestJob = null
                }
            }
        }
    }

    private fun fetchPage(session: NativeSession, before: Long?): NativeInboxPage {
        return try {
            api!!.inbox(session, limit = 50, beforeDeliveryId = before)
        } catch (unauthorized: NativeAuthException) {
            if (!unauthorized.isUnauthorized) throw unauthorized
            val rotated = manager!!.refreshIfNeeded(session.accessToken)
            api!!.inbox(rotated, limit = 50, beforeDeliveryId = before)
        }
    }

    private fun fetchPageAfterRead(): NativeInboxPage {
        val session = manager!!.refreshIfNeeded()
        return fetchPage(session, null)
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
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
}

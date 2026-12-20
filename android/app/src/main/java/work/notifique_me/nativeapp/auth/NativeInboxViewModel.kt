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
import work.notifique_me.nativeapp.api.NativeMediaClient
import work.notifique_me.nativeapp.api.NativeMediaPlayback
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import org.json.JSONObject
import work.notifique_me.nativeapp.NativeInboxNotificationDispatcher
import work.notifique_me.nativeapp.observeNativeInboxChanges
import work.notifique_me.nativeapp.NativeInboxSyncCoordinator
import work.notifique_me.nativeapp.NativeInboxSyncRunner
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
        val previewDeliveryId: Long? = null,
        val previewImageBytes: ByteArray? = null,
        val isLoadingImage: Boolean = false,
        val imagePreviewError: String? = null,
        val previewTitle: String? = null,
        val attachmentsDeliveryId: Long? = null,
        val attachmentsTitle: String? = null,
        val attachments: List<NativeInboxAttachment> = emptyList(),
        val attachmentsLoaded: Boolean = false,
        val isLoadingAttachments: Boolean = false,
        val attachmentsError: String? = null,
        val playbackDeliveryId: Long? = null,
        val playbackRawUrl: String? = null,
        val playbackTitle: String? = null,
        val playback: NativeMediaPlayback? = null,
        val playbackIsAudio: Boolean = false,
        val playbackError: String? = null,
    ) : NativeInboxUiState
}

/** Foreground Inbox and background reconciliation share one process-wide session/network lock. */
internal class NativeInboxViewModel(application: Application) : AndroidViewModel(application) {
    private val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi)
    private val store = KeystoreSessionStore(application)
    private val manager = api?.let { NativeSessionManager(it, store) }
    private val mediaClient = manager?.let {
        NativeMediaClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(it))
    }
    private val mutableState = MutableStateFlow<NativeInboxUiState>(NativeInboxUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var pendingRefresh = false
    private var pendingAlertOnNew = false
    private val markReadQueue = NativeInboxReadQueue()
    private var generation = 0
    private var lastKnownMaxDeliveryId: Long? = null
    private var requestJob: Job? = null
    private var referralJob: Job? = null
    private var mediaJob: Job? = null
    private var mediaGeneration = 0
    private var attachmentsJob: Job? = null
    private var attachmentsGeneration = 0
    private var playbackJob: Job? = null
    private var playbackGeneration = 0

    init {
        // FCM notification+data messages invoke onMessageReceived while the app is foregrounded.
        // Background WorkManager reconciliation intentionally defers in this state, so this
        // collector must refresh the authenticated Inbox and publish only newly unread deliveries.
        observeNativeInboxChanges(viewModelScope) {
            refresh(alertOnNew = true)
        }
    }

    fun clear() {
        generation++
        requestJob?.cancel()
        requestJob = null
        referralJob?.cancel()
        referralJob = null
        mediaGeneration++
        mediaJob?.cancel()
        mediaJob = null
        attachmentsGeneration++
        attachmentsJob?.cancel()
        attachmentsJob = null
        playbackGeneration++
        playbackJob?.cancel()
        playbackJob = null
        busy = false
        pendingRefresh = false
        pendingAlertOnNew = false
        lastKnownMaxDeliveryId = null
        markReadQueue.clear()
        mutableState.value = NativeInboxUiState.Hidden
    }

    fun refresh(alertOnNew: Boolean = false) {
        if (api == null || manager == null) {
            mutableState.value = NativeInboxUiState.Failed("Servidor não configurado nesta versão.")
            return
        }
        if (busy) {
            pendingRefresh = true
            if (alertOnNew) pendingAlertOnNew = true
            return
        }
        busy = true
        pendingRefresh = false
        val effectiveAlertOnNew = alertOnNew || pendingAlertOnNew
        pendingAlertOnNew = false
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
                if (requestGeneration != generation) return@launch
                val previousMax = lastKnownMaxDeliveryId
                val page = snapshot.first
                val currentMax = page.items.maxOfOrNull { it.deliveryId } ?: 0L
                val readIds = page.items.filter { it.isRead }.mapTo(hashSetOf()) { it.deliveryId }
                val app = getApplication<Application>()
                withContext(Dispatchers.IO) {
                    NativeInboxNotificationDispatcher.reconcileActiveAlerts(app, readIds, page.unreadCount)
                    // Publish newly received alerts before committing the foreground watermark.
                    // If Android rejects publication or the dedup ledger cannot be persisted,
                    // leave progress unchanged so this delivery remains eligible for retry.
                    if (effectiveAlertOnNew && previousMax != null) {
                        val newUnread = page.items.filter { !it.isRead && it.deliveryId > previousMax }
                        if (newUnread.isNotEmpty()) {
                            NativeInboxNotificationDispatcher.dispatch(
                                app,
                                NativeInboxPage(newUnread, page.unreadCount, null),
                            )
                        }
                    }
                    // A failed progress write is also retryable: the notification ledger uses
                    // stable delivery tags, so replay replaces an existing alert rather than duplicating it.
                    NativeInboxSyncRunner.syncWatermarkFromForeground(app, currentMax)
                }
                lastKnownMaxDeliveryId = maxOf(previousMax ?: 0L, currentMax)
                val latestLoaded = mutableState.value as? NativeInboxUiState.Loaded
                mutableState.value = if (latestLoaded != null) {
                    // Preserve active fullscreen image preview, video/audio playback, attachments
                    // modal, and referral dialog state across background/live inbox refreshes.
                    latestLoaded.copy(
                        items = page.items,
                        unreadCount = page.unreadCount,
                        nextOffset = page.nextOffset,
                        isRefreshing = false,
                        error = null,
                        announcement = snapshot.second.first,
                        announcementError = snapshot.second.second,
                        branding = snapshot.third.first,
                        brandingError = snapshot.third.second,
                    )
                } else {
                    NativeInboxUiState.Loaded(
                        items = page.items,
                        unreadCount = page.unreadCount,
                        nextOffset = page.nextOffset,
                        announcement = snapshot.second.first,
                        announcementError = snapshot.second.second,
                        branding = snapshot.third.first,
                        brandingError = snapshot.third.second,
                    )
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (requestGeneration != generation) return@launch
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(isRefreshing = false, error = message)
                        ?: NativeInboxUiState.Failed(message)
                }
            } finally {
                if (requestGeneration == generation) finishBusyWork()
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
                if (requestGeneration != generation) return@launch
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
                if (requestGeneration != generation) return@launch
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: current
                    mutableState.value = latest.copy(isLoadingMore = false, error = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) finishBusyWork()
            }
        }
    }

    fun markRead(deliveryId: Long) {
        if (deliveryId <= 0 || manager == null) return
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.items.none { it.deliveryId == deliveryId && !it.isRead }) return
        if (markReadQueue.enqueue(deliveryId)) drainQueuedMarkReads()
    }

    private fun finishBusyWork() {
        busy = false
        requestJob = null
        if (pendingRefresh && mutableState.value !is NativeInboxUiState.SessionExpired) {
            val shouldAlert = pendingAlertOnNew
            pendingRefresh = false
            pendingAlertOnNew = false
            refresh(alertOnNew = shouldAlert)
        } else {
            pendingRefresh = false
            pendingAlertOnNew = false
            drainQueuedMarkReads()
        }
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
                    if (requestGeneration != generation) return@launch
                    val readAt = java.util.Date()
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    mutableState.value = latest.copy(
                        items = latest.items.map { item ->
                            if (item.deliveryId == deliveryId) item.copy(isRead = true, readAt = readAt) else item
                        },
                        unreadCount = unreadCount,
                        error = null,
                    )
                    NativeInboxNotificationDispatcher.cancelForDelivery(getApplication(), deliveryId, unreadCount)
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (requestGeneration != generation) return@launch
                    if ((error is NativeAuthException && error.httpStatus == 401) ||
                        (error is TrpcException && error.isUnauthorized)) {
                        mutableState.value = NativeInboxUiState.SessionExpired
                    } else {
                        val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                        mutableState.value = latest.copy(error = friendlyMessage(error))
                    }
                } finally {
                    markReadQueue.complete(deliveryId)
                    if (requestGeneration == generation) finishBusyWork()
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
                if (requestGeneration != generation) return@launch
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                mutableState.value = latest.copy(
                    items = latest.items.map { row ->
                        if (row.deliveryId == deliveryId) row.copy(feedback = feedbackKey, feedbackAt = java.util.Date()) else row
                    },
                    messageActionError = null,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (requestGeneration != generation) return@launch
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    mutableState.value = latest.copy(messageActionError = friendlyMessage(error))
                }
            } finally {
                if (requestGeneration == generation) finishBusyWork()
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
                if (requestGeneration != generation) return@launch
                val now = java.util.Date()
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                mutableState.value = latest.copy(
                    items = if (isClear) emptyList() else latest.items.map { item ->
                        item.copy(isRead = true, readAt = item.readAt ?: now)
                    },
                    unreadCount = 0,
                    nextOffset = if (isClear) null else latest.nextOffset,
                    isMarkingAllRead = false,
                    isClearingAll = false,
                    messageActionError = null,
                )
                NativeInboxNotificationDispatcher.cancelAllActive(getApplication())
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (requestGeneration != generation) return@launch
                if (error is NativeAuthException && error.httpStatus == 401 ||
                    error is TrpcException && error.isUnauthorized) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    mutableState.value = latest.copy(
                        isMarkingAllRead = false,
                        isClearingAll = false,
                        messageActionError = friendlyMessage(error),
                    )
                }
            } finally {
                if (requestGeneration == generation) finishBusyWork()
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
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    mutableState.value = latest.copy(isCreatingReferral = false, actionError = friendlyMessage(error))
                }
            } finally {
                referralJob = null
            }
        }
    }

    fun consumeReferralInvite() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.referralInvite != null) mutableState.value = current.copy(referralInvite = null)
    }

    fun loadImagePreview(deliveryId: Long) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val item = current.items.firstOrNull { it.deliveryId == deliveryId } ?: return
        val imageUrl = item.imageUrl ?: return
        startImagePreview(deliveryId, imageUrl, item.title)
    }

    fun loadAttachmentPreview(deliveryId: Long, mediaUrl: String, title: String) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        if (current.attachmentsDeliveryId != deliveryId ||
            current.attachments.none { it.mediaUrl == mediaUrl }) return
        startImagePreview(deliveryId, mediaUrl, title)
        closeAttachments()
    }

    private fun startImagePreview(deliveryId: Long, rawMediaUrl: String, title: String) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val client = mediaClient ?: run {
            mutableState.value = current.copy(
                previewDeliveryId = deliveryId,
                previewTitle = title,
                isLoadingImage = false,
                imagePreviewError = "Servidor não configurado nesta versão.",
            )
            return
        }
        val fileKey = NativeMediaClient.fileKeyFromImageUrl(rawMediaUrl, BuildConfig.API_ORIGIN)
        if (fileKey == null) {
            mutableState.value = current.copy(
                previewDeliveryId = deliveryId,
                previewTitle = title,
                isLoadingImage = false,
                imagePreviewError = "Esta imagem não usa o armazenamento autenticado do Notifique-me.",
            )
            return
        }

        mediaGeneration++
        val requestGeneration = mediaGeneration
        mediaJob?.cancel()
        mutableState.value = current.copy(
            previewDeliveryId = deliveryId,
            previewTitle = title,
            previewImageBytes = null,
            isLoadingImage = true,
            imagePreviewError = null,
        )
        mediaJob = viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground { client.downloadImage(fileKey) }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                if (latest.previewDeliveryId == deliveryId && requestGeneration == mediaGeneration) {
                    mutableState.value = latest.copy(
                        previewImageBytes = bytes,
                        isLoadingImage = false,
                        imagePreviewError = null,
                    )
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    if (latest.previewDeliveryId == deliveryId && requestGeneration == mediaGeneration) {
                        mutableState.value = latest.copy(
                            isLoadingImage = false,
                            imagePreviewError = friendlyMediaMessage(error),
                        )
                    }
                }
            } finally {
                if (requestGeneration == mediaGeneration) mediaJob = null
            }
        }
    }

    fun closeImagePreview() {
        mediaGeneration++
        mediaJob?.cancel()
        mediaJob = null
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        mutableState.value = current.copy(
            previewDeliveryId = null,
            previewTitle = null,
            previewImageBytes = null,
            isLoadingImage = false,
            imagePreviewError = null,
        )
    }

    fun loadMediaPlayback(deliveryId: Long, rawMediaUrl: String, title: String) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val isVideo = NativeMediaClient.isLikelyVideoUrl(rawMediaUrl, BuildConfig.API_ORIGIN)
        val isAudio = NativeMediaClient.isLikelyAudioUrl(rawMediaUrl, BuildConfig.API_ORIGIN) && !isVideo
        if (!isVideo && !isAudio) return

        val client = mediaClient
        val fileKey = NativeMediaClient.fileKeyFromImageUrl(rawMediaUrl, BuildConfig.API_ORIGIN)
        if (fileKey == null && !NativeMediaClient.isExternalHttpsImageUrl(rawMediaUrl, BuildConfig.API_ORIGIN)) {
            mutableState.value = current.copy(
                playbackDeliveryId = deliveryId,
                playbackRawUrl = rawMediaUrl,
                playbackTitle = title,
                playback = null,
                playbackIsAudio = isAudio,
                playbackError = "Este arquivo não usa uma origem HTTPS permitida.",
            )
            return
        }

        playbackGeneration++
        val requestGeneration = playbackGeneration
        playbackJob?.cancel()
        mutableState.value = current.copy(
            playbackDeliveryId = deliveryId,
            playbackRawUrl = rawMediaUrl,
            playbackTitle = title,
            playback = null,
            playbackIsAudio = isAudio,
            playbackError = null,
        )
        playbackJob = viewModelScope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    if (fileKey != null) {
                        client?.authenticatedPlayback(fileKey)
                            ?: throw NativeAuthException(503, "Servidor não configurado nesta versão.")
                    } else {
                        NativeMediaPlayback(rawMediaUrl, emptyMap())
                    }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                if (requestGeneration == playbackGeneration && latest.playbackRawUrl == rawMediaUrl) {
                    mutableState.value = latest.copy(playback = source, playbackError = null)
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    if (requestGeneration == playbackGeneration && latest.playbackRawUrl == rawMediaUrl) {
                        mutableState.value = latest.copy(playback = null, playbackError = friendlyMediaMessage(error))
                    }
                }
            } finally {
                if (requestGeneration == playbackGeneration) playbackJob = null
            }
        }
    }

    fun retryMediaPlayback() {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val deliveryId = current.playbackDeliveryId ?: return
        val rawUrl = current.playbackRawUrl ?: return
        loadMediaPlayback(deliveryId, rawUrl, current.playbackTitle ?: "Mídia")
    }

    fun closeMediaPlayback() {
        playbackGeneration++
        playbackJob?.cancel()
        playbackJob = null
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        mutableState.value = current.copy(
            playbackDeliveryId = null,
            playbackRawUrl = null,
            playbackTitle = null,
            playback = null,
            playbackIsAudio = false,
            playbackError = null,
        )
    }

    fun loadAttachments(deliveryId: Long) {
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        val item = current.items.firstOrNull { it.deliveryId == deliveryId } ?: return
        if (current.attachmentsDeliveryId == deliveryId &&
            (current.isLoadingAttachments || current.attachmentsLoaded)) return

        attachmentsGeneration++
        val requestGeneration = attachmentsGeneration
        attachmentsJob?.cancel()
        mutableState.value = current.copy(
            attachmentsDeliveryId = deliveryId,
            attachmentsTitle = item.title,
            attachments = emptyList(),
            attachmentsLoaded = false,
            isLoadingAttachments = true,
            attachmentsError = null,
        )
        attachmentsJob = viewModelScope.launch {
            try {
                val attachments = withContext(Dispatchers.IO) {
                    NativeInboxSyncCoordinator.runForeground {
                        val client = TrpcClient(
                            BuildConfig.API_ORIGIN,
                            ManagedTrpcSessions(manager ?: throw NativeAuthException(401, "Sessão ausente")),
                        )
                        val response = client.query(
                            "files.listByNotificationId",
                            JSONObject().put("notificationId", item.notificationId),
                        ) as? JSONObject ?: throw IllegalStateException("Resposta inválida para os anexos.")
                        if (!response.optBoolean("success")) {
                            throw IllegalStateException("Não foi possível consultar os anexos.")
                        }
                        val rows = response.optJSONArray("data")
                            ?: throw IllegalStateException("Resposta inválida para os anexos.")
                        (0 until rows.length()).map { index ->
                            val row = rows.getJSONObject(index)
                            val id = row.getLong("id")
                            require(id > 0)
                            val filename = row.optString("filename").takeUnless {
                                it.isBlank() || it == "null"
                            } ?: "Anexo $id"
                            val fileKey = row.optString("fileKey").takeUnless {
                                it.isBlank() || it == "null"
                            }
                            val url = row.optString("url").takeUnless {
                                it.isBlank() || it == "null"
                            }
                            NativeInboxAttachment(id, filename, fileKey ?: url)
                        }
                    }
                }
                val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                if (latest.attachmentsDeliveryId == deliveryId && requestGeneration == attachmentsGeneration) {
                    mutableState.value = latest.copy(
                        attachments = attachments,
                        attachmentsLoaded = true,
                        isLoadingAttachments = false,
                        attachmentsError = null,
                    )
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if ((error is NativeAuthException && error.httpStatus == 401) ||
                    (error is TrpcException && error.isUnauthorized)) {
                    mutableState.value = NativeInboxUiState.SessionExpired
                } else {
                    val latest = mutableState.value as? NativeInboxUiState.Loaded ?: return@launch
                    if (latest.attachmentsDeliveryId == deliveryId && requestGeneration == attachmentsGeneration) {
                        mutableState.value = latest.copy(
                            isLoadingAttachments = false,
                            attachmentsError = friendlyMessage(error),
                        )
                    }
                }
            } finally {
                if (requestGeneration == attachmentsGeneration) attachmentsJob = null
            }
        }
    }

    fun closeAttachments() {
        attachmentsGeneration++
        attachmentsJob?.cancel()
        attachmentsJob = null
        val current = mutableState.value as? NativeInboxUiState.Loaded ?: return
        mutableState.value = current.copy(
            attachmentsDeliveryId = null,
            attachmentsTitle = null,
            attachments = emptyList(),
            attachmentsLoaded = false,
            isLoadingAttachments = false,
            attachmentsError = null,
        )
    }

    private fun resolveTenantLogo(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return runCatching {
            val origin = java.net.URI(BuildConfig.API_ORIGIN)
            val parsed = java.net.URI(value)
            val originPort = if (origin.port == -1 && origin.scheme.equals("https", true)) 443 else origin.port
            val parsedPort = if (parsed.port == -1 && parsed.scheme.equals("https", true)) 443 else parsed.port
            when {
                !parsed.isAbsolute && value.startsWith("/") && !value.startsWith("//") ->
                    BuildConfig.API_ORIGIN.trimEnd('/') + value
                parsed.isAbsolute && parsed.scheme.equals("https", true) &&
                    parsed.host.equals(origin.host, ignoreCase = true) && parsedPort == originPort -> value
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

    private fun friendlyMediaMessage(error: Exception): String = when (error) {
        is NativeAuthException -> when (error.httpStatus) {
            403 -> "Sem acesso a esta imagem."
            404 -> "Imagem não encontrada."
            413 -> "A imagem é grande demais para a visualização."
            415 -> "Este arquivo não é uma imagem compatível."
            429 -> "Muitas tentativas. Aguarde e tente novamente."
            in 500..599 -> "Serviço temporariamente indisponível. Tente novamente."
            else -> "Não foi possível carregar a imagem."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> "Não foi possível carregar a imagem com segurança."
    }

    private companion object {
        const val NATIVE_INBOX_PAGE_SIZE = 20
    }
}

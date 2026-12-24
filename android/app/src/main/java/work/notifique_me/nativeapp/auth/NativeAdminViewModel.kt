package work.notifique_me.nativeapp.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.makeImageThumbnailBytes
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException
import java.util.ArrayDeque

internal data class NativeAdminUser(
    val id: Long,
    val name: String,
    val login: String,
    val email: String?,
    val lastSignedIn: String?,
    val groupNames: List<String>,
    val readRate: Int,
    val deliveredCount: Int,
    val readCount: Int,
    val failedCount: Int,
    val announcementEnabled: Boolean = false,
    val announcementBody: String? = null,
)

internal data class NativeAdminGroup(
    val id: Long,
    val name: String,
    val description: String?,
    val memberCount: Int,
    val readRate: Int,
)

internal data class NativeAdminTemplate(
    val id: Long,
    val title: String,
    val body: String,
    val segment: String,
    val category: String?,
    val scope: String,
)

internal data class NativeAdminAttachment(
    val fileId: Long,
    val fileKey: String,
    val filename: String,
    val mimeType: String,
    val fileSize: Long,
    val previewBytes: ByteArray? = null,
    val originalBytes: ByteArray? = null,
    val originalFilename: String? = null,
    val originalMimeType: String? = null,
    val originalFileId: Long? = null,
    val originalFileKey: String? = null,
    val originalFileSize: Long? = null,
    val isEdited: Boolean = false,
    val isSticker: Boolean = false,
    val durationMs: Long? = null,
    val localVideoUri: String? = null,
    val currentBytes: ByteArray? = null,
)

internal data class NativeAdminUiData(
    val users: List<NativeAdminUser> = emptyList(),
    val groups: List<NativeAdminGroup> = emptyList(),
    val totalGroups: Int = 0,
    val groupedUsers: Int = 0,
    val usersWithoutGroup: Int = 0,
    val usersNeverRead: Int = 0,
    val inactiveUsers7Days: Int = 0,
    val inactiveUsers30Days: Int = 0,
    val selectedGroupId: Long? = null,
    val selectedUserId: Long? = null,
    val selectedMemberIds: Set<Long> = emptySet(),
    val pendingAction: String? = null,
    val error: String? = null,
    val templates: List<NativeAdminTemplate> = emptyList(),
    val feedbackSegments: List<String> = listOf("generic"),
    val attachments: List<NativeAdminAttachment> = emptyList(),
    val uploadPending: Boolean = false,
    val uploadQueueCount: Int = 0,
    val successMessage: String? = null,
)

internal sealed interface NativeAdminUiState {
    data object Hidden : NativeAdminUiState
    data object Loading : NativeAdminUiState
    data class Loaded(val data: NativeAdminUiData) : NativeAdminUiState
    data class Failed(val message: String) : NativeAdminUiState
}

/**
 * Native admin-tenant management. Authorization, tenant isolation and creator ownership remain
 * server-side; this ViewModel only calls the active tRPC procedures and renders their DTOs.
 */
internal class NativeAdminViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val trpcClient: TrpcClient? = manager?.let { TrpcClient(apiOrigin, ManagedTrpcSessions(it)) }
    private val mutableState = MutableStateFlow<NativeAdminUiState>(NativeAdminUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0
    /** Set when the composer runs for the OWNER profile (target tenant selected in Conversas). */
    private var ownerTenantId: Long? = null
    var onNotificationSent: (() -> Unit)? = null
    private data class PendingUpload(
        val sequence: Long,
        val filename: String,
        val mimeType: String,
        val bytes: ByteArray? = null,
        val sourceUri: android.net.Uri? = null,
        val fileSize: Long = bytes?.size?.toLong() ?: 0L,
        val replaceFileId: Long? = null,
        val isSticker: Boolean = false,
        val isEdited: Boolean = false,
        val videoThumbnailBytes: ByteArray? = null,
        val durationMs: Long? = null,
        val localVideoUri: String? = null,
        val targetTenantId: Long? = null,
    ) {
        fun clearBytes() {
            bytes?.fill(0)
        }
    }
    private val pendingUploads = ArrayDeque<PendingUpload>()
    private var activeUploads = 0
    private var nextUploadSequence = 0L
    private val attachmentSequence = mutableMapOf<Long, Long>()

    fun clear() {
        generation++
        busy = false
        ownerTenantId = null
        activeUploads = 0
        attachmentSequence.clear()
        while (pendingUploads.isNotEmpty()) pendingUploads.removeFirst().clearBytes()
        mutableState.value = NativeAdminUiState.Hidden
    }

    fun refresh(tenantId: Long? = ownerTenantId) {
        val tenantChanged = tenantId != ownerTenantId
        ownerTenantId = tenantId
        val mgr = manager ?: run {
            mutableState.value = NativeAdminUiState.Failed("Servidor não configurado.")
            return
        }
        if (tenantChanged) {
            generation++
            busy = false
            activeUploads = 0
            attachmentSequence.clear()
            while (pendingUploads.isNotEmpty()) pendingUploads.removeFirst().clearBytes()
            mutableState.value = NativeAdminUiState.Loading
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = if (tenantChanged) null else (mutableState.value as? NativeAdminUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeAdminUiState.Loading
        else NativeAdminUiState.Loaded(previous.copy(error = null, successMessage = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    loadData(client, previous, tenantId)
                }
                if (request == generation) mutableState.value = NativeAdminUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.let { NativeAdminUiState.Loaded(it.copy(error = message)) }
                        ?: NativeAdminUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    fun createUser(name: String, login: String, password: String, email: String?, groupId: Long?) = mutate("create-user") { client ->
        val input = JSONObject().put("name", name).put("loginId", login).put("password", password)
            .putOptional("email", email).putOptionalLong("groupId", groupId)
        client.mutation("tenant.createUser", input)
    }

    fun sendNotification(
        title: String,
        content: String,
        targetType: String,
        targetIds: Set<Long>,
        feedbackSegment: String,
        attachments: List<NativeAdminAttachment>,
        priority: String = "normal",
    ) = mutate("send-notification") { client ->
        val ids = JSONArray().apply { if (targetType != "all") targetIds.forEach { put(it) } }
        val attachmentKeys = JSONArray().apply { attachments.forEach { put(it.fileKey) } }
        val tenantId = ownerTenantId
        val payload = buildSendNotificationPayload(
            tenantId = tenantId,
            title = title,
            content = content,
            priority = priority,
            targetType = targetType,
            targetIds = ids,
            feedbackSegment = feedbackSegment,
            attachmentKeys = attachmentKeys,
            firstAttachmentKey = attachments.firstOrNull()?.fileKey,
        )
        client.mutation("notifications.send", payload)
    }

    fun reportUploadError(message: String) {
        setError(message)
    }

    fun removeAttachment(fileId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        attachmentSequence.remove(fileId)
        mutableState.value = NativeAdminUiState.Loaded(current.copy(attachments = current.attachments.filterNot { it.fileId == fileId }))
    }

    fun attachPreparedSticker(attachment: NativeAdminAttachment) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        if (current.attachments.size >= 20) {
            setError("Limite máximo de 20 anexos por mensagem.")
            return
        }
        mutableState.value = NativeAdminUiState.Loaded(
            current.copy(attachments = current.attachments + attachment, error = null),
        )
    }

    fun restoreOriginalAttachment(fileId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        val restored = current.attachments.map { item ->
            if (item.fileId == fileId && item.originalFileId != null && item.originalFileKey != null) {
                val origBytes = item.originalBytes
                val thumb = origBytes?.let { makeImageThumbnailBytes(it, 360) } ?: origBytes
                item.copy(
                    fileId = item.originalFileId,
                    fileKey = item.originalFileKey,
                    filename = item.originalFilename ?: item.filename,
                    mimeType = item.originalMimeType ?: item.mimeType,
                    fileSize = item.originalFileSize ?: item.fileSize,
                    previewBytes = thumb,
                    currentBytes = origBytes,
                    isEdited = false,
                    originalFileId = null,
                    originalFileKey = null,
                    originalFileSize = null,
                )
            } else {
                item
            }
        }
        mutableState.value = NativeAdminUiState.Loaded(current.copy(attachments = restored))
    }

    fun uploadImageAttachment(
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        replaceFileId: Long? = null,
        isEdited: Boolean = false,
    ) {
        val mgr = manager ?: run { bytes.fill(0); setError("Servidor não configurado."); return }
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: run { bytes.fill(0); return }
        if (replaceFileId == null && current.attachments.size + activeUploads + pendingUploads.size >= 20) {
            bytes.fill(0)
            setError("Limite máximo de 20 anexos por mensagem.")
            return
        }
        val pending = PendingUpload(
            sequence = ++nextUploadSequence,
            filename = filename,
            mimeType = mimeType,
            bytes = bytes,
            fileSize = bytes.size.toLong(),
            replaceFileId = replaceFileId,
            isSticker = false,
            isEdited = isEdited,
            targetTenantId = ownerTenantId,
        )
        enqueueUpload(mgr, pending)
    }

    fun uploadAttachment(filename: String, mimeType: String, bytes: ByteArray) {
        uploadAttachmentWithMeta(filename, mimeType, bytes, null, null, null)
    }

    fun uploadUriAttachment(
        uri: android.net.Uri,
        filename: String,
        mimeType: String,
        fileSize: Long,
        videoThumbnailBytes: ByteArray? = null,
        durationMs: Long? = null,
    ) {
        val mgr = manager ?: run { setError("Servidor não configurado."); return }
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        if (current.attachments.size + activeUploads + pendingUploads.size >= 20) {
            setError("Limite máximo de 20 anexos por mensagem.")
            return
        }
        if (fileSize <= 0L) {
            setError("O arquivo \"$filename\" está vazio ou sem tamanho conhecido.")
            return
        }
        val pending = PendingUpload(
            sequence = ++nextUploadSequence,
            filename = filename,
            mimeType = mimeType,
            sourceUri = uri,
            fileSize = fileSize,
            videoThumbnailBytes = videoThumbnailBytes,
            durationMs = durationMs,
            localVideoUri = uri.toString(),
            targetTenantId = ownerTenantId,
        )
        enqueueUpload(mgr, pending)
    }

    fun uploadAttachmentWithMeta(
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        videoThumbnailBytes: ByteArray? = null,
        durationMs: Long? = null,
        localVideoUri: String? = null,
    ) {
        val mgr = manager ?: run { bytes.fill(0); setError("Servidor não configurado."); return }
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: run { bytes.fill(0); return }
        if (current.attachments.size + activeUploads + pendingUploads.size >= 20) {
            bytes.fill(0)
            setError("Limite máximo de 20 anexos por mensagem.")
            return
        }
        val pending = PendingUpload(
            sequence = ++nextUploadSequence,
            filename = filename,
            mimeType = mimeType,
            bytes = bytes,
            fileSize = bytes.size.toLong(),
            videoThumbnailBytes = videoThumbnailBytes,
            durationMs = durationMs,
            localVideoUri = localVideoUri,
            targetTenantId = ownerTenantId,
        )
        enqueueUpload(mgr, pending)
    }

    private fun enqueueUpload(mgr: NativeSessionManager, pending: PendingUpload) {
        pendingUploads.addLast(pending)
        pumpUploadQueue(mgr)
    }

    private fun pumpUploadQueue(mgr: NativeSessionManager) {
        while (activeUploads < MAX_CONCURRENT_UPLOADS && pendingUploads.isNotEmpty()) {
            val state = (mutableState.value as? NativeAdminUiState.Loaded)?.data
            if (state == null) {
                while (pendingUploads.isNotEmpty()) pendingUploads.removeFirst().clearBytes()
                return
            }
            val next = pendingUploads.peekFirst() ?: break
            if (next.replaceFileId == null && state.attachments.size + activeUploads >= 20) {
                while (pendingUploads.isNotEmpty()) pendingUploads.removeFirst().clearBytes()
                mutableState.value = NativeAdminUiState.Loaded(
                    state.copy(
                        uploadPending = activeUploads > 0,
                        uploadQueueCount = activeUploads,
                    ),
                )
                return
            }
            pendingUploads.removeFirst()
            beginUpload(mgr, next)
        }
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        val totalInFlight = activeUploads + pendingUploads.size
        if (current.uploadQueueCount != totalInFlight || current.uploadPending != (totalInFlight > 0)) {
            mutableState.value = NativeAdminUiState.Loaded(
                current.copy(
                    uploadPending = totalInFlight > 0,
                    uploadQueueCount = totalInFlight,
                ),
            )
        }
    }

    private fun beginUpload(mgr: NativeSessionManager, pending: PendingUpload) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: run { pending.clearBytes(); return }
        activeUploads++
        val inFlightCount = activeUploads + pendingUploads.size
        mutableState.value = NativeAdminUiState.Loaded(
            current.copy(
                uploadPending = true,
                uploadQueueCount = inFlightCount,
                error = null,
            ),
        )
        val requestGeneration = generation
        viewModelScope.launch {
            try {
                val uploaded = withContext(Dispatchers.IO) {
                    val isImg = pending.mimeType.startsWith("image/")
                    val isVid = pending.mimeType.startsWith("video/")
                    var videoDurationMs = pending.durationMs
                    val rawBytes = pending.bytes
                    val previewCopy = when {
                        isImg && rawBytes != null -> {
                            makeImageThumbnailBytes(rawBytes, 420)
                                ?: rawBytes.takeIf { it.size <= 2 * 1024 * 1024 }?.copyOf()
                        }
                        isVid -> {
                            pending.videoThumbnailBytes?.copyOf() ?: rawBytes?.let {
                                val extracted = work.notifique_me.nativeapp.NativeVideoThumbnails.extractFromBytes(
                                    getApplication(),
                                    it,
                                    pending.mimeType,
                                    512,
                                )
                                if (videoDurationMs == null) videoDurationMs = extracted?.durationMs
                                val jpeg = extracted?.jpegBytes
                                extracted?.bitmap?.recycle()
                                jpeg
                            }
                        }
                        else -> null
                    }
                    val retainedSource = if (isImg && rawBytes != null) {
                        if (rawBytes.size <= 6 * 1024 * 1024) rawBytes.copyOf() else previewCopy?.copyOf()
                    } else null
                    val client = trpcClient ?: TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val raw = uploadWithPutOrFallback(
                        client = client,
                        filename = pending.filename,
                        mimeType = pending.mimeType,
                        fileSize = pending.fileSize,
                        bytes = rawBytes,
                        sourceUri = pending.sourceUri,
                        tenantId = pending.targetTenantId,
                    )
                    raw.copy(
                        previewBytes = previewCopy,
                        originalBytes = retainedSource,
                        currentBytes = retainedSource,
                        originalFilename = pending.filename,
                        originalMimeType = pending.mimeType,
                        isEdited = pending.isEdited,
                        isSticker = pending.isSticker,
                        durationMs = videoDurationMs,
                        localVideoUri = pending.localVideoUri,
                    )
                }
                if (requestGeneration == generation) {
                    activeUploads = (activeUploads - 1).coerceAtLeast(0)
                    val state = mutableState.value as? NativeAdminUiState.Loaded
                    if (state != null) {
                        val nextAttachments = mergeOrderedAttachment(
                            existing = state.data.attachments,
                            uploaded = uploaded,
                            replaceFileId = pending.replaceFileId,
                            sequence = pending.sequence,
                            orderByFileId = attachmentSequence,
                        )
                        val remaining = activeUploads + pendingUploads.size
                        mutableState.value = NativeAdminUiState.Loaded(
                            state.data.copy(
                                attachments = nextAttachments,
                                uploadPending = remaining > 0,
                                uploadQueueCount = remaining,
                            ),
                        )
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                if (requestGeneration == generation) activeUploads = (activeUploads - 1).coerceAtLeast(0)
                throw cancel
            } catch (error: Exception) {
                if (requestGeneration == generation) {
                    activeUploads = (activeUploads - 1).coerceAtLeast(0)
                    val state = mutableState.value as? NativeAdminUiState.Loaded
                    val remaining = activeUploads + pendingUploads.size
                    if (state != null) mutableState.value = NativeAdminUiState.Loaded(
                        state.data.copy(
                            uploadPending = remaining > 0,
                            uploadQueueCount = remaining,
                            error = friendlyMessage(error),
                        ),
                    )
                }
            } finally {
                pending.clearBytes()
                if (requestGeneration == generation) {
                    pumpUploadQueue(mgr)
                }
            }
        }
    }

    private fun uploadWithPutOrFallback(
        client: TrpcClient,
        filename: String,
        mimeType: String,
        fileSize: Long,
        bytes: ByteArray?,
        sourceUri: android.net.Uri?,
        tenantId: Long?,
    ): NativeAdminAttachment {
        var directPutCompleted = false
        val app = getApplication<Application>()
        try {
            val created = client.mutation("upload.createPutUrl", JSONObject()
                .put("filename", filename).put("mimeType", mimeType).put("fileSize", fileSize)
                .putOptionalLong("tenantId", tenantId)) as JSONObject
            val headers = mutableMapOf<String, String>()
            created.optJSONObject("requiredHeaders")?.keys()?.forEach { key -> headers[key] = created.optJSONObject("requiredHeaders")!!.optString(key) }
            if (sourceUri != null) {
                client.putStream(created.getString("putUrl"), fileSize, headers) {
                    app.contentResolver.openInputStream(sourceUri)
                        ?: throw IOException("Não foi possível abrir o arquivo selecionado para envio.")
                }
            } else {
                val payload = bytes ?: throw IOException("Conteúdo de anexo indisponível.")
                client.putBytes(created.getString("putUrl"), payload, headers)
            }
            directPutCompleted = true
            val confirmationInput = JSONObject()
                .put("fileKey", created.getString("fileKey"))
                .put("filename", filename)
                .put("mimeType", mimeType)
                .put("fileSize", fileSize)
            val createdFileId = created.optLong("fileId", 0L)
            if (createdFileId > 0L) {
                confirmationInput.put("fileId", createdFileId)
            }
            val confirmed = client.mutation("upload.confirmPutUpload", confirmationInput) as JSONObject
            val confirmedFileId = confirmed.optLong("fileId", 0L)
            if (confirmedFileId <= 0L) throw IOException("O servidor não confirmou o identificador do arquivo")
            return NativeAdminAttachment(confirmedFileId, created.getString("fileKey"), filename, mimeType, fileSize)
        } catch (error: Exception) {
            val canFallback = !directPutCompleted &&
                !mimeType.startsWith("video/") &&
                fileSize <= 4L * 1024L * 1024L &&
                ((error is TrpcException && error.code == "PRECONDITION_FAILED") || error is IOException)
            if (!canFallback) throw error
            val fallbackBytes = bytes ?: sourceUri?.let { uri ->
                app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } ?: throw error
            if (fallbackBytes.size > 4 * 1024 * 1024) throw error
            val fallback = client.mutation("upload.upload", JSONObject()
                .put("filename", filename).put("mimeType", mimeType)
                .putOptionalLong("tenantId", tenantId)
                .put("fileData", Base64.encodeToString(fallbackBytes, Base64.NO_WRAP))) as JSONObject
            return NativeAdminAttachment(fallback.getLong("fileId"), fallback.getString("fileKey"), filename, mimeType, fallbackBytes.size.toLong())
        }
    }

    fun updateUser(
        id: Long,
        name: String,
        email: String?,
        announcementEnabled: Boolean? = null,
        announcementBody: String? = null,
    ) = mutate("update-user") { client ->
        val input = JSONObject().put("id", id).put("name", name).putOptional("email", email)
        if (announcementEnabled != null) input.put("announcementEnabled", announcementEnabled)
        if (announcementBody != null) {
            input.put("announcementBody", announcementBody.trim().ifBlank { JSONObject.NULL })
        }
        client.mutation("tenant.updateUser", input)
    }

    fun resetUserPassword(id: Long, password: String) = mutate(
        action = "reset-user-password",
        successMessage = "Senha redefinida com sucesso. As sessões anteriores do usuário foram revogadas.",
    ) { client ->
        client.mutation("tenant.resetUserPassword", JSONObject().put("id", id).put("password", password))
    }

    fun deleteUser(id: Long) = mutate("delete-user") { client ->
        client.mutation("tenant.deleteUser", JSONObject().put("id", id))
    }

    fun createGroup(name: String, description: String?) = mutate("create-group") { client ->
        val input = JSONObject().put("name", name).putOptional("description", description)
        client.mutation("groups.create", input)
    }

    fun updateGroup(id: Long, name: String, description: String?) = mutate("update-group") { client ->
        val input = JSONObject().put("id", id).put("name", name).putOptional("description", description)
        client.mutation("groups.update", input)
    }

    fun deleteGroup(id: Long) = mutate("delete-group") { client ->
        client.mutation("groups.delete", JSONObject().put("id", id))
    }

    fun loadMembers(groupId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedGroupId = groupId, selectedUserId = null, selectedMemberIds = emptySet(), error = null))
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val memberIds = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query("groups.getMembers", JSONObject().put("groupId", groupId)) as? JSONObject
                    result?.optJSONArray("userIds")?.toLongSet() ?: emptySet()
                }
                val state = mutableState.value as? NativeAdminUiState.Loaded
                if (request == generation && state != null && state.data.selectedGroupId == groupId) {
                    mutableState.value = NativeAdminUiState.Loaded(state.data.copy(selectedMemberIds = memberIds, error = null))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) setError(friendlyMessage(error))
            }
        }
    }

    fun saveMembers(groupId: Long, memberIds: Set<Long>) = mutate(
        action = "save-members",
        onSuccess = {
            val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
            if (current?.selectedGroupId == groupId) {
                mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedMemberIds = memberIds.toSet()))
            }
        },
    ) { client ->
        val ids = JSONArray().apply { memberIds.forEach { put(it) } }
        client.mutation("groups.setMembers", JSONObject().put("groupId", groupId).put("memberUserIds", ids))
    }

    fun loadUserGroups(userId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedUserId = userId, selectedGroupId = null, selectedMemberIds = emptySet(), error = null))
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val groupIds = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query("tenant.getUserGroups", JSONObject().put("id", userId)) as? JSONObject
                    result?.optJSONArray("groupIds")?.toLongSet() ?: emptySet()
                }
                val state = mutableState.value as? NativeAdminUiState.Loaded
                if (request == generation && state != null && state.data.selectedUserId == userId) {
                    mutableState.value = NativeAdminUiState.Loaded(state.data.copy(selectedMemberIds = groupIds, error = null))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) setError(friendlyMessage(error))
            }
        }
    }

    fun saveUserGroups(userId: Long, groupIds: Set<Long>) = mutate(
        action = "save-user-groups",
        onSuccess = {
            val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
            if (current?.selectedUserId == userId) {
                mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedMemberIds = groupIds.toSet()))
            }
        },
    ) { client ->
        val ids = JSONArray().apply { groupIds.forEach { put(it) } }
        client.mutation("tenant.setUserGroups", JSONObject().put("userId", userId).put("groupIds", ids))
    }

    fun clearSelection() {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedGroupId = null, selectedUserId = null, selectedMemberIds = emptySet()))
    }

    private fun mutate(action: String, successMessage: String? = null, onSuccess: (() -> Unit)? = null, request: suspend (TrpcClient) -> Any?) {
        val mgr = manager ?: run {
            setError("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val requestGeneration = generation
        val previous = (mutableState.value as? NativeAdminUiState.Loaded)?.data
        if (previous != null) mutableState.value = NativeAdminUiState.Loaded(previous.copy(pendingAction = action, error = null, successMessage = null))
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { request(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }
                if (requestGeneration == generation) {
                    busy = false
                    if (action == "send-notification") {
                        val queued = (result as? JSONObject)?.optInt("queued", 0) ?: 0
                        val sentSummary = if (queued > 0) {
                            "Mensagem enviada para $queued destinatário(s) e encaminhada para a fila."
                        } else {
                            "Mensagem enviada e encaminhada para a fila."
                        }
                        val current = mutableState.value as? NativeAdminUiState.Loaded
                        attachmentSequence.clear()
                        if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.data.copy(
                            pendingAction = null,
                            error = null,
                            successMessage = sentSummary,
                            attachments = emptyList(),
                            uploadPending = false,
                            uploadQueueCount = 0,
                        ))
                        onNotificationSent?.invoke()
                    } else {
                        onSuccess?.invoke()
                        if (successMessage != null) {
                            val current = mutableState.value as? NativeAdminUiState.Loaded
                            if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.data.copy(pendingAction = null, successMessage = successMessage))
                        }
                        refresh(ownerTenantId)
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                busy = false
                if (requestGeneration == generation) {
                    val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
                    if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.copy(pendingAction = null, error = friendlyMessage(error)))
                    else mutableState.value = NativeAdminUiState.Failed(friendlyMessage(error))
                }
            }
        }
    }

    private fun loadData(client: TrpcClient, previous: NativeAdminUiData?, tenantId: Long?): NativeAdminUiData {
        // OWNER sends to the client admins (PWA: audience "admins" + superadmin.listAdmins), so the
        // destination list must come from the owner procedures scoped to the selected tenant.
        val users = if (tenantId != null) {
            (client.query("superadmin.listAdmins") as? JSONArray)?.objects().orEmpty()
                .filter { it.optLong("tenantId") == tenantId }
                .map(::parseOwnerAdmin)
        } else {
            (client.query("tenant.listMyUsers") as? JSONArray)?.objects().orEmpty().map(::parseUser)
        }
        val groups = if (tenantId != null) {
            val ownerGroups = client.query("superadmin.listGroupsByTenant", JSONObject().put("tenantId", tenantId)) as? JSONObject
            ownerGroups?.optJSONArray("data")?.objects().orEmpty().map(::parseGroup)
        } else {
            val groupsResult = client.query("groups.list", JSONObject().put("limit", 200)) as? JSONObject
            groupsResult?.optJSONArray("data")?.objects().orEmpty().map(::parseGroup)
        }
        val overview = if (tenantId == null) client.query("groups.overview") as? JSONObject else null
        val adminOverview = if (tenantId == null) runCatching { client.query("tenant.adminOverview") as? JSONObject }.getOrNull() else null
        val templates = (client.query("marketing.list") as? JSONArray)?.objects().orEmpty().map(::parseTemplate)
        val feedbackSegments = (client.query("marketing.segmentsCatalog") as? JSONArray)?.toStringList().orEmpty().ifEmpty { listOf("generic") }
        return NativeAdminUiData(
            users = users,
            groups = groups,
            templates = templates,
            feedbackSegments = feedbackSegments,
            totalGroups = overview?.optInt("totalGroups", groups.size) ?: groups.size,
            groupedUsers = overview?.optInt("groupedUsers", 0) ?: 0,
            usersWithoutGroup = adminOverview?.optInt("usersWithoutGroup", 0) ?: 0,
            usersNeverRead = adminOverview?.optInt("usersNeverRead", 0) ?: 0,
            inactiveUsers7Days = adminOverview?.optInt("inactiveUsers7Days", 0) ?: 0,
            inactiveUsers30Days = adminOverview?.optInt("inactiveUsers30Days", 0) ?: 0,
            selectedGroupId = previous?.selectedGroupId,
            selectedUserId = previous?.selectedUserId,
            selectedMemberIds = previous?.selectedMemberIds.orEmpty(),
            attachments = previous?.attachments.orEmpty(),
            uploadPending = previous?.uploadPending == true,
            uploadQueueCount = previous?.uploadQueueCount ?: 0,
            successMessage = previous?.successMessage,
        )
    }

    private fun parseUser(json: JSONObject): NativeAdminUser = NativeAdminUser(
        id = json.optLong("id"),
        name = json.stringOrNull("name") ?: json.stringOrNull("openId") ?: "Sem nome",
        login = json.stringOrNull("openId").orEmpty(),
        email = json.stringOrNull("email"),
        lastSignedIn = json.stringOrNull("lastSignedIn"),
        groupNames = json.optJSONArray("groupNames")?.toStringList().orEmpty(),
        readRate = json.optInt("readRate"),
        deliveredCount = json.optInt("deliveredCount"),
        readCount = json.optInt("readCount"),
        failedCount = json.optInt("failedCount"),
        announcementEnabled = json.optBoolean("announcementEnabled", false),
        announcementBody = json.stringOrNull("announcementBody"),
    )

    private fun parseOwnerAdmin(json: JSONObject): NativeAdminUser = NativeAdminUser(
        id = json.optLong("id"),
        name = json.stringOrNull("name") ?: json.stringOrNull("openId") ?: "Sem nome",
        login = json.stringOrNull("openId").orEmpty(),
        email = json.stringOrNull("email"),
        lastSignedIn = json.stringOrNull("lastSignedIn"),
        groupNames = emptyList(),
        readRate = 0,
        deliveredCount = 0,
        readCount = 0,
        failedCount = 0,
    )

    private fun parseGroup(json: JSONObject): NativeAdminGroup = NativeAdminGroup(
        id = json.optLong("id"),
        name = json.stringOrNull("name") ?: "Grupo sem nome",
        description = json.stringOrNull("description"),
        memberCount = json.optInt("memberCount"),
        readRate = json.optInt("readRate"),
    )

    private fun parseTemplate(json: JSONObject): NativeAdminTemplate = NativeAdminTemplate(
        id = json.optLong("id"),
        title = json.stringOrNull("title") ?: "Modelo sem título",
        body = json.stringOrNull("body").orEmpty(),
        segment = json.stringOrNull("segment") ?: "generic",
        category = json.stringOrNull("category"),
        scope = json.stringOrNull("scope") ?: "personal",
    )

    private fun setError(message: String) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
        if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.copy(error = message, pendingAction = null))
        else mutableState.value = NativeAdminUiState.Failed(message)
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso a esta área."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível concluir a operação."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão expirou. Entre novamente."
            403 -> "Seu perfil não tem acesso a esta área."
            429 -> "Muitas consultas. Aguarde e tente novamente."
            else -> "Não foi possível consultar a gestão."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível concluir a operação com segurança."
    }

    private fun JSONArray.toStringList(): List<String> = (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() && s != "null" } }
    private fun JSONArray.toLongSet(): Set<Long> = (0 until length()).map { optLong(it) }.filter { it > 0 }.toSet()
    /** Omit absent/blank optional strings so Zod `.optional()` never receives `null` (mirrors PWA `undefined`). */
    private fun JSONObject.putOptional(key: String, value: String?): JSONObject = apply { if (!value.isNullOrBlank()) put(key, value) }
    private fun JSONObject.putOptionalLong(key: String, value: Long?): JSONObject = apply { if (value != null && value > 0) put(key, value) }

    internal companion object {
        const val MAX_CONCURRENT_UPLOADS = 3

        /**
         * Merges a completed upload into [existing] while preserving original selection order
         * when up to [MAX_CONCURRENT_UPLOADS] files upload in parallel and finish out of order.
         */
        fun mergeOrderedAttachment(
            existing: List<NativeAdminAttachment>,
            uploaded: NativeAdminAttachment,
            replaceFileId: Long?,
            sequence: Long,
            orderByFileId: MutableMap<Long, Long>,
        ): List<NativeAdminAttachment> {
            if (replaceFileId != null && existing.any { it.fileId == replaceFileId }) {
                val inheritedOrder = orderByFileId.remove(replaceFileId) ?: sequence
                orderByFileId[uploaded.fileId] = inheritedOrder
                return existing.map { item ->
                    if (item.fileId == replaceFileId) {
                        uploaded.copy(
                            originalBytes = item.originalBytes ?: item.previewBytes ?: uploaded.originalBytes,
                            currentBytes = uploaded.currentBytes ?: uploaded.previewBytes,
                            originalFilename = item.originalFilename ?: item.filename,
                            originalMimeType = item.originalMimeType ?: item.mimeType,
                            originalFileId = item.originalFileId ?: item.fileId,
                            originalFileKey = item.originalFileKey ?: item.fileKey,
                            originalFileSize = item.originalFileSize ?: item.fileSize,
                            isEdited = true,
                        )
                    } else item
                }
            }
            orderByFileId[uploaded.fileId] = sequence
            val insertAt = existing.indexOfFirst { item ->
                val itemSeq = orderByFileId[item.fileId]
                itemSeq != null && itemSeq > sequence
            }
            return if (insertAt < 0) {
                existing + uploaded
            } else {
                existing.toMutableList().apply { add(insertAt, uploaded) }
            }
        }

        fun buildSendNotificationPayload(
            tenantId: Long?,
            title: String,
            content: String,
            priority: String = "normal",
            targetType: String,
            targetIds: JSONArray,
            feedbackSegment: String,
            attachmentKeys: JSONArray,
            firstAttachmentKey: String?,
        ): JSONObject = JSONObject().apply {
            if (tenantId != null && tenantId > 0) put("tenantId", tenantId)
            put("title", title)
            put("content", content)
            put("priority", if (priority in setOf("normal", "important", "urgent")) priority else "normal")
            put("targetType", targetType)
            put("targetIds", targetIds)
            put("feedbackSegment", feedbackSegment)
            put("attachmentFileKeys", attachmentKeys)
            // Crucial: omit imageUrl when absent instead of serializing JSONObject.NULL.
            if (!firstAttachmentKey.isNullOrBlank()) put("imageUrl", firstAttachmentKey)
            put("audience", if (tenantId != null && tenantId > 0) "admins" else "users")
        }
    }
}

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.auth.NativeAdminGroup
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminTemplate
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState
import work.notifique_me.nativeapp.studio.CheckerboardBox
import work.notifique_me.nativeapp.studio.NativeImageStudioDialog
import work.notifique_me.nativeapp.studio.NativeStudioInitialInput
import work.notifique_me.nativeapp.studio.StudioMode
import java.io.ByteArrayOutputStream

private const val MAX_ATTACHMENT_READ_BYTES = 64 * 1024 * 1024

private val nativeAllowedUploadTypes = setOf(
    "image/jpeg", "image/png", "image/gif", "image/webp",
    "video/mp4", "video/webm", "video/quicktime",
    "audio/mpeg", "audio/wav", "audio/ogg",
)

internal fun normalizeUploadMime(rawMime: String?): String? {
    val clean = rawMime?.substringBefore(';')?.trim()?.lowercase() ?: return null
    val mapped = when (clean) {
        "image/jpg", "image/pjpeg" -> "image/jpeg"
        "video/mpeg4", "video/x-m4v", "video/m4v" -> "video/mp4"
        "audio/mp3", "audio/x-mpeg" -> "audio/mpeg"
        "audio/x-wav", "audio/wave" -> "audio/wav"
        else -> clean
    }
    return mapped.takeIf { it in nativeAllowedUploadTypes }
}

internal fun resolveUploadMimeFromInputs(providerMime: String?, displayName: String?, uriSegment: String?): String? {
    normalizeUploadMime(providerMime)?.let { return it }
    val candidates = listOfNotNull(displayName, uriSegment)
    for (candidate in candidates) {
        val ext = candidate.substringAfterLast('.', "").lowercase()
        if (ext.isBlank() || ext == candidate.lowercase()) continue
        val byExt = when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.lowercase()
        }
        normalizeUploadMime(byExt)?.let { return it }
    }
    return null
}

private fun resolveUploadMime(context: android.content.Context, uri: android.net.Uri, displayName: String? = null): String? =
    resolveUploadMimeFromInputs(
        providerMime = context.contentResolver.getType(uri),
        displayName = displayName,
        uriSegment = uri.lastPathSegment,
    )

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale("pt", "BR"), "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes bytes"
}

private data class PickedAttachmentData(
    val name: String,
    val mime: String,
    val bytes: ByteArray,
    val videoThumbBytes: ByteArray?,
    val videoDurationMs: Long?,
    val localVideoUri: String?,
)

private fun readUriBounded(context: android.content.Context, uri: android.net.Uri, maxBytes: Int): ByteArray {
    val stream = context.contentResolver.openInputStream(uri) ?: error("Não foi possível abrir o arquivo selecionado.")
    stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (out.size() + read > maxBytes) {
                error("Arquivo excede o limite permitido de ${maxBytes / (1024 * 1024)} MB.")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}

@Composable
internal fun NativeAdminContent(
    state: NativeAdminUiState,
    onRefresh: () -> Unit,
    onCreateUser: (String, String, String, String?, Long?) -> Unit,
    onUpdateUser: (Long, String, String?, Boolean?, String?) -> Unit,
    onDeleteUser: (Long) -> Unit,
    onCreateGroup: (String, String?) -> Unit,
    onUpdateGroup: (Long, String, String?) -> Unit,
    onDeleteGroup: (Long) -> Unit,
    onLoadMembers: (Long) -> Unit,
    onSaveMembers: (Long, Set<Long>) -> Unit,
    onLoadUserGroups: (Long) -> Unit,
    onSaveUserGroups: (Long, Set<Long>) -> Unit,
    onClearMembers: () -> Unit,
    onSendNotification: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>, String) -> Unit,
    onUploadAttachment: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    initialTab: String = "users",
    showTabs: Boolean = true,
    onResetUserPassword: (Long, String) -> Unit = { _, _ -> },
    onUploadError: (String) -> Unit = {},
) {
    var tab by remember(initialTab) { mutableStateOf(initialTab) }
    var search by remember { mutableStateOf("") }
    var createUserOpen by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<NativeAdminUser?>(null) }
    var resetPasswordUser by remember { mutableStateOf<NativeAdminUser?>(null) }
    var shareCreds by remember { mutableStateOf<Pair<String, String>?>(null) }
    var createGroupOpen by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<NativeAdminGroup?>(null) }
    var deleteUser by remember { mutableStateOf<NativeAdminUser?>(null) }
    var deleteGroup by remember { mutableStateOf<NativeAdminGroup?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showTabs) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (tab == "users") Button(onClick = { tab = "users" }) { Text("Usuários") }
            else OutlinedButton(onClick = { tab = "users" }) { Text("Usuários") }
            if (tab == "groups") Button(onClick = { tab = "groups" }) { Text("Grupos") }
            else OutlinedButton(onClick = { tab = "groups" }) { Text("Grupos") }
            if (tab == "send") Button(onClick = { tab = "send" }) { Text("Enviar") }
            else OutlinedButton(onClick = { tab = "send" }) { Text("Enviar") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onRefresh) { Text("Atualizar") }
        }
        when (state) {
            NativeAdminUiState.Hidden -> Unit
            NativeAdminUiState.Loading -> {
                CircularProgressIndicator(modifier = Modifier.padding(12.dp))
                Text("Carregando usuários e grupos…")
            }
            is NativeAdminUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeAdminUiState.Loaded -> {
                state.data.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.data.successMessage?.let { Text(it, color = Pwa.Green) }
                state.data.pendingAction?.let { Text("Salvando…", style = MaterialTheme.typography.bodySmall) }
                if (tab == "users") {
                    UsersPanel(
                        data = state.data,
                        search = search,
                        onSearch = { search = it },
                        onCreate = { createUserOpen = true },
                        onEdit = { editingUser = it },
                        onResetPassword = { resetPasswordUser = it },
                        onDelete = { deleteUser = it },
                        onGroups = onLoadUserGroups,
                        onRefresh = onRefresh,
                    )
                } else if (tab == "groups") {
                    GroupsPanel(state.data, search, { search = it }, { createGroupOpen = true }, { editingGroup = it }, { deleteGroup = it }, onLoadMembers, onRefresh)
                } else {
                    SendPanel(state.data, onSendNotification, onUploadAttachment, onRemoveAttachment, onUploadError, isOwner = false)
                }
            }
        }
    }

    if (createUserOpen || editingUser != null) {
        UserDialog(
            user = editingUser,
            groups = (state as? NativeAdminUiState.Loaded)?.data?.groups.orEmpty(),
            onDismiss = { createUserOpen = false; editingUser = null },
            onCreate = { name, login, password, email, groupId ->
                onCreateUser(name, login, password, email, groupId)
                shareCreds = login to password
            },
            onUpdate = onUpdateUser,
        )
    }
    resetPasswordUser?.let { target ->
        ResetUserPasswordDialog(
            user = target,
            onDismiss = { resetPasswordUser = null },
            onConfirm = { newPass ->
                onResetUserPassword(target.id, newPass)
                shareCreds = target.login to newPass
                resetPasswordUser = null
            },
        )
    }
    shareCreds?.let { (login, password) ->
        ShareCredentialsDialog(
            login = login,
            password = password,
            onDismiss = { shareCreds = null },
        )
    }
    if (createGroupOpen || editingGroup != null) {
        GroupDialog(
            group = editingGroup,
            onDismiss = { createGroupOpen = false; editingGroup = null },
            onCreate = onCreateGroup,
            onUpdate = onUpdateGroup,
        )
    }
    deleteUser?.let { user ->
        AlertDialog(
            onDismissRequest = { deleteUser = null },
            title = { Text("Remover usuário") },
            text = { Text("Remover ${user.name}? As entregas e sessões ativas dele também serão removidas.") },
            confirmButton = { TextButton(onClick = { onDeleteUser(user.id); deleteUser = null }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { deleteUser = null }) { Text("Cancelar") } },
        )
    }
    deleteGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { deleteGroup = null },
            title = { Text("Remover grupo") },
            text = { Text("Remover ${group.name}? Os vínculos dos membros serão removidos.") },
            confirmButton = { TextButton(onClick = { onDeleteGroup(group.id); deleteGroup = null }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { deleteGroup = null }) { Text("Cancelar") } },
        )
    }

    val loaded = state as? NativeAdminUiState.Loaded
    val selectedGroup = loaded?.data?.selectedGroupId
    val selectedUser = loaded?.data?.selectedUserId
    if (selectedGroup != null) {
        val group = loaded.data.groups.firstOrNull { it.id == selectedGroup }
        MembersDialog(
            group = group,
            users = loaded.data.users,
            selectedIds = loaded.data.selectedMemberIds,
            onToggle = { id ->
                val next = loaded.data.selectedMemberIds.toMutableSet()
                if (!next.add(id)) next.remove(id)
                onSaveMembers(selectedGroup, next)
            },
            onDismiss = onClearMembers,
        )
    }
    if (selectedUser != null && loaded != null) {
        val user = loaded.data.users.firstOrNull { it.id == selectedUser }
        UserGroupsDialog(
            user = user,
            groups = loaded.data.groups,
            selectedIds = loaded.data.selectedMemberIds,
            onToggle = { id ->
                val next = loaded.data.selectedMemberIds.toMutableSet()
                if (!next.add(id)) next.remove(id)
                onSaveUserGroups(selectedUser, next)
            },
            onDismiss = onClearMembers,
        )
    }
}

/** Standalone composer page (PWA /messages and /conversations "Enviar mensagem"). */
@Composable
internal fun NativeComposerPage(
    state: NativeAdminUiState,
    onRefresh: () -> Unit,
    onSend: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>, String) -> Unit,
    onUpload: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    onUploadError: (String) -> Unit = {},
    isOwner: Boolean = false,
    prefillUserId: Long? = null,
    onPrefillConsumed: () -> Unit = {},
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    onRefreshStickers: () -> Unit = {},
    onLoadStickerBytes: (String) -> Unit = {},
    onCreateSticker: (String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    onRenameSticker: (Long, String) -> Unit = { _, _ -> },
    onDeleteSticker: (Long) -> Unit = {},
    onPrepareStickerAttachment: (NativePersonalSticker, (Result<NativeAdminAttachment>) -> Unit) -> Unit = { _, _ -> },
    onAttachStudioExport: (String, String, ByteArray, Long?, Boolean) -> Unit = { name, mime, bytes, _, _ -> onUpload(name, mime, bytes) },
    onRestoreOriginalAttachment: (Long) -> Unit = {},
    onUploadWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onUpload(name, mime, bytes) },
    initialComposerImage: NativeStudioInitialInput? = null,
) {
    when (state) {
        NativeAdminUiState.Hidden -> PwaEmptyState("Carregando destinatários…")
        NativeAdminUiState.Loading -> PwaLoadingRow("Carregando destinatários…")
        is NativeAdminUiState.Failed -> PwaErrorPanel(state.message, onRefresh)
        is NativeAdminUiState.Loaded -> {
            state.data.error?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Primary) }
            state.data.successMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Green) }
            PwaSurface {
                SendPanel(
                    data = state.data,
                    onSend = onSend,
                    onUpload = onUpload,
                    onRemoveAttachment = onRemoveAttachment,
                    onUploadError = onUploadError,
                    isOwner = isOwner,
                    prefillUserId = prefillUserId,
                    onPrefillConsumed = onPrefillConsumed,
                    stickersState = stickersState,
                    onRefreshStickers = onRefreshStickers,
                    onLoadStickerBytes = onLoadStickerBytes,
                    onCreateSticker = onCreateSticker,
                    onRenameSticker = onRenameSticker,
                    onDeleteSticker = onDeleteSticker,
                    onPrepareStickerAttachment = onPrepareStickerAttachment,
                    onAttachStudioExport = onAttachStudioExport,
                    onRestoreOriginalAttachment = onRestoreOriginalAttachment,
                    onUploadWithMeta = onUploadWithMeta,
                    initialComposerImage = initialComposerImage,
                )
            }
        }
    }
}

@Composable
private fun UsersPanel(
    data: NativeAdminUiData,
    search: String,
    onSearch: (String) -> Unit,
    onCreate: () -> Unit,
    onEdit: (NativeAdminUser) -> Unit,
    onResetPassword: (NativeAdminUser) -> Unit,
    onDelete: (NativeAdminUser) -> Unit,
    onGroups: (Long) -> Unit,
    onRefresh: () -> Unit,
) {
    val query = search.trim().lowercase()
    val users = data.users.filter { query.isBlank() || listOf(it.name, it.login, it.email.orEmpty(), it.groupNames.joinToString()).joinToString(" ").lowercase().contains(query) }
    PwaSurface(padding = 12.dp) {
        PwaFlowRow(horizontalGap = 16.dp, verticalGap = 8.dp) {
            PwaField("Total", data.users.size.toString())
            PwaField("Em grupos", data.groupedUsers.toString())
            PwaField("Sem grupo", data.usersWithoutGroup.toString())
            PwaField("Sem leitura", data.usersNeverRead.toString())
            PwaField("Inativos 7d", data.inactiveUsers7Days.toString())
        }
    }
    PwaFlowRow {
        PwaPrimaryButton("Novo usuário", onCreate)
        PwaOutlineButton("Atualizar", onRefresh)
    }
    OutlinedTextField(value = search, onValueChange = onSearch, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar usuário por nome, login, e-mail ou grupo") }, singleLine = true)
    users.forEach { user ->
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(user.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (user.announcementEnabled && !user.announcementBody.isNullOrBlank()) {
                        PwaBadge("AVISO ATIVO", background = Pwa.Primary, foreground = androidx.compose.ui.graphics.Color.White)
                    }
                }
                Text("Login: ${user.login}" + (user.email?.let { " • $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                Text("Grupos: ${user.groupNames.joinToString().ifBlank { "Nenhum" }}", style = MaterialTheme.typography.bodySmall)
                Text("Leitura: ${user.readRate}% • ${user.readCount}/${user.deliveredCount} lidas", style = MaterialTheme.typography.bodySmall)
                PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                    PwaOutlineButton("Grupos", onClick = { onGroups(user.id) })
                    PwaOutlineButton("Editar", onClick = { onEdit(user) })
                    PwaOutlineButton("Resetar senha", onClick = { onResetPassword(user) })
                    PwaTextButton("Remover", onClick = { onDelete(user) })
                }
            }
        }
    }
    if (users.isEmpty()) Text("Nenhum usuário encontrado.")
}

@Composable
private fun GroupsPanel(
    data: NativeAdminUiData,
    search: String,
    onSearch: (String) -> Unit,
    onCreate: () -> Unit,
    onEdit: (NativeAdminGroup) -> Unit,
    onDelete: (NativeAdminGroup) -> Unit,
    onMembers: (Long) -> Unit,
    onRefresh: () -> Unit,
) {
    val query = search.trim().lowercase()
    val groups = data.groups.filter { query.isBlank() || listOf(it.name, it.description.orEmpty(), it.id.toString()).joinToString(" ").lowercase().contains(query) }
    PwaFlowRow {
        PwaPrimaryButton("Novo grupo", onCreate)
        PwaOutlineButton("Atualizar", onRefresh)
    }
    Text("${groups.size} grupo(s) • ${data.groupedUsers} usuário(s) vinculados", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(value = search, onValueChange = onSearch, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar grupo") }, singleLine = true)
    groups.forEach { group ->
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(group.name, style = MaterialTheme.typography.titleMedium)
                group.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("${group.memberCount} membro(s) • leitura ${group.readRate}%", style = MaterialTheme.typography.bodySmall)
                PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                    PwaOutlineButton("Membros", onClick = { onMembers(group.id) })
                    PwaOutlineButton("Editar", onClick = { onEdit(group) })
                    PwaTextButton("Remover", onClick = { onDelete(group) })
                }
            }
        }
    }
    if (groups.isEmpty()) Text("Nenhum grupo encontrado.")
}

@Composable
private fun SendPanel(
    data: NativeAdminUiData,
    onSend: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>, String) -> Unit,
    onUpload: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    onUploadError: (String) -> Unit,
    isOwner: Boolean,
    prefillUserId: Long? = null,
    onPrefillConsumed: () -> Unit = {},
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    onRefreshStickers: () -> Unit = {},
    onLoadStickerBytes: (String) -> Unit = {},
    onCreateSticker: (String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    onRenameSticker: (Long, String) -> Unit = { _, _ -> },
    onDeleteSticker: (Long) -> Unit = {},
    onPrepareStickerAttachment: (NativePersonalSticker, (Result<NativeAdminAttachment>) -> Unit) -> Unit = { _, _ -> },
    onAttachStudioExport: (String, String, ByteArray, Long?, Boolean) -> Unit = { name, mime, bytes, _, _ -> onUpload(name, mime, bytes) },
    onRestoreOriginalAttachment: (Long) -> Unit = {},
    onUploadWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onUpload(name, mime, bytes) },
    initialComposerImage: NativeStudioInitialInput? = null,
) {
    var content by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("normal") }
    var targetType by remember { mutableStateOf("all") }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var targetSearch by remember { mutableStateOf("") }
    var targetPickerOpen by remember { mutableStateOf(false) }
    var targetMultiSelect by remember { mutableStateOf(false) }
    var feedbackSegment by remember { mutableStateOf("generic") }
    var templateSearch by remember { mutableStateOf("") }
    var templateOpen by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var studioInput by remember { mutableStateOf<NativeStudioInitialInput?>(null) }
    var pendingComposerImage by remember(initialComposerImage) { mutableStateOf(initialComposerImage) }
    var mediaPickerOpen by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<NativeAdminAttachment?>(null) }
    var previewVideoAttachment by remember { mutableStateOf<NativeAdminAttachment?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(prefillUserId, data.users) {
        if (prefillUserId != null && prefillUserId > 0 && !isOwner) {
            if (data.users.any { it.id == prefillUserId }) {
                targetType = "users"
                selectedIds = setOf(prefillUserId)
                targetSearch = ""
                targetPickerOpen = false
                targetMultiSelect = false
                onPrefillConsumed()
            } else if (data.users.isNotEmpty()) {
                onUploadError("Este usuário não está disponível no seu escopo.")
                onPrefillConsumed()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val remainingSlots = (20 - data.attachments.size).coerceAtLeast(0)
        if (remainingSlots <= 0) {
            onUploadError("Limite máximo de 20 anexos atingido.")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            uris.take(remainingSlots).forEach { uri ->
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }?.takeIf { it.isNotBlank() } ?: "anexo"
                        val mime = resolveUploadMime(context, uri, name)
                            ?: error("Formato não suportado. Envie imagem (JPG/PNG/GIF/WebP), vídeo (MP4/WebM/MOV) ou áudio (MP3/WAV/OGG).")
                        val bytes = readUriBounded(context, uri, MAX_ATTACHMENT_READ_BYTES)
                        if (bytes.isEmpty()) error("O arquivo \"$name\" está vazio.")
                        var videoThumbBytes: ByteArray? = null
                        var videoDurationMs: Long? = null
                        var localVideoUri: String? = null
                        if (mime.startsWith("video/")) {
                            localVideoUri = uri.toString()
                            val extracted = NativeVideoThumbnails.extractFromLocalUri(context, uri, 512)
                                ?: NativeVideoThumbnails.extractFromBytes(context, bytes, mime, 512)
                            videoThumbBytes = extracted?.jpegBytes
                            videoDurationMs = extracted?.durationMs
                            extracted?.bitmap?.recycle()
                        }
                        PickedAttachmentData(name, mime, bytes, videoThumbBytes, videoDurationMs, localVideoUri)
                    }
                }
                result.onSuccess { picked ->
                    onUploadWithMeta(
                        picked.name,
                        picked.mime,
                        picked.bytes,
                        picked.videoThumbBytes,
                        picked.videoDurationMs,
                        picked.localVideoUri,
                    )
                }
                    .onFailure { err -> onUploadError(err.message ?: "Falha ao ler anexo selecionado.") }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val selected = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }?.takeIf { it.isNotBlank() } ?: "imagem"
                    val mime = resolveUploadMime(context, uri, name)
                        ?.takeIf { it.startsWith("image/") }
                        ?: error("O arquivo selecionado não é uma imagem compatível.")
                    val bytes = readUriBounded(context, uri, 20 * 1024 * 1024)
                    if (bytes.isEmpty()) error("A imagem selecionada está vazia.")
                    NativeStudioInitialInput(
                        initialBytes = bytes,
                        originalBytes = bytes,
                        filename = name,
                        mimeType = mime,
                        initialMode = StudioMode.Photo,
                    )
                }
            }
            selected.onSuccess { input ->
                mediaPickerOpen = false
                // WhatsApp-style flow: show the selected image first; editing is optional.
                pendingComposerImage = input
            }.onFailure { error ->
                onUploadError(error.message ?: "Não foi possível abrir a imagem selecionada.")
            }
        }
    }

    val filteredTemplates = data.templates.filter { template ->
        val query = templateSearch.trim().lowercase()
        query.isBlank() || listOf(template.title, template.body, template.segment, template.category.orEmpty(), template.scope)
            .joinToString(" ").lowercase().contains(query)
    }

    LaunchedEffect(data.successMessage) {
        if (data.successMessage != null) {
            content = ""
            priority = "normal"
            targetType = "all"
            selectedIds = emptySet()
            targetSearch = ""
            targetPickerOpen = false
            targetMultiSelect = false
            feedbackSegment = "generic"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("MENSAGENS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "Envie notificações para usuários, grupos ou todos.",
            style = MaterialTheme.typography.bodySmall,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nova mensagem", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "O servidor valida escopo, créditos, entregas e fila antes de aceitar o envio.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { templateOpen = !templateOpen }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (templateOpen) "Ocultar modelos" else "Usar modelo")
                }
            }
        }
        if (templateOpen) {
            OutlinedTextField(
                value = templateSearch,
                onValueChange = { templateSearch = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Buscar modelo") },
                singleLine = true,
            )
            if (filteredTemplates.isEmpty()) {
                Text("Nenhum modelo disponível no seu escopo.", style = MaterialTheme.typography.bodySmall)
            } else {
                filteredTemplates.forEach { template ->
                    TemplateCard(template) {
                        content = template.body
                        feedbackSegment = template.segment
                        templateOpen = false
                        templateSearch = ""
                    }
                }
            }
        }
        Text("Destinatários", style = MaterialTheme.typography.titleMedium)
        val allCountLabel = if (data.users.isNotEmpty()) "Todos (${data.users.size})" else "Todos"
        PwaFlowRow {
            if (targetType == "all") PwaPrimaryButton(allCountLabel, onClick = {
                targetType = "all"
                selectedIds = emptySet()
                targetSearch = ""
                targetPickerOpen = false
                targetMultiSelect = false
            })
            else PwaOutlineButton(allCountLabel, onClick = {
                targetType = "all"
                selectedIds = emptySet()
                targetSearch = ""
                targetPickerOpen = false
                targetMultiSelect = false
            })
            val usersLabel = if (isOwner) "Admins" else "Usuários"
            if (targetType == "users") PwaPrimaryButton(usersLabel, onClick = {
                targetPickerOpen = !targetPickerOpen
            })
            else PwaOutlineButton(usersLabel, onClick = {
                targetType = "users"
                selectedIds = emptySet()
                targetSearch = ""
                targetPickerOpen = true
                targetMultiSelect = false
            })
            // PWA hides the group destination for the owner: groups belong to the tenant admin.
            if (!isOwner) {
                if (targetType == "groups") PwaPrimaryButton("Grupos", onClick = {
                    targetPickerOpen = !targetPickerOpen
                })
                else PwaOutlineButton("Grupos", onClick = {
                    targetType = "groups"
                    selectedIds = emptySet()
                    targetSearch = ""
                    targetPickerOpen = true
                    targetMultiSelect = false
                })
            }
        }
        Text("Segmento de reações", style = MaterialTheme.typography.titleMedium)
        PwaFlowRow {
            data.feedbackSegments.forEach { segment ->
                if (feedbackSegment == segment) PwaPrimaryButton(segment, onClick = { feedbackSegment = segment })
                else PwaOutlineButton(segment, onClick = { feedbackSegment = segment })
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Mensagem") },
                    placeholder = { Text("Escreva sua mensagem…") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(16.dp),
                )
                IconButton(
                    onClick = { mediaPickerOpen = true },
                    modifier = Modifier.testTag("composer-open-studio"),
                    enabled = !data.uploadPending && data.pendingAction == null && data.attachments.size < 20,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = "Adicionar mídia",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Text("Prioridade", style = MaterialTheme.typography.titleMedium)
        PwaFlowRow {
            listOf("normal" to "Normal", "important" to "Importante", "urgent" to "Urgente").forEach { (id, label) ->
                if (priority == id) PwaPrimaryButton(label, onClick = { priority = id })
                else PwaOutlineButton(label, onClick = { priority = id })
            }
        }
        if (targetType != "all") {
            val allOptions = if (targetType == "users") {
                data.users.map { NativeRecipientOption(it.id, it.name, it.email ?: it.login) }
            } else {
                data.groups.map { NativeRecipientOption(it.id, it.name, "${it.memberCount} membro(s)") }
            }
            NativeRecipientPicker(
                allOptions = allOptions,
                selectedIds = selectedIds,
                search = targetSearch,
                isOpen = targetPickerOpen,
                multiSelectMode = targetMultiSelect,
                singularLabel = if (targetType == "users") (if (isOwner) "Admin" else "Usuário") else "Grupo",
                pluralLabel = if (targetType == "users") (if (isOwner) "admins" else "usuários") else "grupos",
                onSearchChange = { targetSearch = it },
                onOpenChange = { targetPickerOpen = it },
                onMultiSelectModeChange = { targetMultiSelect = it },
                onSelectedIdsChange = { selectedIds = it },
                testTagPrefix = "composer-recipient-picker",
            )
        }
        Text("Anexos (${data.attachments.size}/20)", style = MaterialTheme.typography.titleMedium)
        if (data.uploadPending) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                Text("Enviando anexo…")
            }
        }
        data.attachments.forEach { attachment ->
            val isImage = attachment.mimeType.startsWith("image/")
            val isVideo = attachment.mimeType.startsWith("video/")
            val thumbBytes = attachment.previewBytes ?: attachment.originalBytes
            val thumbBitmap = remember(attachment.fileId, thumbBytes) {
                thumbBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
            }
            val durationLabel = remember(attachment.durationMs) {
                NativeVideoThumbnails.formatDuration(attachment.durationMs)
            }
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isImage) {
                        CheckerboardBox(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, Pwa.Border, RoundedCornerShape(8.dp))
                                .clickable(enabled = thumbBitmap != null) { previewAttachment = attachment }
                                .testTag("composer-attachment-thumb-${attachment.fileId}"),
                        ) {
                            if (thumbBitmap != null) {
                                Image(
                                    bitmap = thumbBitmap.asImageBitmap(),
                                    contentDescription = attachment.filename,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text("IMG", style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                            }
                        }
                    } else if (isVideo) {
                        Box(
                            modifier = Modifier
                                .size(width = 76.dp, height = 58.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black)
                                .border(1.dp, Pwa.Border, RoundedCornerShape(8.dp))
                                .clickable(enabled = attachment.localVideoUri != null) { previewVideoAttachment = attachment }
                                .testTag("composer-video-thumb-${attachment.fileId}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumbBitmap != null) {
                                Image(
                                    bitmap = thumbBitmap.asImageBitmap(),
                                    contentDescription = attachment.filename,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .background(Color.Black.copy(alpha = 0.65f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.PlayArrow,
                                    contentDescription = "Pré-visualizar vídeo",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            durationLabel?.let { dur ->
                                Text(
                                    text = dur,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(2.dp)
                                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 3.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(attachment.filename, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            buildString {
                                append(attachment.mimeType)
                                append(" • ")
                                append(formatFileSize(attachment.fileSize))
                                durationLabel?.let { append(" • $it") }
                                if (attachment.isSticker) append(" • Figurinha")
                                else if (attachment.isEdited) append(" • Editada")
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                        PwaFlowRow(horizontalGap = 6.dp, verticalGap = 4.dp) {
                            if (isImage && thumbBytes != null) {
                                PwaOutlineButton("Visualizar", onClick = { previewAttachment = attachment })
                            }
                            if (isVideo && attachment.localVideoUri != null) {
                                PwaOutlineButton("Reproduzir", onClick = { previewVideoAttachment = attachment })
                            }
                            if (attachment.isEdited && attachment.originalFileId != null) {
                                PwaOutlineButton("Restaurar", onClick = { onRestoreOriginalAttachment(attachment.fileId) })
                            }
                            PwaTextButton("Remover", onClick = { onRemoveAttachment(attachment.fileId) })
                        }
                    }
                }
            }
        }
        data.error?.let { err ->
            Text(
                err,
                color = Pwa.Primary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("composer-inline-error"),
            )
        }
        val sending = data.pendingAction == "send-notification"
        Button(
            onClick = { confirm = true },
            enabled = !sending && !data.uploadPending && content.trim().isNotEmpty() && (targetType == "all" || selectedIds.isNotEmpty()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (sending) "Enviando…" else "Enviar mensagem") }
    }

    if (mediaPickerOpen) {
        AlertDialog(
            onDismissRequest = { mediaPickerOpen = false },
            title = { Text("Adicionar mídia") },
            text = { Text("Escolha como deseja incluir conteúdo na mensagem.") },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            mediaPickerOpen = false
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Escolher foto na galeria") }
                    OutlinedButton(
                        onClick = {
                            mediaPickerOpen = false
                            studioInput = NativeStudioInitialInput(initialMode = StudioMode.Photo)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Criar imagem ou figurinha") }
                    OutlinedButton(
                        onClick = {
                            mediaPickerOpen = false
                            picker.launch(arrayOf("video/*", "audio/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Vídeo ou áudio") }
                    TextButton(onClick = { mediaPickerOpen = false }, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
                }
            },
        )
    }

    // Selected image preview: attach unchanged, or tap the pencil to edit before attaching.
    val selectedComposerImage = pendingComposerImage
    val selectedComposerImageBytes = selectedComposerImage?.initialBytes
    if (selectedComposerImage != null && selectedComposerImageBytes != null) {
        val selectedComposerImageName = selectedComposerImage.filename?.takeIf { it.isNotBlank() } ?: "imagem"
        val selectedComposerImageMime = selectedComposerImage.mimeType?.takeIf { it.startsWith("image/") }
            ?: "image/jpeg"
        NativeFullscreenImageDialog(
            title = selectedComposerImageName,
            subtitle = "Você pode usar a imagem original ou tocar no lápis para editar.",
            imageModel = selectedComposerImageBytes,
            onDismiss = { pendingComposerImage = null },
            imageTestTag = "composer-selected-image-preview",
            extraActions = {
                IconButton(
                    onClick = {
                        studioInput = selectedComposerImage
                        pendingComposerImage = null
                    },
                    modifier = Modifier.testTag("composer-selected-image-edit-pencil"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Editar imagem",
                        tint = Color.White,
                    )
                }
            },
            bottomActions = {
                TextButton(
                    onClick = {
                        onAttachStudioExport(
                            selectedComposerImageName,
                            selectedComposerImageMime,
                            selectedComposerImageBytes,
                            null,
                            false,
                        )
                        pendingComposerImage = null
                    },
                    modifier = Modifier.testTag("composer-attach-image-unchanged"),
                ) {
                    Text("Usar imagem", color = Color.White)
                }
            },
        )
    }

    // Integrated Native Image, Sticker & Composition Studio
    val activeStudio = studioInput
    if (activeStudio != null) {
        NativeImageStudioDialog(
            input = activeStudio,
            stickersState = stickersState,
            onRefreshStickers = onRefreshStickers,
            onLoadStickerBytes = onLoadStickerBytes,
            onCreateSticker = onCreateSticker,
            onRenameSticker = onRenameSticker,
            onDeleteSticker = onDeleteSticker,
            onPrepareStickerAttachment = onPrepareStickerAttachment,
            onAttachExported = onAttachStudioExport,
            onDismiss = { studioInput = null },
        )
    }

    // Fullscreen Zoomable Composer Photo Preview Dialog
    val viewing = previewAttachment
    if (viewing != null) {
        val fullBytes = viewing.originalBytes?.takeIf { !viewing.isEdited } ?: viewing.previewBytes ?: viewing.originalBytes
        NativeFullscreenImageDialog(
            title = viewing.filename,
            subtitle = "${viewing.mimeType} • ${formatFileSize(viewing.fileSize)}",
            imageModel = fullBytes,
            onDismiss = { previewAttachment = null },
            imageTestTag = "composer-photo-fullscreen",
            extraActions = {
                IconButton(
                    onClick = {
                        val target = viewing
                        previewAttachment = null
                        studioInput = NativeStudioInitialInput(
                            initialBytes = target.previewBytes ?: target.originalBytes,
                            originalBytes = target.originalBytes ?: target.previewBytes,
                            filename = target.filename,
                            mimeType = target.mimeType,
                            editingAttachmentFileId = target.fileId,
                            initialMode = if (target.isSticker) StudioMode.Sticker else StudioMode.Photo,
                        )
                    },
                    modifier = Modifier.testTag("composer-image-edit-pencil"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Editar imagem",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
        )
    }

    // Fullscreen Composer Video Preview Dialog (before sending)
    val viewingVideo = previewVideoAttachment
    if (viewingVideo?.localVideoUri != null) {
        NativeFullscreenMediaDialog(
            title = viewingVideo.filename,
            playback = work.notifique_me.nativeapp.api.NativeMediaPlayback(
                url = viewingVideo.localVideoUri,
                headers = emptyMap(),
            ),
            isAudio = false,
            onDismiss = { previewVideoAttachment = null },
        )
    }

    if (confirm) {
        val allLabel = if (data.users.isNotEmpty()) {
            if (isOwner) "todos os ${data.users.size} admin(s)" else "todos os ${data.users.size} usuário(s)"
        } else {
            if (isOwner) "todos os admins" else "todos os usuários"
        }
        val label = if (targetType == "all") allLabel else "${selectedIds.size} destino(s)"
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confirmar envio") },
            text = { Text("Enviar esta mensagem para $label? O envio consumirá créditos conforme os destinatários efetivos.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onSend(content.trim().lineSequence().first().take(120).ifBlank { "Nova mensagem" }, content.trim(), targetType, selectedIds, feedbackSegment, data.attachments, priority)
                }) { Text("Enviar") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun TemplateCard(template: NativeAdminTemplate, onApply: () -> Unit) {
    Card(
        onClick = onApply,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(template.title, style = MaterialTheme.typography.titleSmall)
            Text(template.body, maxLines = 3, style = MaterialTheme.typography.bodySmall)
            Text("${template.segment} • ${template.scope}${template.category?.let { " • $it" } ?: ""}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun UserDialog(
    user: NativeAdminUser?,
    groups: List<NativeAdminGroup>,
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String?, Long?) -> Unit,
    onUpdate: (Long, String, String?, Boolean?, String?) -> Unit,
) {
    var name by remember(user?.id) { mutableStateOf(user?.name.orEmpty()) }
    var login by remember(user?.id) { mutableStateOf(user?.login.orEmpty()) }
    var password by remember(user?.id) { mutableStateOf("") }
    var email by remember(user?.id) { mutableStateOf(user?.email.orEmpty()) }
    var groupId by remember(user?.id) { mutableStateOf<Long?>(null) }
    var announcementEnabled by remember(user?.id) { mutableStateOf(user?.announcementEnabled == true) }
    var announcementBody by remember(user?.id) { mutableStateOf(user?.announcementBody.orEmpty()) }
    var validationError by remember(user?.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (user == null) "Novo usuário" else "Editar usuário") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; validationError = null }, label = { Text("Nome") }, singleLine = true)
                if (user == null) {
                    OutlinedTextField(login, { login = it; validationError = null }, label = { Text("Login") }, singleLine = true)
                    OutlinedTextField(password, { password = it; validationError = null }, label = { Text("Senha (mín. 4 caracteres)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    Text("Após criar, você poderá copiar ou compartilhar as credenciais com o usuário.", style = MaterialTheme.typography.bodySmall)
                    if (groups.isNotEmpty()) {
                        Text("Grupo inicial opcional:", style = MaterialTheme.typography.bodySmall)
                        groups.forEach { group ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = groupId == group.id, onCheckedChange = { groupId = if (it) group.id else null })
                                Text(group.name)
                            }
                        }
                    }
                }
                OutlinedTextField(email, { email = it }, label = { Text("E-mail opcional") }, singleLine = true)
                if (user != null) {
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Aviso fixo pessoal", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = announcementEnabled, onCheckedChange = { announcementEnabled = it })
                    }
                    OutlinedTextField(
                        value = announcementBody,
                        onValueChange = { announcementBody = it.take(2000) },
                        label = { Text("Mensagem fixa exibida no app do usuário") },
                        minLines = 3,
                    )
                }
                validationError?.let { Text(it, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.trim().isBlank()) { validationError = "Informe o nome do usuário."; return@TextButton }
                if (user == null) {
                    if (login.trim().length < 3) { validationError = "O login deve ter pelo menos 3 caracteres."; return@TextButton }
                    if (password.length < 4) { validationError = "A senha deve ter pelo menos 4 caracteres."; return@TextButton }
                    onCreate(name.trim(), login.trim(), password, email.trim().ifBlank { null }, groupId)
                } else {
                    onUpdate(user.id, name.trim(), email.trim().ifBlank { null }, announcementEnabled, announcementBody)
                }
                onDismiss()
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ResetUserPasswordDialog(
    user: NativeAdminUser,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var password by remember(user.id) { mutableStateOf("") }
    var error by remember(user.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Redefinir senha — ${user.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Todas as sessões anteriores do usuário serão revogadas imediatamente.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Nova senha (mín. 4 caracteres)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                error?.let { Text(it, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (password.length < 4) { error = "Informe ao menos 4 caracteres."; return@TextButton }
                onConfirm(password)
            }) { Text("Redefinir") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ShareCredentialsDialog(
    login: String,
    password: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val text = "Seu acesso ao Notifique-me:\nLogin: $login\nSenha: $password\nAcesso: https://notifique-me.work"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Credenciais prontas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Compartilhe ou copie agora. A senha não é salva pelo aplicativo após fechar esta janela.", style = MaterialTheme.typography.bodySmall)
                Text("Login: $login", style = MaterialTheme.typography.bodyMedium)
                Text("Senha: $password", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Acesso ao Notifique-me")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { context.startActivity(Intent.createChooser(intent, "Compartilhar credenciais")) }
                onDismiss()
            }) { Text("Compartilhar") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(context, "Credenciais copiadas.", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("Copiar") }
                TextButton(onClick = onDismiss) { Text("Fechar") }
            }
        },
    )
}

@Composable
private fun GroupDialog(
    group: NativeAdminGroup?,
    onDismiss: () -> Unit,
    onCreate: (String, String?) -> Unit,
    onUpdate: (Long, String, String?) -> Unit,
) {
    var name by remember(group?.id) { mutableStateOf(group?.name.orEmpty()) }
    var description by remember(group?.id) { mutableStateOf(group?.description.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (group == null) "Novo grupo" else "Editar grupo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                OutlinedTextField(description, { description = it }, label = { Text("Descrição opcional") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.trim().isBlank()) return@TextButton
                if (group == null) onCreate(name.trim(), description.trim().ifBlank { null })
                else onUpdate(group.id, name.trim(), description.trim().ifBlank { null })
                onDismiss()
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun MembersDialog(
    group: NativeAdminGroup?,
    users: List<NativeAdminUser>,
    selectedIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Membros — ${group?.name ?: "Grupo"}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                users.forEach { user ->
                    Row {
                        Checkbox(checked = selectedIds.contains(user.id), onCheckedChange = { onToggle(user.id) })
                        Text(user.name, modifier = Modifier.padding(top = 12.dp))
                    }
                    HorizontalDivider()
                }
                if (users.isEmpty()) Text("Nenhum usuário no tenant.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun UserGroupsDialog(
    user: NativeAdminUser?,
    groups: List<NativeAdminGroup>,
    selectedIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Grupos — ${user?.name ?: "Usuário"}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                groups.forEach { group ->
                    Row {
                        Checkbox(checked = selectedIds.contains(group.id), onCheckedChange = { onToggle(group.id) })
                        Text(group.name, modifier = Modifier.padding(top = 12.dp))
                    }
                    HorizontalDivider()
                }
                if (groups.isEmpty()) Text("Nenhum grupo criado.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

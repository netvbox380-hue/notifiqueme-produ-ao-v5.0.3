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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

internal fun resolveUploadMime(context: android.content.Context, uri: android.net.Uri, displayName: String? = null): String? =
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

internal fun readUriBounded(context: android.content.Context, uri: android.net.Uri, maxBytes: Int): ByteArray {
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
    onAttachImage: (String, String, ByteArray, Long?, Boolean) -> Unit = { name, mime, bytes, _, _ -> onUpload(name, mime, bytes) },
    onRestoreOriginalAttachment: (Long) -> Unit = {},
    onUploadWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onUpload(name, mime, bytes) },
    onUploadUri: ((android.net.Uri, String, String, Long, ByteArray?, Long?) -> Unit)? = null,
    initialComposerImage: NativeComposerImage? = null,
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    onStickersRefresh: () -> Unit = {},
    onStickersLoadBytes: (String) -> Unit = {},
    onStickersCreate: ((String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit)? = null,
    onStickersRename: (Long, String) -> Unit = { _, _ -> },
    onStickersDelete: (Long) -> Unit = {},
    onStickersPrepareAttachment: ((NativePersonalSticker, (Result<NativeAdminAttachment>) -> Unit) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    headerExtra: (@Composable () -> Unit)? = null,
    contentHorizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    fillViewport: Boolean = false,
) {
    var content by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf("normal") }
    var targetType by rememberSaveable { mutableStateOf("all") }
    var selectedIds by rememberSaveable(
        stateSaver = listSaver<Set<Long>, Long>(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet()) }
    var feedbackSegment by rememberSaveable { mutableStateOf("generic") }
    var templateOpen by rememberSaveable { mutableStateOf(false) }

    val loadedUsersCount = (state as? NativeAdminUiState.Loaded)?.data?.users?.size ?: 0
    val recipientSubtitle = when (targetType) {
        "all" -> if (loadedUsersCount > 0) "Todos ($loadedUsersCount)" else "Todos"
        "groups" -> "${selectedIds.size} grupo(s)"
        else -> "${selectedIds.size} ${if (isOwner) "admin(s)" else "usuário(s)"}"
    }

    val rootModifier = if (fillViewport) {
        Modifier.fillMaxSize().background(Pwa.Background)
    } else {
        Modifier.fillMaxWidth()
    }

    Column(rootModifier) {
        // Sticky messenger header matching PWA Notifications.tsx (‹, Send avatar, Nova mensagem + subtitle, Modelos)
        if (onBack != null) {
            Surface(color = Pwa.Sidebar, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(34.dp).clip(CircleShape).testTag("composer-back"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ChevronLeft,
                                contentDescription = "Voltar para conversas",
                                tint = Pwa.Foreground,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Pwa.Primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Send,
                                contentDescription = null,
                                tint = Pwa.Primary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Nova mensagem",
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = Pwa.Foreground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            PwaText(recipientSubtitle, style = Pwa.BodyXs, color = Pwa.MutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (state is NativeAdminUiState.Loaded) {
                            Surface(
                                onClick = { templateOpen = !templateOpen },
                                shape = RoundedCornerShape(999.dp),
                                color = if (templateOpen) Pwa.Card else Color.Transparent,
                                border = BorderStroke(1.dp, if (templateOpen) Pwa.Border else Color.Transparent),
                                modifier = Modifier.testTag("composer-templates-toggle"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Book,
                                        contentDescription = null,
                                        tint = Pwa.Foreground,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = if (templateOpen) "Ocultar modelos" else "Modelos",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Pwa.Foreground,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = Pwa.Border)
                }
            }
        }

        when (state) {
            NativeAdminUiState.Hidden, NativeAdminUiState.Loading, is NativeAdminUiState.Failed -> {
                val stateModifier = if (fillViewport) {
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = contentHorizontalPadding, vertical = 14.dp)
                } else {
                    Modifier.fillMaxWidth().padding(horizontal = contentHorizontalPadding, vertical = if (onBack != null) 12.dp else 0.dp)
                }
                Column(stateModifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    headerExtra?.invoke()
                    when (state) {
                        NativeAdminUiState.Hidden -> PwaEmptyState("Carregando destinatários…")
                        NativeAdminUiState.Loading -> PwaLoadingRow("Carregando destinatários…")
                        is NativeAdminUiState.Failed -> PwaErrorPanel(state.message, onRefresh)
                        else -> Unit
                    }
                }
            }
            is NativeAdminUiState.Loaded -> {
                SendPanel(
                    data = state.data,
                    content = content,
                    onContentChange = { content = it },
                    priority = priority,
                    onPriorityChange = { priority = it },
                    targetType = targetType,
                    onTargetTypeChange = { targetType = it },
                    selectedIds = selectedIds,
                    onSelectedIdsChange = { selectedIds = it },
                    feedbackSegment = feedbackSegment,
                    onFeedbackSegmentChange = { feedbackSegment = it },
                    templateOpen = templateOpen,
                    onTemplateOpenChange = { templateOpen = it },
                    showInlineTemplateButton = onBack == null,
                    fillViewport = fillViewport,
                    contentHorizontalPadding = contentHorizontalPadding,
                    topSlot = {
                        headerExtra?.invoke()
                        state.data.successMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Green) }
                    },
                    onSend = onSend,
                    onUpload = onUpload,
                    onRemoveAttachment = onRemoveAttachment,
                    onUploadError = onUploadError,
                    isOwner = isOwner,
                    prefillUserId = prefillUserId,
                    onPrefillConsumed = onPrefillConsumed,
                    onAttachImage = onAttachImage,
                    onRestoreOriginalAttachment = onRestoreOriginalAttachment,
                    onUploadWithMeta = onUploadWithMeta,
                    onUploadUri = onUploadUri,
                    initialComposerImage = initialComposerImage,
                    stickersState = stickersState,
                    onStickersRefresh = onStickersRefresh,
                    onStickersLoadBytes = onStickersLoadBytes,
                    onStickersCreate = onStickersCreate,
                    onStickersRename = onStickersRename,
                    onStickersDelete = onStickersDelete,
                    onStickersPrepareAttachment = onStickersPrepareAttachment,
                    modifier = if (fillViewport) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth(),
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
    onAttachImage: (String, String, ByteArray, Long?, Boolean) -> Unit = { name, mime, bytes, _, _ -> onUpload(name, mime, bytes) },
    onRestoreOriginalAttachment: (Long) -> Unit = {},
    onUploadWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onUpload(name, mime, bytes) },
    onUploadUri: ((android.net.Uri, String, String, Long, ByteArray?, Long?) -> Unit)? = null,
    initialComposerImage: NativeComposerImage? = null,
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    onStickersRefresh: () -> Unit = {},
    onStickersLoadBytes: (String) -> Unit = {},
    onStickersCreate: ((String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit)? = null,
    onStickersRename: (Long, String) -> Unit = { _, _ -> },
    onStickersDelete: (Long) -> Unit = {},
    onStickersPrepareAttachment: ((NativePersonalSticker, (Result<NativeAdminAttachment>) -> Unit) -> Unit)? = null,
    content: String? = null,
    onContentChange: ((String) -> Unit)? = null,
    priority: String? = null,
    onPriorityChange: ((String) -> Unit)? = null,
    targetType: String? = null,
    onTargetTypeChange: ((String) -> Unit)? = null,
    selectedIds: Set<Long>? = null,
    onSelectedIdsChange: ((Set<Long>) -> Unit)? = null,
    feedbackSegment: String? = null,
    onFeedbackSegmentChange: ((String) -> Unit)? = null,
    templateOpen: Boolean? = null,
    onTemplateOpenChange: ((Boolean) -> Unit)? = null,
    showInlineTemplateButton: Boolean = true,
    fillViewport: Boolean = false,
    contentHorizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    topSlot: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var localContent by rememberSaveable { mutableStateOf("") }
    var localPriority by rememberSaveable { mutableStateOf("normal") }
    var localTargetType by rememberSaveable { mutableStateOf("all") }
    var localSelectedIds by rememberSaveable(
        stateSaver = listSaver<Set<Long>, Long>(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet()) }
    var localFeedbackSegment by rememberSaveable { mutableStateOf("generic") }
    var localTemplateOpen by rememberSaveable { mutableStateOf(false) }

    val activeContent = content ?: localContent
    val setContent: (String) -> Unit = { value -> if (onContentChange != null) onContentChange(value) else localContent = value }
    val activePriority = priority ?: localPriority
    val setPriority: (String) -> Unit = { value -> if (onPriorityChange != null) onPriorityChange(value) else localPriority = value }
    val activeTargetType = targetType ?: localTargetType
    val setTargetType: (String) -> Unit = { value -> if (onTargetTypeChange != null) onTargetTypeChange(value) else localTargetType = value }
    val activeSelectedIds = selectedIds ?: localSelectedIds
    val setSelectedIds: (Set<Long>) -> Unit = { value -> if (onSelectedIdsChange != null) onSelectedIdsChange(value) else localSelectedIds = value }
    val activeFeedbackSegment = feedbackSegment ?: localFeedbackSegment
    val setFeedbackSegment: (String) -> Unit = { value -> if (onFeedbackSegmentChange != null) onFeedbackSegmentChange(value) else localFeedbackSegment = value }
    val activeTemplateOpen = templateOpen ?: localTemplateOpen
    val setTemplateOpen: (Boolean) -> Unit = { value -> if (onTemplateOpenChange != null) onTemplateOpenChange(value) else localTemplateOpen = value }

    var targetSearch by remember { mutableStateOf("") }
    var targetPickerOpen by remember { mutableStateOf(false) }
    var targetMultiSelect by remember { mutableStateOf(false) }
    var templateSearch by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var editingImage by remember { mutableStateOf<NativeComposerImage?>(null) }
    var editingBatchIndex by remember { mutableStateOf<Int?>(null) }
    var openStickerCreatorInitially by remember { mutableStateOf(false) }
    var pendingComposerImage by remember(initialComposerImage) { mutableStateOf(initialComposerImage) }
    var pendingBatchImages by remember { mutableStateOf<List<Pair<NativeComposerImage, Boolean>>>(emptyList()) }
    var pendingBatchActiveIndex by remember { mutableStateOf(0) }
    var stickersDialogOpen by remember { mutableStateOf(false) }
    var mediaPickerOpen by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<NativeAdminAttachment?>(null) }
    var previewVideoAttachment by remember { mutableStateOf<NativeAdminAttachment?>(null) }
    var previewAudioAttachment by remember { mutableStateOf<NativeAdminAttachment?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(prefillUserId, data.users) {
        if (prefillUserId != null && prefillUserId > 0 && !isOwner) {
            if (data.users.any { it.id == prefillUserId }) {
                setTargetType("users")
                setSelectedIds(setOf(prefillUserId))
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
                        var name = "anexo"
                        var reportedSize = -1L
                        context.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                            null,
                            null,
                            null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (nameIdx >= 0) {
                                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                                }
                                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                    reportedSize = cursor.getLong(sizeIdx)
                                }
                            }
                        }
                        val mime = resolveUploadMime(context, uri, name)
                            ?: error("Formato não suportado. Envie imagem (JPG/PNG/GIF/WebP), vídeo (MP4/WebM/MOV) ou áudio (MP3/WAV/OGG).")
                        var videoThumbBytes: ByteArray? = null
                        var videoDurationMs: Long? = null
                        val isVideo = mime.startsWith("video/")
                        val isAudio = mime.startsWith("audio/")

                        // Streaming path for video/audio when ContentResolver reports a valid size:
                        // avoids holding multi-megabyte media payloads in RAM while queued or uploading.
                        if (onUploadUri != null && (isVideo || isAudio) && reportedSize in 1L..MAX_ATTACHMENT_READ_BYTES.toLong()) {
                            if (isVideo) {
                                val extracted = NativeVideoThumbnails.extractFromLocalUri(context, uri, 512)
                                videoThumbBytes = extracted?.jpegBytes
                                videoDurationMs = extracted?.durationMs
                                extracted?.bitmap?.recycle()
                            }
                            return@runCatching PickedAttachmentData(
                                name = name,
                                mime = mime,
                                bytes = ByteArray(0),
                                videoThumbBytes = videoThumbBytes,
                                videoDurationMs = videoDurationMs,
                                localVideoUri = uri.toString(),
                            ) to (uri to reportedSize)
                        }
                        if (reportedSize > MAX_ATTACHMENT_READ_BYTES.toLong()) {
                            error("Arquivo excede o limite permitido de ${MAX_ATTACHMENT_READ_BYTES / (1024 * 1024)} MB.")
                        }
                        val bytes = readUriBounded(context, uri, MAX_ATTACHMENT_READ_BYTES)
                        if (bytes.isEmpty()) error("O arquivo \"$name\" está vazio.")
                        var localMediaUri: String? = null
                        if (isVideo) {
                            localMediaUri = uri.toString()
                            val extracted = NativeVideoThumbnails.extractFromLocalUri(context, uri, 512)
                                ?: NativeVideoThumbnails.extractFromBytes(context, bytes, mime, 512)
                            videoThumbBytes = extracted?.jpegBytes
                            videoDurationMs = extracted?.durationMs
                            extracted?.bitmap?.recycle()
                        } else if (isAudio) {
                            localMediaUri = uri.toString()
                        }
                        PickedAttachmentData(name, mime, bytes, videoThumbBytes, videoDurationMs, localMediaUri) to null
                    }
                }
                result.onSuccess { (picked, streamRef) ->
                    if (streamRef != null && onUploadUri != null) {
                        onUploadUri(
                            streamRef.first,
                            picked.name,
                            picked.mime,
                            streamRef.second,
                            picked.videoThumbBytes,
                            picked.videoDurationMs,
                        )
                    } else {
                        onUploadWithMeta(
                            picked.name,
                            picked.mime,
                            picked.bytes,
                            picked.videoThumbBytes,
                            picked.videoDurationMs,
                            picked.localVideoUri,
                        )
                    }
                }
                    .onFailure { err -> onUploadError(err.message ?: "Falha ao ler anexo selecionado.") }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val remainingSlots = (20 - data.attachments.size).coerceAtLeast(0)
        if (remainingSlots <= 0) {
            onUploadError("Limite máximo de 20 anexos atingido.")
            return@rememberLauncherForActivityResult
        }
        val selectedUris = uris.take(remainingSlots)
        if (uris.size > remainingSlots) {
            onUploadError("Apenas $remainingSlots imagem(ns) cabem no limite de 20 anexos.")
        }
        scope.launch {
            val loadedList = withContext(Dispatchers.IO) {
                val ok = mutableListOf<NativeComposerImage>()
                val errors = mutableListOf<String>()
                selectedUris.forEach { uri ->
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
                            ?: error("\"$name\" não é uma imagem compatível.")
                        val bytes = readUriBounded(context, uri, 20 * 1024 * 1024)
                        if (bytes.isEmpty()) error("\"$name\" está vazia.")
                        NativeComposerImage(
                            initialBytes = bytes,
                            originalBytes = bytes,
                            filename = name,
                            mimeType = mime,
                        )
                    }.onSuccess { ok.add(it) }
                        .onFailure { err -> errors.add(err.message ?: "Falha ao ler imagem.") }
                }
                ok to errors
            }
            val (images, errors) = loadedList
            if (errors.isNotEmpty()) {
                onUploadError(errors.first())
            }
            if (images.isNotEmpty()) {
                mediaPickerOpen = false
                if (images.size == 1) {
                    // Single image keeps the exact WhatsApp-style preview flow.
                    pendingComposerImage = images.first()
                } else {
                    // Multi-image batch carousel: inspect, optionally edit any photo, then attach all.
                    pendingBatchImages = images.map { it to false }
                    pendingBatchActiveIndex = 0
                }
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
            setContent("")
            setPriority("normal")
            setTargetType("all")
            setSelectedIds(emptySet())
            targetSearch = ""
            targetPickerOpen = false
            targetMultiSelect = false
            setFeedbackSegment("generic")
        }
    }

    val bodyContent: @Composable () -> Unit = {
        topSlot?.invoke()
        if (showInlineTemplateButton) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    onClick = { setTemplateOpen(!activeTemplateOpen) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (activeTemplateOpen) Pwa.Card else Color.Transparent,
                    border = BorderStroke(1.dp, Pwa.Border),
                    modifier = Modifier.testTag("composer-templates-toggle"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Book, contentDescription = null, tint = Pwa.Foreground, modifier = Modifier.size(15.dp))
                        Text(
                            if (activeTemplateOpen) "Ocultar modelos" else "Modelos",
                            style = MaterialTheme.typography.labelMedium,
                            color = Pwa.Foreground,
                        )
                    }
                }
            }
        }
        if (activeTemplateOpen) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("composer-templates-panel"),
                shape = RoundedCornerShape(16.dp),
                color = Pwa.Card,
                border = BorderStroke(1.dp, Pwa.Border),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "MODELOS DE TEXTO",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                color = Pwa.MutedForeground,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "Toque em um modelo para preencher a mensagem.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pwa.MutedForeground,
                            )
                        }
                        IconButton(onClick = { setTemplateOpen(false) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Fechar modelos", tint = Pwa.Foreground, modifier = Modifier.size(16.dp))
                        }
                    }
                    OutlinedTextField(
                        value = templateSearch,
                        onValueChange = { templateSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = Pwa.MutedForeground, modifier = Modifier.size(18.dp)) },
                        placeholder = { Text("Buscar modelo...", color = Pwa.MutedForeground) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Pwa.Background,
                            unfocusedContainerColor = Pwa.Background,
                            focusedBorderColor = Pwa.Primary,
                            unfocusedBorderColor = Pwa.Border,
                            focusedTextColor = Pwa.Foreground,
                            unfocusedTextColor = Pwa.Foreground,
                        ),
                        singleLine = true,
                    )
                    if (filteredTemplates.isEmpty()) {
                        Text("Nenhum modelo encontrado.", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                    } else {
                        filteredTemplates.forEach { template ->
                            TemplateCard(template) {
                                setContent(template.body)
                                if (!isOwner) setFeedbackSegment(template.segment)
                                setTemplateOpen(false)
                                templateSearch = ""
                            }
                        }
                    }
                }
            }
        }

        // Card unificado DESTINATÁRIOS (paridade visual com PWA Notifications.tsx)
        var segmentMenuOpen by remember { mutableStateOf(false) }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Pwa.Card,
            border = BorderStroke(1.dp, Pwa.Border),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "DESTINATÁRIOS",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                    color = Pwa.MutedForeground,
                    fontWeight = FontWeight.Medium,
                )
                val allCountLabel = if (data.users.isNotEmpty()) "Todos (${data.users.size})" else "Todos"
                PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                    ComposerChoiceChip(
                        label = allCountLabel,
                        selected = activeTargetType == "all",
                        onClick = {
                            setTargetType("all")
                            setSelectedIds(emptySet())
                            targetSearch = ""
                            targetPickerOpen = false
                            targetMultiSelect = false
                        },
                    )
                    val usersLabel = if (isOwner) "Admins" else "Usuários"
                    ComposerChoiceChip(
                        label = usersLabel,
                        selected = activeTargetType == "users",
                        onClick = {
                            if (activeTargetType == "users") {
                                targetPickerOpen = !targetPickerOpen
                            } else {
                                setTargetType("users")
                                setSelectedIds(emptySet())
                                targetSearch = ""
                                targetPickerOpen = true
                                targetMultiSelect = false
                            }
                        },
                    )
                    if (!isOwner) {
                        ComposerChoiceChip(
                            label = "Grupos",
                            selected = activeTargetType == "groups",
                            onClick = {
                                if (activeTargetType == "groups") {
                                    targetPickerOpen = !targetPickerOpen
                                } else {
                                    setTargetType("groups")
                                    setSelectedIds(emptySet())
                                    targetSearch = ""
                                    targetPickerOpen = true
                                    targetMultiSelect = false
                                }
                            },
                        )
                    }
                }
                if (activeTargetType != "all") {
                    val allOptions = if (activeTargetType == "users") {
                        data.users.map { NativeRecipientOption(it.id, it.name, it.email ?: it.login) }
                    } else {
                        data.groups.map { NativeRecipientOption(it.id, it.name, "${it.memberCount} membro(s)") }
                    }
                    NativeRecipientPicker(
                        allOptions = allOptions,
                        selectedIds = activeSelectedIds,
                        search = targetSearch,
                        isOpen = targetPickerOpen,
                        multiSelectMode = targetMultiSelect,
                        singularLabel = if (activeTargetType == "users") (if (isOwner) "Admin" else "Usuário") else "Grupo",
                        pluralLabel = if (activeTargetType == "users") (if (isOwner) "admins" else "usuários") else "grupos",
                        onSearchChange = { targetSearch = it },
                        onOpenChange = { targetPickerOpen = it },
                        onMultiSelectModeChange = { targetMultiSelect = it },
                        onSelectedIdsChange = { setSelectedIds(it) },
                        testTagPrefix = "composer-recipient-picker",
                    )
                }

                // PWA hides reaction segment selector for owner
                if (!isOwner) {
                    HorizontalDivider(color = Pwa.Border.copy(alpha = 0.6f))
                    Text(
                        "REAÇÕES DO SEGMENTO",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                        color = Pwa.MutedForeground,
                        fontWeight = FontWeight.Medium,
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { segmentMenuOpen = true },
                            shape = RoundedCornerShape(12.dp),
                            color = Pwa.Background,
                            border = BorderStroke(1.dp, Pwa.Border),
                            modifier = Modifier.fillMaxWidth().testTag("composer-segment-select"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = activeFeedbackSegment,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Pwa.Foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = "Selecionar segmento de reações",
                                    tint = Pwa.MutedForeground,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = segmentMenuOpen,
                            onDismissRequest = { segmentMenuOpen = false },
                            modifier = Modifier.background(Pwa.Card),
                        ) {
                            data.feedbackSegments.forEach { segment ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = segment,
                                            color = if (segment == activeFeedbackSegment) Pwa.Primary else Pwa.Foreground,
                                            fontWeight = if (segment == activeFeedbackSegment) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        setFeedbackSegment(segment)
                                        segmentMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Pwa.Border.copy(alpha = 0.6f))
                Text(
                    "PRIORIDADE",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                    color = Pwa.MutedForeground,
                    fontWeight = FontWeight.Medium,
                )
                PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                    listOf("normal" to "Normal", "important" to "Importante", "urgent" to "Urgente").forEach { (id, label) ->
                        ComposerChoiceChip(
                            label = label,
                            selected = activePriority == id,
                            onClick = { setPriority(id) },
                        )
                    }
                }
            }
        }

        // Área de anexos estilo bolha de conversa (grade 2 colunas, paridade PWA)
        if (data.attachments.isEmpty() && !data.uploadPending) {
            Text(
                "Escreva sua mensagem abaixo ou anexe uma imagem, vídeo ou áudio.",
                style = MaterialTheme.typography.bodySmall,
                color = Pwa.MutedForeground,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp),
            )
        } else {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Surface(
                    modifier = Modifier.fillMaxWidth(0.95f),
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp),
                    color = Pwa.Card,
                    border = BorderStroke(1.dp, Pwa.Border),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Anexos (${data.attachments.size}/20)",
                                style = MaterialTheme.typography.labelSmall,
                                color = Pwa.MutedForeground,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "Toque na miniatura para ampliar",
                                style = MaterialTheme.typography.labelSmall,
                                color = Pwa.MutedForeground,
                            )
                        }
                        if (data.uploadPending) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Pwa.Primary)
                                val uploadLabel = if (data.uploadQueueCount > 1) {
                                    "Enviando anexo (${data.uploadQueueCount} na fila)…"
                                } else {
                                    "Enviando anexo…"
                                }
                                Text(uploadLabel, style = MaterialTheme.typography.bodySmall, color = Pwa.Foreground)
                            }
                        }
                        data.attachments.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { attachment ->
                                    val isImage = attachment.mimeType.startsWith("image/")
                                    val isVideo = attachment.mimeType.startsWith("video/")
                                    val isAudio = attachment.mimeType.startsWith("audio/")
                                    val editableBytes = attachment.currentBytes ?: attachment.originalBytes ?: attachment.previewBytes
                                    val thumbBytes = attachment.previewBytes ?: attachment.currentBytes ?: attachment.originalBytes
                                    val thumbBitmap = remember(attachment.fileId, thumbBytes) {
                                        thumbBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                                    }
                                    val durationLabel = remember(attachment.durationMs) {
                                        NativeVideoThumbnails.formatDuration(attachment.durationMs)
                                    }
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Pwa.Background.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, Pwa.Border),
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (isImage) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(104.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .border(1.dp, Pwa.Border, RoundedCornerShape(8.dp))
                                                        .clickable(enabled = thumbBitmap != null) { previewAttachment = attachment }
                                                        .testTag("composer-attachment-thumb-${attachment.fileId}"),
                                                ) {
                                                    ComposerImageCheckerboard(modifier = Modifier.fillMaxSize()) {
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
                                                    if (attachment.isSticker || attachment.isEdited) {
                                                        Text(
                                                            text = if (attachment.isSticker) "Figurinha" else "Editada",
                                                            color = Color.White,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            modifier = Modifier
                                                                .align(Alignment.TopStart)
                                                                .padding(4.dp)
                                                                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                                                .padding(horizontal = 5.dp, vertical = 2.dp),
                                                        )
                                                    }
                                                }
                                            } else if (isVideo) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(104.dp)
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
                                                            .size(34.dp)
                                                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                                                            .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            Icons.Outlined.PlayArrow,
                                                            contentDescription = "Pré-visualizar vídeo",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(20.dp),
                                                        )
                                                    }
                                                    durationLabel?.let { dur ->
                                                        Text(
                                                            text = dur,
                                                            color = Color.White,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            modifier = Modifier
                                                                .align(Alignment.BottomEnd)
                                                                .padding(4.dp)
                                                                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                                                .padding(horizontal = 4.dp, vertical = 1.dp),
                                                        )
                                                    }
                                                }
                                            } else if (isAudio) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(104.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(Pwa.Primary.copy(alpha = 0.14f))
                                                        .border(1.dp, Pwa.Border, RoundedCornerShape(8.dp))
                                                        .clickable(enabled = attachment.localVideoUri != null) { previewAudioAttachment = attachment }
                                                        .testTag("composer-audio-thumb-${attachment.fileId}"),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.GraphicEq,
                                                        contentDescription = "Áudio anexado",
                                                        tint = Pwa.Primary,
                                                        modifier = Modifier.size(32.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                attachment.filename,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Pwa.Foreground,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                                                if (isImage && editableBytes != null) {
                                                    ComposerTileAction(
                                                        label = "Editar",
                                                        onClick = {
                                                            editingImage = NativeComposerImage(
                                                                initialBytes = editableBytes,
                                                                originalBytes = attachment.originalBytes ?: editableBytes,
                                                                filename = attachment.filename,
                                                                mimeType = attachment.mimeType,
                                                                editingAttachmentFileId = attachment.fileId,
                                                            )
                                                        },
                                                        modifier = Modifier.testTag("composer-attachment-edit-${attachment.fileId}"),
                                                    )
                                                }
                                                if (isVideo && attachment.localVideoUri != null) {
                                                    ComposerTileAction(label = "Reproduzir", onClick = { previewVideoAttachment = attachment })
                                                }
                                                if (isAudio && attachment.localVideoUri != null) {
                                                    ComposerTileAction(
                                                        label = "Ouvir",
                                                        onClick = { previewAudioAttachment = attachment },
                                                        modifier = Modifier.testTag("composer-audio-play-${attachment.fileId}"),
                                                    )
                                                }
                                                if (attachment.isEdited && attachment.originalFileId != null) {
                                                    ComposerTileAction(label = "Restaurar", onClick = { onRestoreOriginalAttachment(attachment.fileId) })
                                                }
                                                ComposerTileAction(
                                                    label = "Remover",
                                                    destructive = true,
                                                    onClick = { onRemoveAttachment(attachment.fileId) },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (rowItems.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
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
    }

    val sending = data.pendingAction == "send-notification"
    val canSend = !sending && !data.uploadPending && activeContent.trim().isNotEmpty() && (activeTargetType == "all" || activeSelectedIds.isNotEmpty())
    val canOpenMedia = !data.uploadPending && data.pendingAction == null && data.attachments.size < 20

    val footerBar: @Composable () -> Unit = {
        val barInsetsModifier = if (fillViewport) {
            Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
        } else {
            Modifier
        }
        var inputFocused by remember { mutableStateOf(false) }
        Surface(
            color = Pwa.Background,
            modifier = Modifier.fillMaxWidth().then(barInsetsModifier),
        ) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = Pwa.Border)
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 672.dp)
                            .fillMaxWidth()
                            .padding(
                                horizontal = if (fillViewport) contentHorizontalPadding.coerceAtLeast(12.dp) else 0.dp,
                                vertical = 8.dp,
                            ),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // ESQUERDA: botão circular de clipe (Adicionar mídia)
                        Surface(
                            onClick = { if (canOpenMedia) mediaPickerOpen = true },
                            enabled = canOpenMedia,
                            shape = CircleShape,
                            color = Pwa.Card,
                            border = BorderStroke(1.dp, Pwa.Border),
                            modifier = Modifier.size(44.dp).testTag("composer-open-media"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.AttachFile,
                                    contentDescription = "Adicionar mídia",
                                    tint = if (canOpenMedia) Pwa.Foreground else Pwa.MutedForeground,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        // CENTRO: caixa estilo Telegram (pílula expansível 1→5 linhas com IME nativo sem salto)
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Pwa.Card,
                            border = BorderStroke(1.dp, if (inputFocused) Pwa.Primary else Pwa.Border),
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp, max = 132.dp),
                        ) {
                            BasicTextField(
                                value = activeContent,
                                onValueChange = { setContent(it) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { inputFocused = it.isFocused }
                                    .testTag("composer-message-input"),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = Pwa.Foreground,
                                    lineHeight = 20.sp,
                                ),
                                cursorBrush = SolidColor(Pwa.Primary),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    autoCorrectEnabled = true,
                                    imeAction = ImeAction.Default,
                                ),
                                minLines = 1,
                                maxLines = 5,
                                decorationBox = { innerTextField ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp, max = 132.dp)
                                            .padding(horizontal = 16.dp, vertical = 11.dp),
                                        contentAlignment = if (activeContent.contains('\n')) Alignment.TopStart else Alignment.CenterStart,
                                    ) {
                                        if (activeContent.isEmpty()) {
                                            Text(
                                                text = "Mensagem",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = Pwa.MutedForeground,
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                            )
                        }

                        // DIREITA: botão circular Enviar
                        val sendLabel = if (sending) "Enviando…" else "Enviar mensagem"
                        Surface(
                            onClick = { if (canSend) confirm = true },
                            enabled = canSend,
                            shape = CircleShape,
                            color = if (canSend) Pwa.Primary else Pwa.Muted,
                            modifier = Modifier
                                .size(44.dp)
                                .testTag("composer-send-button")
                                .semantics {
                                    text = AnnotatedString(sendLabel)
                                    contentDescription = sendLabel
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (sending) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Send,
                                        contentDescription = null,
                                        tint = if (canSend) Color.White else Pwa.MutedForeground,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (fillViewport) {
        Column(modifier = modifier.fillMaxSize()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 672.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = contentHorizontalPadding, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    bodyContent()
                }
            }
            footerBar()
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = contentHorizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            bodyContent()
            footerBar()
        }
    }

    if (mediaPickerOpen) {
        AlertDialog(
            onDismissRequest = { mediaPickerOpen = false },
            title = { Text("Adicionar mídia (${data.attachments.size}/20)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Escolha como deseja incluir conteúdo na mensagem.", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                    Button(
                        onClick = {
                            mediaPickerOpen = false
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        enabled = data.attachments.size < 20,
                        modifier = Modifier.fillMaxWidth().testTag("composer-media-pick-image"),
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Escolher imagem(ns) da galeria")
                    }
                    if (onStickersPrepareAttachment != null || onStickersCreate != null) {
                        OutlinedButton(
                            onClick = {
                                mediaPickerOpen = false
                                if (stickersState.stickers.isEmpty() && !stickersState.loading) {
                                    onStickersRefresh()
                                }
                                stickersDialogOpen = true
                            },
                            enabled = data.attachments.size < 20,
                            modifier = Modifier.fillMaxWidth().testTag("composer-media-pick-stickers"),
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Figurinhas")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            mediaPickerOpen = false
                            picker.launch(arrayOf("video/*", "audio/*"))
                        },
                        enabled = data.attachments.size < 20,
                        modifier = Modifier.fillMaxWidth().testTag("composer-media-pick-video-audio"),
                    ) {
                        Icon(Icons.Outlined.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Vídeo ou áudio")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mediaPickerOpen = false }) { Text("Cancelar") }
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
            subtitle = "Você pode usar a imagem original ou fazer ajustes simples.",
            imageModel = selectedComposerImageBytes,
            onDismiss = { pendingComposerImage = null },
            imageTestTag = "composer-selected-image-preview",
            extraActions = {
                IconButton(
                    onClick = {
                        editingImage = selectedComposerImage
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
                        onAttachImage(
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

    // Multi-image batch preview dialog (WhatsApp-style carousel before attaching all)
    if (pendingBatchImages.isNotEmpty() && editingImage == null) {
        val safeIdx = pendingBatchActiveIndex.coerceIn(0, pendingBatchImages.lastIndex)
        val (activeImg, activeEdited) = pendingBatchImages[safeIdx]
        val activeBitmap = remember(activeImg.initialBytes) {
            activeImg.initialBytes?.let { makeImageThumbnailBytes(it, 1080) }
                ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
        }
        Dialog(
            onDismissRequest = { pendingBatchImages = emptyList() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize().testTag("composer-batch-image-dialog"), color = Color.Black, contentColor = Color.White) {
                Column(
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Imagens selecionadas (${safeIdx + 1}/${pendingBatchImages.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                editingBatchIndex = safeIdx
                                openStickerCreatorInitially = false
                                editingImage = activeImg
                            },
                            modifier = Modifier.testTag("composer-batch-image-edit"),
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Editar esta imagem", tint = Color.White)
                        }
                        IconButton(onClick = { pendingBatchImages = emptyList() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Fechar", tint = Color.White)
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (activeBitmap != null) {
                            Image(
                                bitmap = activeBitmap.asImageBitmap(),
                                contentDescription = activeImg.filename ?: "Imagem",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (activeEdited) {
                            Text(
                                "Editada",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pendingBatchImages.forEachIndexed { idx, (item, edited) ->
                            val thumbBmp = remember(item.initialBytes) {
                                item.initialBytes?.let { makeImageThumbnailBytes(it, 160) }
                                    ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                            }
                            val selected = idx == safeIdx
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) Color(0xFF00E5FF) else Color.White.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .clickable { pendingBatchActiveIndex = idx },
                            ) {
                                if (thumbBmp != null) {
                                    Image(
                                        bitmap = thumbBmp.asImageBitmap(),
                                        contentDescription = item.filename ?: "Miniatura",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                if (edited) {
                                    Text(
                                        "Edit.",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(topEnd = 4.dp))
                                            .padding(horizontal = 3.dp, vertical = 1.dp),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(2.dp)
                                        .size(18.dp)
                                        .background(Color.Black.copy(alpha = 0.75f), CircleShape)
                                        .clickable {
                                            val next = pendingBatchImages.filterIndexed { i, _ -> i != idx }
                                            pendingBatchImages = next
                                            pendingBatchActiveIndex = if (next.isEmpty()) 0 else safeIdx.coerceAtMost(next.lastIndex)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Remover", tint = Color.White, modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { pendingBatchImages = emptyList() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancelar", color = Color.White)
                        }
                        Button(
                            onClick = {
                                val batch = pendingBatchImages
                                pendingBatchImages = emptyList()
                                batch.forEach { (img, isEdited) ->
                                    val bytes = img.initialBytes ?: return@forEach
                                    onAttachImage(
                                        img.filename?.takeIf { it.isNotBlank() } ?: "imagem",
                                        img.mimeType?.takeIf { it.startsWith("image/") } ?: "image/jpeg",
                                        bytes,
                                        null,
                                        isEdited,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("composer-batch-attach-all"),
                        ) {
                            Text("Anexar todas (${pendingBatchImages.size})")
                        }
                    }
                }
            }
        }
    }

    if (stickersDialogOpen) {
        NativePersonalStickersDialog(
            state = stickersState,
            onRefresh = onStickersRefresh,
            onLoadBytes = onStickersLoadBytes,
            onSelectSticker = { sticker ->
                val handler = onStickersPrepareAttachment
                if (handler != null) {
                    handler(sticker) { res ->
                        res.onSuccess { stickersDialogOpen = false }
                            .onFailure { err -> onUploadError(err.message ?: "Falha ao anexar figurinha.") }
                    }
                }
            },
            onRenameSticker = onStickersRename,
            onDeleteSticker = onStickersDelete,
            onCreateFromPhoto = { img ->
                openStickerCreatorInitially = true
                editingBatchIndex = null
                editingImage = img
            },
            onError = onUploadError,
            onDismiss = { stickersDialogOpen = false },
        )
    }

    val imageBeingEdited = editingImage
    if (imageBeingEdited != null) {
        val batchIdx = editingBatchIndex
        NativeComposerImageEditor(
            input = imageBeingEdited,
            onConfirm = { name, mime, bytes, replaceId, isEdited ->
                if (batchIdx != null && batchIdx in pendingBatchImages.indices) {
                    val updated = pendingBatchImages.toMutableList()
                    val prevOrig = updated[batchIdx].first.originalBytes ?: bytes
                    updated[batchIdx] = NativeComposerImage(
                        initialBytes = bytes,
                        originalBytes = prevOrig,
                        filename = name,
                        mimeType = mime,
                    ) to isEdited
                    pendingBatchImages = updated
                } else {
                    onAttachImage(name, mime, bytes, replaceId, isEdited)
                }
            },
            onDismiss = {
                editingImage = null
                editingBatchIndex = null
                openStickerCreatorInitially = false
            },
            personalStickers = stickersState.stickers,
            stickerBytesByFileKey = stickersState.bytesByFileKey,
            onRequestStickerBytes = onStickersLoadBytes,
            onSaveAsSticker = onStickersCreate?.let { creator ->
                { name, category, bytes, hasTransparency, onDone ->
                    creator(name, category, "image/png", bytes, hasTransparency, onDone)
                }
            },
            openStickerCreatorInitially = openStickerCreatorInitially,
        )
    }

    // Fullscreen Zoomable Composer Photo Preview Dialog
    val viewing = previewAttachment
    if (viewing != null) {
        val fullBytes = viewing.currentBytes ?: viewing.originalBytes?.takeIf { !viewing.isEdited } ?: viewing.previewBytes ?: viewing.originalBytes
        NativeFullscreenImageDialog(
            title = viewing.filename,
            subtitle = "${viewing.mimeType} • ${formatFileSize(viewing.fileSize)}",
            imageModel = fullBytes,
            onDismiss = { previewAttachment = null },
            imageTestTag = "composer-photo-fullscreen",
            extraActions = if (fullBytes != null) {
                {
                    IconButton(
                        onClick = {
                            editingImage = NativeComposerImage(
                                initialBytes = fullBytes,
                                originalBytes = viewing.originalBytes ?: fullBytes,
                                filename = viewing.filename,
                                mimeType = viewing.mimeType,
                                editingAttachmentFileId = viewing.fileId,
                            )
                            previewAttachment = null
                        },
                        modifier = Modifier.testTag("composer-photo-fullscreen-edit"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Editar imagem",
                            tint = Color.White,
                        )
                    }
                }
            } else null,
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

    // Fullscreen Composer Audio Preview Dialog (before sending)
    val viewingAudio = previewAudioAttachment
    if (viewingAudio?.localVideoUri != null) {
        NativeFullscreenMediaDialog(
            title = viewingAudio.filename,
            playback = work.notifique_me.nativeapp.api.NativeMediaPlayback(
                url = viewingAudio.localVideoUri,
                headers = emptyMap(),
            ),
            isAudio = true,
            onDismiss = { previewAudioAttachment = null },
        )
    }

    if (confirm) {
        val allLabel = if (data.users.isNotEmpty()) {
            if (isOwner) "todos os ${data.users.size} admin(s)" else "todos os ${data.users.size} usuário(s)"
        } else {
            if (isOwner) "todos os admins" else "todos os usuários"
        }
        val label = if (activeTargetType == "all") allLabel else "${activeSelectedIds.size} destino(s)"
        val attachmentSummary = if (data.attachments.isNotEmpty()) " (${data.attachments.size} anexo(s))" else ""
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confirmar envio") },
            text = { Text("Enviar esta mensagem$attachmentSummary para $label? O envio consumirá créditos conforme os destinatários efetivos.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onSend(
                        activeContent.trim().lineSequence().first().take(120).ifBlank { "Nova mensagem" },
                        activeContent.trim(),
                        activeTargetType,
                        activeSelectedIds,
                        activeFeedbackSegment,
                        data.attachments,
                        activePriority,
                    )
                }) { Text("Enviar") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun ComposerChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Pwa.Primary else Pwa.Background,
        border = BorderStroke(1.dp, if (selected) Pwa.Primary else Pwa.Border),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (selected) Color.White else Pwa.Foreground,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun ComposerTileAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (destructive) Color.Transparent else Pwa.Card,
        border = if (destructive) null else BorderStroke(1.dp, Pwa.Border),
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (destructive) Pwa.Primary else Pwa.Foreground,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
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

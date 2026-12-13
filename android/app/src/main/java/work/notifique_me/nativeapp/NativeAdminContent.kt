@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.NativeAdminGroup
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminTemplate
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser

private val nativeAllowedUploadTypes = setOf(
    "image/jpeg", "image/png", "image/gif", "image/webp",
    "video/mp4", "video/webm", "video/quicktime",
    "audio/mpeg", "audio/wav", "audio/ogg",
)

private fun resolveUploadMime(context: android.content.Context, uri: android.net.Uri): String? {
    val fromProvider = context.contentResolver.getType(uri)?.substringBefore(';')?.lowercase()
    if (fromProvider in nativeAllowedUploadTypes) return fromProvider
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
    val inferred = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)?.lowercase()
    return inferred?.takeIf { it in nativeAllowedUploadTypes }
}

@Composable
internal fun NativeAdminContent(
    state: NativeAdminUiState,
    onRefresh: () -> Unit,
    onCreateUser: (String, String, String, String?, Long?) -> Unit,
    onUpdateUser: (Long, String, String?) -> Unit,
    onDeleteUser: (Long) -> Unit,
    onCreateGroup: (String, String?) -> Unit,
    onUpdateGroup: (Long, String, String?) -> Unit,
    onDeleteGroup: (Long) -> Unit,
    onLoadMembers: (Long) -> Unit,
    onSaveMembers: (Long, Set<Long>) -> Unit,
    onLoadUserGroups: (Long) -> Unit,
    onSaveUserGroups: (Long, Set<Long>) -> Unit,
    onClearMembers: () -> Unit,
    onSendNotification: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>) -> Unit,
    onUploadAttachment: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    initialTab: String = "users",
    showTabs: Boolean = true,
) {
    var tab by remember(initialTab) { mutableStateOf(initialTab) }
    var search by remember { mutableStateOf("") }
    var createUserOpen by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<NativeAdminUser?>(null) }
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
                state.data.successMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                state.data.pendingAction?.let { Text("Salvando…", style = MaterialTheme.typography.bodySmall) }
                if (tab == "users") {
                    UsersPanel(state.data, search, { search = it }, { createUserOpen = true }, { editingUser = it }, { deleteUser = it }, onLoadUserGroups)
                } else if (tab == "groups") {
                    GroupsPanel(state.data, search, { search = it }, { createGroupOpen = true }, { editingGroup = it }, { deleteGroup = it }, onLoadMembers)
                } else {
                    SendPanel(state.data, onSendNotification, onUploadAttachment, onRemoveAttachment, isOwner = false)
                }
            }
        }
    }

    if (createUserOpen || editingUser != null) {
        UserDialog(
            user = editingUser,
            groups = (state as? NativeAdminUiState.Loaded)?.data?.groups.orEmpty(),
            onDismiss = { createUserOpen = false; editingUser = null },
            onCreate = onCreateUser,
            onUpdate = onUpdateUser,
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
            text = { Text("Remover ${user.name}? As entregas dele também serão removidas.") },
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
    onSend: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>) -> Unit,
    onUpload: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    isOwner: Boolean = false,
) {
    when (state) {
        NativeAdminUiState.Hidden -> PwaEmptyState("Carregando destinatários…")
        NativeAdminUiState.Loading -> PwaLoadingRow("Carregando destinatários…")
        is NativeAdminUiState.Failed -> PwaErrorPanel(state.message, onRefresh)
        is NativeAdminUiState.Loaded -> {
            state.data.error?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Primary) }
            state.data.successMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Green) }
            PwaSurface {
                SendPanel(state.data, onSend, onUpload, onRemoveAttachment, isOwner)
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
    onDelete: (NativeAdminUser) -> Unit,
    onGroups: (Long) -> Unit,
) {
    val query = search.trim().lowercase()
    val users = data.users.filter { query.isBlank() || listOf(it.name, it.login, it.email.orEmpty(), it.groupNames.joinToString()).joinToString(" ").lowercase().contains(query) }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${users.size} usuário(s) • ${data.groupedUsers} em grupos", style = MaterialTheme.typography.bodySmall)
        Button(onClick = onCreate) { Text("Novo usuário") }
    }
    OutlinedTextField(value = search, onValueChange = onSearch, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar usuário") }, singleLine = true)
    users.forEach { user ->
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(user.name, style = MaterialTheme.typography.titleMedium)
                Text(user.email ?: user.login, style = MaterialTheme.typography.bodySmall)
                Text("Grupos: ${user.groupNames.joinToString().ifBlank { "Nenhum" }}", style = MaterialTheme.typography.bodySmall)
                Text("Leitura: ${user.readRate}% • ${user.readCount}/${user.deliveredCount} lidas", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onGroups(user.id) }) { Text("Grupos") }
                    OutlinedButton(onClick = { onEdit(user) }) { Text("Editar") }
                    TextButton(onClick = { onDelete(user) }) { Text("Remover") }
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
) {
    val query = search.trim().lowercase()
    val groups = data.groups.filter { query.isBlank() || listOf(it.name, it.description.orEmpty(), it.id.toString()).joinToString(" ").lowercase().contains(query) }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${groups.size} grupo(s) • ${data.groupedUsers} usuário(s) vinculados", style = MaterialTheme.typography.bodySmall)
        Button(onClick = onCreate) { Text("Novo grupo") }
    }
    OutlinedTextField(value = search, onValueChange = onSearch, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar grupo") }, singleLine = true)
    groups.forEach { group ->
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(group.name, style = MaterialTheme.typography.titleMedium)
                group.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("${group.memberCount} membro(s) • leitura ${group.readRate}%", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onMembers(group.id) }) { Text("Membros") }
                    OutlinedButton(onClick = { onEdit(group) }) { Text("Editar") }
                    TextButton(onClick = { onDelete(group) }) { Text("Remover") }
                }
            }
        }
    }
    if (groups.isEmpty()) Text("Nenhum grupo encontrado.")
}

@Composable
private fun SendPanel(
    data: NativeAdminUiData,
    onSend: (String, String, String, Set<Long>, String, List<NativeAdminAttachment>) -> Unit,
    onUpload: (String, String, ByteArray) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    isOwner: Boolean,
) {
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var targetType by remember { mutableStateOf("all") }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var feedbackSegment by remember { mutableStateOf("generic") }
    var templateSearch by remember { mutableStateOf("") }
    var templateOpen by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.take(20 - data.attachments.size).forEach { uri ->
            val mime = resolveUploadMime(context, uri) ?: return@forEach
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "anexo"
            context.contentResolver.openInputStream(uri)?.use { input -> onUpload(name, mime, input.readBytes()) }
        }
    }

    val filteredTemplates = data.templates.filter { template ->
        val query = templateSearch.trim().lowercase()
        query.isBlank() || listOf(template.title, template.body, template.segment, template.category.orEmpty(), template.scope)
            .joinToString(" ").lowercase().contains(query)
    }

    LaunchedEffect(data.successMessage) {
        if (data.successMessage != null) {
            title = ""
            content = ""
            targetType = "all"
            selectedIds = emptySet()
            feedbackSegment = "generic"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Nova mensagem", style = MaterialTheme.typography.titleLarge)
        Text(
            "O servidor valida escopo, créditos, deliveries e fila antes de aceitar o envio.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = { templateOpen = !templateOpen }, modifier = Modifier.fillMaxWidth()) {
            Text(if (templateOpen) "Ocultar modelos" else "Usar modelo")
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
                        title = template.title
                        content = template.body
                        feedbackSegment = template.segment
                        templateOpen = false
                        templateSearch = ""
                    }
                }
            }
        }
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Título") },
            singleLine = true,
        )
        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Mensagem") },
            minLines = 5,
        )
        Text("Destinatários", style = MaterialTheme.typography.titleMedium)
        PwaFlowRow {
            if (targetType == "all") PwaPrimaryButton("Todos", onClick = { targetType = "all"; selectedIds = emptySet() })
            else PwaOutlineButton("Todos", onClick = { targetType = "all"; selectedIds = emptySet() })
            val usersLabel = if (isOwner) "Admins" else "Usuários"
            if (targetType == "users") PwaPrimaryButton(usersLabel, onClick = { targetType = "users"; selectedIds = emptySet() })
            else PwaOutlineButton(usersLabel, onClick = { targetType = "users"; selectedIds = emptySet() })
            // PWA hides the group destination for the owner: groups belong to the tenant admin.
            if (!isOwner) {
                if (targetType == "groups") PwaPrimaryButton("Grupos", onClick = { targetType = "groups"; selectedIds = emptySet() })
                else PwaOutlineButton("Grupos", onClick = { targetType = "groups"; selectedIds = emptySet() })
            }
        }
        Text("Segmento de reações", style = MaterialTheme.typography.titleMedium)
        PwaFlowRow {
            data.feedbackSegments.forEach { segment ->
                if (feedbackSegment == segment) PwaPrimaryButton(segment, onClick = { feedbackSegment = segment })
                else PwaOutlineButton(segment, onClick = { feedbackSegment = segment })
            }
        }
        if (targetType != "all") {
            val options = if (targetType == "users") data.users.map { it.id to it.name } else data.groups.map { it.id to it.name }
            options.forEach { (id, name) ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = selectedIds.contains(id),
                        onCheckedChange = { checked -> selectedIds = if (checked) selectedIds + id else selectedIds - id },
                    )
                    Text(name, modifier = Modifier.padding(top = 12.dp))
                }
                HorizontalDivider()
            }
            if (options.isEmpty()) Text("Nenhum destino disponível no seu escopo.")
        }
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Anexos (${data.attachments.size}/20)", style = MaterialTheme.typography.titleMedium)
            PwaOutlineButton(
                "Adicionar arquivos",
                onClick = { picker.launch(arrayOf("image/*", "video/*", "audio/*")) },
                enabled = !data.uploadPending && data.attachments.size < 20,
            )
        }
        if (data.uploadPending) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                Text("Enviando anexo…")
            }
        }
        data.attachments.forEach { attachment ->
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(attachment.filename, style = MaterialTheme.typography.bodyMedium)
                        Text("${attachment.mimeType} • ${attachment.fileSize} bytes", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { onRemoveAttachment(attachment.fileId) }) { Text("Remover") }
                }
            }
        }
        Button(
            onClick = { confirm = true },
            enabled = !data.uploadPending && title.trim().isNotEmpty() && content.trim().isNotEmpty() && (targetType == "all" || selectedIds.isNotEmpty()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Enviar mensagem") }
    }

    if (confirm) {
        val label = if (targetType == "all") "todos os usuários" else "${selectedIds.size} destino(s)"
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confirmar envio") },
            text = { Text("Enviar esta mensagem para $label? O envio consumirá créditos conforme os destinatários efetivos.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onSend(title.trim(), content.trim(), targetType, selectedIds, feedbackSegment, data.attachments)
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
    onUpdate: (Long, String, String?) -> Unit,
) {
    var name by remember(user?.id) { mutableStateOf(user?.name.orEmpty()) }
    var login by remember(user?.id) { mutableStateOf(user?.login.orEmpty()) }
    var password by remember(user?.id) { mutableStateOf("") }
    var email by remember(user?.id) { mutableStateOf(user?.email.orEmpty()) }
    var groupId by remember(user?.id) { mutableStateOf<Long?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (user == null) "Novo usuário" else "Editar usuário") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                if (user == null) {
                    OutlinedTextField(login, { login = it }, label = { Text("Login") }, singleLine = true)
                    OutlinedTextField(password, { password = it }, label = { Text("Senha") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    Text("A senha será enviada somente nesta requisição autenticada; não é copiada nem persistida pelo app.", style = MaterialTheme.typography.bodySmall)
                    if (groups.isNotEmpty()) {
                        Text("Grupo inicial opcional:", style = MaterialTheme.typography.bodySmall)
                        groups.forEach { group ->
                            Row {
                                Checkbox(checked = groupId == group.id, onCheckedChange = { groupId = if (it) group.id else null })
                                Text(group.name, modifier = Modifier.padding(top = 12.dp))
                            }
                        }
                    }
                }
                OutlinedTextField(email, { email = it }, label = { Text("E-mail opcional") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.trim().isBlank()) return@TextButton
                if (user == null) {
                    if (login.trim().isBlank() || password.isBlank()) return@TextButton
                    onCreate(name.trim(), login.trim(), password, email.trim().ifBlank { null }, groupId)
                } else onUpdate(user.id, name.trim(), email.trim().ifBlank { null })
                onDismiss()
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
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

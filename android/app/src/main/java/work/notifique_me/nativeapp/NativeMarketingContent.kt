@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import android.widget.Toast
import work.notifique_me.nativeapp.auth.NativeFeedbackPreset
import work.notifique_me.nativeapp.auth.NativeMarketingData
import work.notifique_me.nativeapp.auth.NativeMarketingTemplate
import work.notifique_me.nativeapp.auth.NativeMarketingUiState

@Composable
internal fun NativeMarketingContent(
    state: NativeMarketingUiState,
    onRefresh: () -> Unit,
    onSelectSegment: (String) -> Unit,
    onCreateTemplate: (String, String, String?, String, String) -> Unit,
    onDuplicateTemplate: (Long) -> Unit,
    onRemoveTemplate: (Long) -> Unit,
    onSaveFeedback: (List<NativeFeedbackPreset>) -> Unit,
    isOwner: Boolean = false,
    onSelectAdmin: (Long) -> Unit = {},
    onSaveAdminSegments: (Long, Set<String>) -> Unit = { _, _ -> },
    onInstallDefaultFeedbackPresets: () -> Unit = {},
) {
    var tab by remember { mutableStateOf("templates") }
    var createOpen by remember { mutableStateOf(false) }
    // PwaPage owns the vertical scroll; a second one here crashed the app on open.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PwaFlowRow {
            if (tab == "templates") PwaPrimaryButton("Modelos", onClick = { tab = "templates" })
            else PwaOutlineButton("Modelos", onClick = { tab = "templates" })
            if (tab == "feedback") PwaPrimaryButton("Reações", onClick = { tab = "feedback" })
            else PwaOutlineButton("Reações", onClick = { tab = "feedback" })
            if (isOwner) {
                if (tab == "segments") PwaPrimaryButton("Segmentos", onClick = { tab = "segments" })
                else PwaOutlineButton("Segmentos", onClick = { tab = "segments" })
            }
            PwaOutlineButton("Atualizar", onRefresh)
        }
        when (state) {
            NativeMarketingUiState.Hidden -> Unit
            NativeMarketingUiState.Loading -> { CircularProgressIndicator(); Text("Carregando Marketing…") }
            is NativeMarketingUiState.Failed -> { PwaText(state.message, style = Pwa.BodySm, color = Pwa.Primary); OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") } }
            is NativeMarketingUiState.Loaded -> {
                state.data.error?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Primary) }
                state.data.successMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Green) }
                state.data.pendingAction?.let { PwaText("Salvando…", style = Pwa.BodyXs, color = Pwa.MutedForeground) }
                when (tab) {
                    "templates" -> TemplatesPanel(state.data, isOwner, { createOpen = true }, onDuplicateTemplate, onRemoveTemplate)
                    "feedback" -> FeedbackPanel(state.data, isOwner, onSelectSegment, onSaveFeedback, onInstallDefaultFeedbackPresets)
                    "segments" -> AdminSegmentsPanel(state.data, onSelectAdmin, onSaveAdminSegments)
                }
            }
        }
    }
    if (createOpen) CreateTemplateDialog(
        segments = (state as? NativeMarketingUiState.Loaded)?.data?.segments.orEmpty().ifEmpty { listOf("generic") },
        isOwner = isOwner,
        onDismiss = { createOpen = false },
        onCreate = { scope, segment, category, title, body -> createOpen = false; onCreateTemplate(scope, segment, category, title, body) },
    )
}

@Composable
private fun TemplatesPanel(
    data: NativeMarketingData,
    isOwner: Boolean,
    onCreate: () -> Unit,
    onDuplicate: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var scopeFilter by remember { mutableStateOf("all") }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PwaText("${data.templates.size} modelo(s)", style = Pwa.BodySm, color = Pwa.MutedForeground)
        PwaFlowRow {
            PwaPrimaryButton("Novo modelo", onCreate)
            listOf("all" to "Todos", "global" to "Globais", "company" to "Empresa", "personal" to "Meus").forEach { (id, label) ->
                if (scopeFilter == id) PwaPrimaryButton(label, onClick = { scopeFilter = id })
                else PwaOutlineButton(label, onClick = { scopeFilter = id })
            }
        }
        PwaTextField(search, { search = it }, label = "Buscar modelo por título, texto ou segmento", modifier = Modifier.fillMaxWidth())
    }
    val q = search.trim().lowercase()
    val visible = data.templates.filter { t ->
        (scopeFilter == "all" || t.scope == scopeFilter) &&
            (q.isBlank() || listOf(t.title, t.body, t.segment, t.category.orEmpty(), t.scope).joinToString(" ").lowercase().contains(q))
    }
    if (visible.isEmpty()) PwaText("Nenhum modelo disponível para os filtros selecionados.", style = Pwa.BodySm, color = Pwa.MutedForeground)
    visible.forEach { template ->
        TemplateCard(template, isOwner, onDuplicate, onRemove)
    }
}

@Composable
private fun TemplateCard(template: NativeMarketingTemplate, isOwner: Boolean, onDuplicate: (Long) -> Unit, onRemove: (Long) -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val canRemove = isOwner || template.scope != "global"
    val scopeLabel = when (template.scope) {
        "global" -> "Global"
        "company" -> "Empresa"
        else -> "Pessoal"
    }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PwaText(template.title, style = Pwa.Body.copy(fontWeight = FontWeight.Bold))
            PwaText("$scopeLabel • ${template.segment}${template.category?.let { " • $it" } ?: ""}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
            PwaText(template.body, style = Pwa.BodySm)
            PwaFlowRow {
                PwaOutlineButton("Copiar texto", onClick = {
                    clipboard.setText(AnnotatedString(template.body))
                    Toast.makeText(context, "Texto copiado.", Toast.LENGTH_SHORT).show()
                })
                if (template.scope != "personal") PwaOutlineButton("Duplicar", onClick = { onDuplicate(template.id) })
                if (canRemove) PwaTextButton("Remover", onClick = { confirmRemove = true })
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remover modelo?") },
            text = { Text("O modelo ficará inativo e não aparecerá mais nesta biblioteca.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; onRemove(template.id) }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun FeedbackPanel(
    data: NativeMarketingData,
    isOwner: Boolean,
    onSelectSegment: (String) -> Unit,
    onSave: (List<NativeFeedbackPreset>) -> Unit,
    onInstallDefaults: () -> Unit,
) {
    var draft by remember(data.feedbackSegment, data.feedback) { mutableStateOf(data.feedback) }
    PwaText("Reações por segmento", style = Pwa.H3)
    if (isOwner) {
        PwaOutlineButton("Instalar padrões globais", onClick = onInstallDefaults, enabled = data.pendingAction == null)
    }
    PwaFlowRow {
        data.segments.forEach { segment ->
            if (segment == data.feedbackSegment) PwaPrimaryButton(segment, onClick = { onSelectSegment(segment) })
            else PwaOutlineButton(segment, onClick = { onSelectSegment(segment) })
        }
    }
    draft.forEachIndexed { index, item ->
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    PwaText("Reação #${index + 1}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                    if (draft.size > 1) {
                        PwaTextButton("Remover", onClick = { draft = draft.filterIndexed { i, _ -> i != index } })
                    }
                }
                OutlinedTextField(
                    value = item.key,
                    onValueChange = { value ->
                        val sanitized = value.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(80)
                        draft = draft.mapIndexed { i, x -> if (i == index) x.copy(key = sanitized) else x }
                    },
                    label = { Text("Chave (a-z, 0-9, _)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(item.emoji, { value -> draft = draft.mapIndexed { i, x -> if (i == index) x.copy(emoji = value.take(16)) else x } }, label = { Text("Emoji") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(item.label, { value -> draft = draft.mapIndexed { i, x -> if (i == index) x.copy(label = value.take(120)) else x } }, label = { Text("Rótulo") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        }
    }
    val validDraft = draft.isNotEmpty() && draft.all { it.key.matches(Regex("^[a-z0-9_]+$")) && it.label.isNotBlank() && it.emoji.isNotBlank() }
    PwaFlowRow {
        PwaOutlineButton("Adicionar", onClick = { if (draft.size < 8) draft = draft + NativeFeedbackPreset("opcao_${draft.size + 1}", "Nova reação", "💬") }, enabled = draft.size < 8)
        PwaPrimaryButton("Salvar reações", onClick = { onSave(draft) }, enabled = validDraft && data.pendingAction == null)
    }
}

@Composable
private fun AdminSegmentsPanel(
    data: NativeMarketingData,
    onSelectAdmin: (Long) -> Unit,
    onSaveAdminSegments: (Long, Set<String>) -> Unit,
) {
    var draftSegments by remember(data.selectedAdminId, data.selectedAdminSegments) { mutableStateOf(data.selectedAdminSegments) }
    PwaText("Segmentos liberados por administrador", style = Pwa.H3)
    if (data.admins.isEmpty()) {
        PwaEmptyState("Nenhum administrador encontrado.")
        return
    }
    PwaFlowRow {
        data.admins.forEach { admin ->
            val selected = admin.id == data.selectedAdminId
            if (selected) PwaPrimaryButton(admin.name, onClick = { onSelectAdmin(admin.id) })
            else PwaOutlineButton(admin.name, onClick = { onSelectAdmin(admin.id) })
        }
    }
    val selectedAdminId = data.selectedAdminId ?: return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PwaText("Selecione os segmentos disponíveis para modelos globais:", style = Pwa.BodySm)
            data.segments.forEach { segment ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = draftSegments.contains(segment),
                        onCheckedChange = { checked -> draftSegments = if (checked) draftSegments + segment else draftSegments - segment },
                    )
                    Text(segment)
                }
            }
            PwaPrimaryButton(
                "Salvar segmentos",
                onClick = { onSaveAdminSegments(selectedAdminId, draftSegments) },
                enabled = data.pendingAction == null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CreateTemplateDialog(
    segments: List<String>,
    isOwner: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, String, String?, String, String) -> Unit,
) {
    var scope by remember { mutableStateOf(if (isOwner) "global" else "personal") }
    var segment by remember { mutableStateOf(segments.firstOrNull() ?: "generic") }
    var category by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo modelo") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PwaFlowRow {
                    if (isOwner) {
                        if (scope == "global") PwaPrimaryButton("Global", onClick = { scope = "global" }) else PwaOutlineButton("Global", onClick = { scope = "global" })
                    }
                    if (scope == "personal") PwaPrimaryButton("Pessoal", onClick = { scope = "personal" }) else PwaOutlineButton("Pessoal", onClick = { scope = "personal" })
                    if (!isOwner) {
                        if (scope == "company") PwaPrimaryButton("Empresa", onClick = { scope = "company" }) else PwaOutlineButton("Empresa", onClick = { scope = "company" })
                    }
                }
                PwaText("Segmento", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                    segments.forEach { seg ->
                        if (segment == seg) PwaPrimaryButton(seg, onClick = { segment = seg })
                        else PwaOutlineButton(seg, onClick = { segment = seg })
                    }
                }
                OutlinedTextField(category, { category = it }, label = { Text("Categoria opcional") }, singleLine = true)
                OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                OutlinedTextField(body, { body = it }, label = { Text("Conteúdo") }, minLines = 4, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(scope, segment.trim(), category.trim().ifBlank { null }, title.trim(), body.trim()) },
                enabled = title.trim().length >= 2 && body.trim().length >= 2,
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

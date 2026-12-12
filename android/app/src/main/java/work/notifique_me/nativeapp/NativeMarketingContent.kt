package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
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
) {
    var tab by remember { mutableStateOf("templates") }
    var createOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (tab == "templates") Button(onClick = { tab = "templates" }) { Text("Modelos") }
            else OutlinedButton(onClick = { tab = "templates" }) { Text("Modelos") }
            if (tab == "feedback") Button(onClick = { tab = "feedback" }) { Text("Reações") }
            else OutlinedButton(onClick = { tab = "feedback" }) { Text("Reações") }
            OutlinedButton(onClick = onRefresh) { Text("Atualizar") }
        }
        when (state) {
            NativeMarketingUiState.Hidden -> Unit
            NativeMarketingUiState.Loading -> { CircularProgressIndicator(); Text("Carregando Marketing…") }
            is NativeMarketingUiState.Failed -> { Text(state.message); OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") } }
            is NativeMarketingUiState.Loaded -> {
                state.data.error?.let { Text(it) }
                state.data.successMessage?.let { Text(it) }
                state.data.pendingAction?.let { Text("Salvando…") }
                if (tab == "templates") {
                    TemplatesPanel(state.data, { createOpen = true }, onDuplicateTemplate, onRemoveTemplate)
                } else {
                    FeedbackPanel(state.data, onSelectSegment, onSaveFeedback)
                }
            }
        }
    }
    if (createOpen) CreateTemplateDialog(
        segments = (state as? NativeMarketingUiState.Loaded)?.data?.segments.orEmpty(),
        onDismiss = { createOpen = false },
        onCreate = { scope, segment, category, title, body -> createOpen = false; onCreateTemplate(scope, segment, category, title, body) },
    )
}

@Composable
private fun TemplatesPanel(
    data: NativeMarketingData,
    onCreate: () -> Unit,
    onDuplicate: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${data.templates.size} modelo(s)")
        Button(onClick = onCreate) { Text("Novo modelo") }
    }
    if (data.templates.isEmpty()) Text("Nenhum modelo disponível para este administrador.")
    data.templates.forEach { template ->
        TemplateCard(template, onDuplicate, onRemove)
    }
}

@Composable
private fun TemplateCard(template: NativeMarketingTemplate, onDuplicate: (Long) -> Unit, onRemove: (Long) -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(template.title)
            Text("${template.scope} • ${template.segment}${template.category?.let { " • $it" } ?: ""}")
            Text(template.body)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (template.scope != "personal") OutlinedButton(onClick = { onDuplicate(template.id) }) { Text("Duplicar") }
                TextButton(onClick = { confirmRemove = true }) { Text("Remover") }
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
    onSelectSegment: (String) -> Unit,
    onSave: (List<NativeFeedbackPreset>) -> Unit,
) {
    var draft by remember(data.feedbackSegment, data.feedback) { mutableStateOf(data.feedback) }
    Text("Reações por segmento")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        data.segments.forEach { segment ->
            if (segment == data.feedbackSegment) Button(onClick = {}) { Text(segment) }
            else OutlinedButton(onClick = { onSelectSegment(segment) }) { Text(segment) }
        }
    }
    draft.forEachIndexed { index, item ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(item.emoji, { value -> draft = draft.mapIndexed { i, x -> if (i == index) x.copy(emoji = value.take(16)) else x } }, label = { Text("Emoji") }, modifier = Modifier.weight(0.25f), singleLine = true)
            OutlinedTextField(item.label, { value -> draft = draft.mapIndexed { i, x -> if (i == index) x.copy(label = value.take(120)) else x } }, label = { Text("Rótulo") }, modifier = Modifier.weight(0.75f), singleLine = true)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { if (draft.size < 8) draft = draft + NativeFeedbackPreset("opcao_${draft.size + 1}", "Nova reação", "💬") }, enabled = draft.size < 8) { Text("Adicionar") }
        Button(onClick = { onSave(draft) }, enabled = draft.isNotEmpty()) { Text("Salvar reações") }
    }
}

@Composable
private fun CreateTemplateDialog(
    segments: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String, String, String?, String, String) -> Unit,
) {
    var scope by remember { mutableStateOf("personal") }
    var segment by remember { mutableStateOf(segments.firstOrNull() ?: "generic") }
    var category by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo modelo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (scope == "personal") Button(onClick = { scope = "personal" }) { Text("Pessoal") } else OutlinedButton(onClick = { scope = "personal" }) { Text("Pessoal") }
                    if (scope == "company") Button(onClick = { scope = "company" }) { Text("Empresa") } else OutlinedButton(onClick = { scope = "company" }) { Text("Empresa") }
                }
                OutlinedTextField(segment, { segment = it }, label = { Text("Segmento") }, supportingText = { Text(segments.joinToString(", ")) }, singleLine = true)
                OutlinedTextField(category, { category = it }, label = { Text("Categoria") }, singleLine = true)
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

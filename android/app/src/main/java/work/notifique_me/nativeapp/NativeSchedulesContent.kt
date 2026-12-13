@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.NativeSchedule
import work.notifique_me.nativeapp.auth.NativeScheduleTarget
import work.notifique_me.nativeapp.auth.NativeSchedulesData
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState

@Composable
internal fun NativeSchedulesContent(
    state: NativeSchedulesUiState,
    onRefresh: () -> Unit,
    onCreate: (String, String, String, String, Set<Long>, String, String, String?) -> Unit,
    onUpdate: (Long, String, String, String, String, Set<Long>, String, String, String?, Boolean?) -> Unit,
    onToggle: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onTimeline: (Long) -> Unit,
    onCloseTimeline: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<NativeSchedule?>(null) }
    var createOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<NativeSchedule?>(null) }
    Column(modifier = Modifier.testTag("admin-schedules-section"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Agendamentos", style = MaterialTheme.typography.titleLarge)
            PwaFlowRow {
                PwaOutlineButton("Atualizar", onRefresh)
                PwaPrimaryButton("Novo", onClick = { createOpen = true }, modifier = Modifier.testTag("schedule-create"))
            }
        }
        when (state) {
            NativeSchedulesUiState.Hidden -> Unit
            NativeSchedulesUiState.Loading -> { CircularProgressIndicator(); Text("Carregando agendamentos…") }
            is NativeSchedulesUiState.Failed -> { Text(state.message, color = MaterialTheme.colorScheme.error); OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") } }
            is NativeSchedulesUiState.Loaded -> {
                val data = state.data
                data.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                data.successMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                data.pendingAction?.let { Text("Salvando…", style = MaterialTheme.typography.bodySmall) }
                Summary(data)
                PwaTextField(search, { search = it }, label = "Buscar título ou conteúdo", modifier = Modifier.fillMaxWidth())
                val q = search.trim().lowercase()
                val rows = data.schedules.filter { q.isBlank() || "${it.title} ${it.content}".lowercase().contains(q) }
                if (rows.isEmpty()) Text(if (data.schedules.isEmpty()) "Nenhum agendamento criado." else "Nenhum agendamento encontrado.")
                rows.forEach { schedule ->
                    ScheduleCard(schedule, data, { editor = schedule }, { onToggle(schedule.id, !schedule.isActive) }, { deleteTarget = schedule }, { onTimeline(schedule.id) })
                }
                if (data.selectedTimelineId != null) TimelineDialog(data, onCloseTimeline)
            }
        }
    }
    if (createOpen) ScheduleEditor(null, (state as? NativeSchedulesUiState.Loaded)?.data ?: NativeSchedulesData(), { createOpen = false }, onCreate = onCreate, onUpdate = onUpdate)
    editor?.let { schedule -> ScheduleEditor(schedule, (state as? NativeSchedulesUiState.Loaded)?.data ?: NativeSchedulesData(), { editor = null }, onCreate, onUpdate) }
    deleteTarget?.let { schedule ->
        AlertDialog(onDismissRequest = { deleteTarget = null }, title = { Text("Excluir agendamento") }, text = { Text("Excluir ${schedule.title}? Esta ação não pode ser desfeita.") }, confirmButton = { TextButton(onClick = { onDelete(schedule.id); deleteTarget = null }) { Text("Excluir") } }, dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancelar") } })
    }
}

@Composable private fun Summary(data: NativeSchedulesData) {
    val active = data.schedules.count { it.isActive }
    val waiting = data.schedules.count { it.isActive && it.lastRunStatus == null }
    val failed = data.schedules.count { it.lastRunStatus == "failed" || it.lastRunStatus == "partial" }
    val metrics = listOf("Total" to data.total.toString(), "Ativos" to active.toString(), "Aguardando" to waiting.toString(), "Falhas" to failed.toString())
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            val columns = if (maxWidth >= 640.dp) 4 else 2
            PwaGrid(items = metrics, columns = columns, gap = 8.dp) { (label, value) ->
                PwaField(label = label, value = value)
            }
        }
    }
}

@Composable private fun ScheduleCard(schedule: NativeSchedule, data: NativeSchedulesData, onEdit: () -> Unit, onToggle: () -> Unit, onDelete: () -> Unit, onTimeline: () -> Unit) {
    val names = when (schedule.targetType) { "all" -> "Todos os usuários"; "users" -> "${schedule.targetIds.size} usuário(s)"; else -> "${schedule.targetIds.size} grupo(s)" }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) { Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(schedule.title, style = MaterialTheme.typography.titleMedium)
            Text(if (schedule.isActive) "Ativo" else "Pausado", color = if (schedule.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        }
        Text(schedule.content, maxLines = 3)
        Text("${schedule.scheduledFor ?: "Data não informada"} • ${schedule.recurrence} • prioridade ${schedule.priority}", style = MaterialTheme.typography.bodySmall)
        Text("Destinatários: $names", style = MaterialTheme.typography.bodySmall)
        schedule.lastRunStatus?.let { Text("Última execução: $it${schedule.lastRunMessage?.let { m -> " — $m" } ?: ""}", style = MaterialTheme.typography.bodySmall) }
        PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
            PwaOutlineButton("Editar", onEdit)
            PwaOutlineButton(if (schedule.isActive) "Pausar" else "Retomar", onToggle)
            PwaOutlineButton("Timeline", onTimeline)
            PwaTextButton("Excluir", onDelete)
        }
    } }
}

@Composable private fun ScheduleEditor(schedule: NativeSchedule?, data: NativeSchedulesData, onDismiss: () -> Unit, onCreate: (String, String, String, String, Set<Long>, String, String, String?) -> Unit, onUpdate: (Long, String, String, String, String, Set<Long>, String, String, String?, Boolean?) -> Unit) {
    var title by remember(schedule?.id) { mutableStateOf(schedule?.title.orEmpty()) }
    var content by remember(schedule?.id) { mutableStateOf(schedule?.content.orEmpty()) }
    var priority by remember(schedule?.id) { mutableStateOf(schedule?.priority ?: "normal") }
    var targetType by remember(schedule?.id) { mutableStateOf(schedule?.targetType ?: "all") }
    var targetIds by remember(schedule?.id) { mutableStateOf(schedule?.targetIds?.toSet() ?: emptySet()) }
    var recurrence by remember(schedule?.id) { mutableStateOf(schedule?.recurrence ?: "none") }
    var date by remember(schedule?.id) { mutableStateOf(schedule?.scheduledFor?.take(16).orEmpty()) }
    var segment by remember(schedule?.id) { mutableStateOf(schedule?.feedbackSegment ?: "generic") }
    val options: List<NativeScheduleTarget> = if (targetType == "users") data.users else data.groups
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (schedule == null) "Novo agendamento" else "Editar agendamento") }, text = {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
            OutlinedTextField(content, { content = it }, label = { Text("Conteúdo") }, minLines = 3)
            Text("Prioridade")
            ChoiceRow(listOf("normal", "important", "urgent"), priority) { priority = it }
            Text("Destinatários")
            ChoiceRow(listOf("all", "users", "groups"), targetType) { targetType = it; targetIds = emptySet() }
            if (targetType != "all") options.forEach { target -> Row { Checkbox(targetIds.contains(target.id), { checked -> targetIds = if (checked) targetIds + target.id else targetIds - target.id }); Text(target.name, modifier = Modifier.padding(top = 12.dp)) } }
            if (targetType != "all" && options.isEmpty()) Text("Nenhum destino disponível no seu escopo.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(date, { date = it }, label = { Text("Data e hora (AAAA-MM-DDTHH:MM)") }, singleLine = true)
            Text("Recorrência")
            ChoiceRow(listOf("none", "hourly", "daily", "weekly", "monthly", "yearly"), recurrence) { recurrence = it }
            Text("Segmento")
            ChoiceRow(data.feedbackSegments, segment) { segment = it }
        }
    }, confirmButton = { TextButton(enabled = title.isNotBlank() && content.isNotBlank() && date.isNotBlank() && (targetType == "all" || targetIds.isNotEmpty()), onClick = { if (schedule == null) onCreate(title.trim(), content.trim(), priority, targetType, targetIds, recurrence, date, segment) else onUpdate(schedule.id, title.trim(), content.trim(), priority, targetType, targetIds, recurrence, date, segment, null); onDismiss() }) { Text("Salvar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable private fun ChoiceRow(values: List<String>, selected: String, onSelect: (String) -> Unit) {
    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
        values.forEach { value ->
            if (selected == value) PwaPrimaryButton(value, onClick = { onSelect(value) })
            else PwaOutlineButton(value, onClick = { onSelect(value) })
        }
    }
}

@Composable private fun TimelineDialog(data: NativeSchedulesData, onClose: () -> Unit) { AlertDialog(onDismissRequest = onClose, title = { Text("Timeline do agendamento") }, text = { Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { if (data.timeline.isEmpty()) Text("Carregando timeline…") else data.timeline.forEach { item -> Card(modifier = Modifier.fillMaxWidth()) { Column(modifier = Modifier.padding(10.dp)) { Text(item.title, style = MaterialTheme.typography.titleSmall); item.at?.let { Text(it, style = MaterialTheme.typography.bodySmall) }; item.description?.let { Text(it) } } } } } }, confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } }) }

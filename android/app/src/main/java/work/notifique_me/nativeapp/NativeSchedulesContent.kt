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
import work.notifique_me.nativeapp.auth.nativeScheduleDisplayDate
import work.notifique_me.nativeapp.auth.nativeScheduleLocalInput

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
    isOwner: Boolean = false,
) {
    var search by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("all") }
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
                data.successMessage?.let { Text(it, color = Pwa.Green) }
                data.pendingAction?.let { Text("Salvando…", style = MaterialTheme.typography.bodySmall) }
                Summary(data)
                if (data.schedules.isNotEmpty()) {
                    val activeCount = data.schedules.count { it.isActive }
                    val pausedCount = data.schedules.count { !it.isActive }
                    val failedCount = data.schedules.count { it.lastRunStatus == "failed" || it.lastRunStatus == "partial" }
                    PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                        listOf(
                            "all" to "Todos (${data.schedules.size})",
                            "active" to "Ativos ($activeCount)",
                            "paused" to "Pausados ($pausedCount)",
                            "failed" to "Falhas ($failedCount)",
                        ).forEach { (id, label) ->
                            if (statusFilter == id) PwaPrimaryButton(label, onClick = { statusFilter = id })
                            else PwaOutlineButton(label, onClick = { statusFilter = id })
                        }
                    }
                    PwaTextField(search, { search = it }, label = "Buscar título ou conteúdo", modifier = Modifier.fillMaxWidth())
                }
                val q = search.trim().lowercase()
                val rows = data.schedules.filter { item ->
                    val matchesStatus = when (statusFilter) {
                        "active" -> item.isActive
                        "paused" -> !item.isActive
                        "failed" -> item.lastRunStatus == "failed" || item.lastRunStatus == "partial"
                        else -> true
                    }
                    matchesStatus && (q.isBlank() || "${item.title} ${item.content}".lowercase().contains(q))
                }
                if (rows.isEmpty()) Text(if (data.schedules.isEmpty()) "Nenhum agendamento criado." else "Nenhum agendamento encontrado.")
                rows.forEach { schedule ->
                    ScheduleCard(schedule, data, { editor = schedule }, { onToggle(schedule.id, !schedule.isActive) }, { deleteTarget = schedule }, { onTimeline(schedule.id) })
                }
                if (data.selectedTimelineId != null) TimelineDialog(data, onCloseTimeline)
            }
        }
    }
    if (createOpen) ScheduleEditor(null, (state as? NativeSchedulesUiState.Loaded)?.data ?: NativeSchedulesData(), isOwner, { createOpen = false }, onCreate = onCreate, onUpdate = onUpdate)
    editor?.let { schedule -> ScheduleEditor(schedule, (state as? NativeSchedulesUiState.Loaded)?.data ?: NativeSchedulesData(), isOwner, { editor = null }, onCreate, onUpdate) }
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

private fun schedulePriorityLabel(value: String): String = when (value) {
    "important" -> "Importante"
    "urgent" -> "Urgente"
    else -> "Normal"
}

private fun scheduleRecurrenceLabel(value: String): String = when (value) {
    "hourly" -> "A cada hora"
    "daily" -> "Diário"
    "weekly" -> "Semanal"
    "monthly" -> "Mensal"
    "yearly" -> "Anual"
    else -> "Uma vez"
}

private fun scheduleTargetLabel(value: String, isOwner: Boolean): String = when (value) {
    "users" -> if (isOwner) "Admins" else "Usuários"
    "groups" -> "Grupos"
    else -> "Todos"
}

@Composable private fun ScheduleCard(schedule: NativeSchedule, data: NativeSchedulesData, onEdit: () -> Unit, onToggle: () -> Unit, onDelete: () -> Unit, onTimeline: () -> Unit) {
    val names = when (schedule.targetType) { "all" -> "Todos os destinatários"; "users" -> "${schedule.targetIds.size} destinatário(s)"; else -> "${schedule.targetIds.size} grupo(s)" }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) { Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(schedule.title, style = MaterialTheme.typography.titleMedium)
            Text(if (schedule.isActive) "Ativo" else "Pausado", color = if (schedule.isActive) Pwa.Green else MaterialTheme.colorScheme.error)
        }
        Text(schedule.content, maxLines = 3)
        Text("${nativeScheduleDisplayDate(schedule.scheduledFor)} • ${scheduleRecurrenceLabel(schedule.recurrence)} • ${schedulePriorityLabel(schedule.priority)}", style = MaterialTheme.typography.bodySmall)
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

@Composable private fun ScheduleEditor(schedule: NativeSchedule?, data: NativeSchedulesData, isOwner: Boolean, onDismiss: () -> Unit, onCreate: (String, String, String, String, Set<Long>, String, String, String?) -> Unit, onUpdate: (Long, String, String, String, String, Set<Long>, String, String, String?, Boolean?) -> Unit) {
    var title by remember(schedule?.id) { mutableStateOf(schedule?.title.orEmpty()) }
    var content by remember(schedule?.id) { mutableStateOf(schedule?.content.orEmpty()) }
    var priority by remember(schedule?.id) { mutableStateOf(schedule?.priority ?: "normal") }
    var targetType by remember(schedule?.id) { mutableStateOf(schedule?.targetType ?: "all") }
    var targetIds by remember(schedule?.id) { mutableStateOf(schedule?.targetIds?.toSet() ?: emptySet()) }
    var recurrence by remember(schedule?.id) { mutableStateOf(schedule?.recurrence ?: "none") }
    // Convert UTC ISO from server into local system timezone so editing never shifts the schedule time.
    var date by remember(schedule?.id) { mutableStateOf(nativeScheduleLocalInput(schedule?.scheduledFor)) }
    var segment by remember(schedule?.id) { mutableStateOf(schedule?.feedbackSegment ?: "generic") }
    var targetSearch by remember(schedule?.id) { mutableStateOf("") }
    var targetPickerOpen by remember(schedule?.id) { mutableStateOf(false) }
    var targetMultiSelect by remember(schedule?.id) { mutableStateOf(false) }
    var templatesOpen by remember(schedule?.id) { mutableStateOf(false) }
    val allTargetOptions = (if (targetType == "users") data.users else data.groups).map {
        NativeRecipientOption(it.id, it.name, it.detail)
    }
    val targetChoices = if (isOwner) listOf("all", "users") else listOf("all", "users", "groups")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (schedule == null) "Novo agendamento" else "Editar agendamento") }, text = {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (data.templates.isNotEmpty()) {
                OutlinedButton(onClick = { templatesOpen = !templatesOpen }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (templatesOpen) "Ocultar modelos" else "Usar modelo de marketing")
                }
                if (templatesOpen) {
                    data.templates.take(10).forEach { tpl ->
                        Card(onClick = {
                            title = tpl.title
                            content = tpl.body
                            segment = tpl.segment
                            templatesOpen = false
                        }, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(tpl.title, style = MaterialTheme.typography.titleSmall)
                                Text(tpl.body, maxLines = 2, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
            OutlinedTextField(content, { content = it }, label = { Text("Conteúdo") }, minLines = 3)
            Text("Prioridade")
            ChoiceRow(listOf("normal", "important", "urgent"), priority, ::schedulePriorityLabel) { priority = it }
            Text("Destinatários")
            ChoiceRow(targetChoices, targetType, { scheduleTargetLabel(it, isOwner) }) { next ->
                targetType = next
                targetIds = emptySet()
                targetSearch = ""
                targetPickerOpen = next != "all"
                targetMultiSelect = false
            }
            if (targetType != "all") {
                NativeRecipientPicker(
                    allOptions = allTargetOptions,
                    selectedIds = targetIds,
                    search = targetSearch,
                    isOpen = targetPickerOpen,
                    multiSelectMode = targetMultiSelect,
                    singularLabel = if (targetType == "users") (if (isOwner) "Admin" else "Usuário") else "Grupo",
                    pluralLabel = if (targetType == "users") (if (isOwner) "admins" else "usuários") else "grupos",
                    onSearchChange = { targetSearch = it },
                    onOpenChange = { targetPickerOpen = it },
                    onMultiSelectModeChange = { targetMultiSelect = it },
                    onSelectedIdsChange = { targetIds = it },
                    testTagPrefix = "schedule-recipient-picker",
                )
            }
            OutlinedTextField(date, { date = it }, label = { Text("Data e hora local (AAAA-MM-DDTHH:MM)") }, singleLine = true)
            Text("Recorrência")
            ChoiceRow(listOf("none", "hourly", "daily", "weekly", "monthly", "yearly"), recurrence, ::scheduleRecurrenceLabel) { recurrence = it }
            Text("Segmento")
            ChoiceRow(data.feedbackSegments, segment, { it }) { segment = it }
        }
    }, confirmButton = { TextButton(enabled = title.isNotBlank() && content.isNotBlank() && date.isNotBlank() && (targetType == "all" || targetIds.isNotEmpty()), onClick = { if (schedule == null) onCreate(title.trim(), content.trim(), priority, targetType, targetIds, recurrence, date, segment) else onUpdate(schedule.id, title.trim(), content.trim(), priority, targetType, targetIds, recurrence, date, segment, null); onDismiss() }) { Text("Salvar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable private fun ChoiceRow(values: List<String>, selected: String, labelOf: (String) -> String, onSelect: (String) -> Unit) {
    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
        values.forEach { value ->
            if (selected == value) PwaPrimaryButton(labelOf(value), onClick = { onSelect(value) })
            else PwaOutlineButton(labelOf(value), onClick = { onSelect(value) })
        }
    }
}

@Composable private fun TimelineDialog(data: NativeSchedulesData, onClose: () -> Unit) { AlertDialog(onDismissRequest = onClose, title = { Text("Timeline do agendamento") }, text = { Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { if (data.timeline.isEmpty()) Text("Carregando timeline…") else data.timeline.forEach { item -> Card(modifier = Modifier.fillMaxWidth()) { Column(modifier = Modifier.padding(10.dp)) { Text(item.title, style = MaterialTheme.typography.titleSmall); item.at?.let { Text(nativeScheduleDisplayDate(it), style = MaterialTheme.typography.bodySmall) }; item.description?.let { Text(it) } } } } } }, confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } }) }

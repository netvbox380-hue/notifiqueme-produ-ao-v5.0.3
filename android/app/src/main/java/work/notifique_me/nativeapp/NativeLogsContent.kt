@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import work.notifique_me.nativeapp.auth.NativeLog
import work.notifique_me.nativeapp.auth.NativeLogsData
import work.notifique_me.nativeapp.auth.NativeLogsUiState

@Composable
internal fun NativeLogsContent(
    state: NativeLogsUiState,
    onRefresh: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var actionFilter by remember { mutableStateOf("") }
    var entityFilter by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.testTag("admin-logs-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Logs ADMIN", style = MaterialTheme.typography.titleLarge)
            PwaFlowRow { PwaOutlineButton("Atualizar", onRefresh) }
        }
        when (state) {
            NativeLogsUiState.Loading -> {
                CircularProgressIndicator()
                Text("Carregando logs…")
            }
            is NativeLogsUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeLogsUiState.Loaded -> {
                val data = state.data
                data.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LogsFilters(
                    search = search,
                    onSearchChange = { search = it },
                    actionFilter = actionFilter,
                    onActionChange = { actionFilter = it },
                    entityFilter = entityFilter,
                    onEntityChange = { entityFilter = it },
                )
                val query = search.trim().lowercase()
                val actionQuery = actionFilter.trim().lowercase()
                val entityQuery = entityFilter.trim().lowercase()
                val rows = data.logs.filter { log ->
                    val searchable = listOf(log.action, log.entityType.orEmpty(), log.details.orEmpty(), log.createdAt.orEmpty()).joinToString(" ").lowercase()
                    val matchesSearch = query.isBlank() || searchable.contains(query)
                    val matchesAction = actionQuery.isBlank() || log.action.lowercase().contains(actionQuery)
                    val matchesEntity = entityQuery.isBlank() || log.entityType.orEmpty().lowercase().contains(entityQuery)
                    matchesSearch && matchesAction && matchesEntity
                }
                if (rows.isEmpty()) {
                    Text(if (data.logs.isEmpty()) "Nenhum log administrativo encontrado." else "Nenhum log corresponde aos filtros.")
                } else {
                    rows.forEach { log -> LogCard(log) }
                }
                LogsPagination(data, rows.size, onPrevious, onNext)
            }
        }
    }
}

@Composable
private fun LogsFilters(
    search: String,
    onSearchChange: (String) -> Unit,
    actionFilter: String,
    onActionChange: (String) -> Unit,
    entityFilter: String,
    onEntityChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Buscar nos logs") },
            singleLine = true,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = actionFilter,
                onValueChange = onActionChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ação") },
                singleLine = true,
            )
            OutlinedTextField(
                value = entityFilter,
                onValueChange = onEntityChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Entidade") },
                singleLine = true,
            )
        }
    }
}

@Composable
private fun LogCard(log: NativeLog) {
    var expanded by remember(log.id) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(log.action, style = MaterialTheme.typography.titleMedium)
                Text(log.createdAt ?: "Data não informada", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "Entidade: ${log.entityType ?: "não informada"}${log.entityId?.let { " #$it" } ?: ""}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("Log #${log.id} • usuário relacionado: ${log.userId ?: "não informado"}", style = MaterialTheme.typography.bodySmall)
            log.details?.let { details ->
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Ocultar detalhes" else "Mostrar detalhes") }
                if (expanded) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        // PwaPage already provides the vertical scroll; nesting verticalScroll here crashed on expand.
                        Text(
                            details,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogsPagination(data: NativeLogsData, visibleRows: Int, onPrevious: () -> Unit, onNext: () -> Unit) {
    val first = if (data.total == 0) 0 else data.offset + 1
    val last = (data.offset + data.logs.size).coerceAtMost(data.total)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Exibindo $first–$last de ${data.total} logs" + if (visibleRows != data.logs.size) " (${visibleRows} após filtros)" else "")
        PwaFlowRow {
            PwaOutlineButton("Anterior", onPrevious, enabled = data.offset > 0)
            PwaPrimaryButton("Próxima", onNext, enabled = data.offset + data.logs.size < data.total)
        }
    }
}

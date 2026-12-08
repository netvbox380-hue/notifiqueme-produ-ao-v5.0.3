package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.NativeInboxItem
import work.notifique_me.nativeapp.auth.NativeInboxUiState
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
internal fun NativeInboxContent(
    state: NativeInboxUiState,
    onRefresh: () -> Unit,
    onMarkRead: (Long) -> Unit,
    onLoadMore: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Seus avisos", style = MaterialTheme.typography.titleLarge)
                if (state is NativeInboxUiState.Loaded) {
                    val unreadLabel = if (state.unreadCount == 1) "1 aviso não lido" else "${state.unreadCount} avisos não lidos"
                    Text(unreadLabel, style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedButton(onClick = onRefresh, enabled = state !is NativeInboxUiState.Loading &&
                !(state is NativeInboxUiState.Loaded && state.isRefreshing)) {
                Text("Atualizar")
            }
        }
        when (state) {
            NativeInboxUiState.Hidden -> Unit
            NativeInboxUiState.Loading -> {
                CircularProgressIndicator(modifier = Modifier.testTag("inbox-loading"))
                Text("Carregando avisos…")
            }
            NativeInboxUiState.SessionExpired -> Text("Validando novamente sua sessão…")
            is NativeInboxUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                Button(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeInboxUiState.Loaded -> {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state.items.isEmpty()) {
                    Text("Você ainda não tem avisos.")
                } else {
                    state.items.forEach { item -> InboxItemCard(item, onMarkRead) }
                }
                if (state.isRefreshing) Text("Atualizando…")
                if (state.nextBeforeDeliveryId != null) {
                    Button(onClick = onLoadMore, enabled = !state.isLoadingMore, modifier = Modifier.fillMaxWidth()) {
                        if (state.isLoadingMore) CircularProgressIndicator() else Text("Carregar mais avisos")
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxItemCard(item: NativeInboxItem, onMarkRead: (Long) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("inbox-item-${item.deliveryId}")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(if (item.isRead) "Lido" else "Novo", style = MaterialTheme.typography.labelMedium)
            }
            Text(item.content, style = MaterialTheme.typography.bodyMedium)
            Text(formatInboxDate(item.createdAt.time), style = MaterialTheme.typography.labelSmall)
            if (!item.isRead) {
                OutlinedButton(onClick = { onMarkRead(item.deliveryId) }, modifier = Modifier.testTag("mark-read-${item.deliveryId}")) {
                    Text("Marcar como lido")
                }
            }
        }
    }
}

private fun formatInboxDate(epochMillis: Long): String =
    SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale.getDefault()).format(epochMillis)

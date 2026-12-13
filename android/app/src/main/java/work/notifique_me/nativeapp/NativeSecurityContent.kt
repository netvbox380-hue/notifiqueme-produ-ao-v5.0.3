@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.NativeSecurityData
import work.notifique_me.nativeapp.auth.NativeSecurityDevice
import work.notifique_me.nativeapp.auth.NativeSecurityEvent
import work.notifique_me.nativeapp.auth.NativeSecurityUiState

@Composable
internal fun NativeSecurityContent(
    state: NativeSecurityUiState,
    onRefresh: () -> Unit,
    onRevokeDevice: (Long) -> Unit,
    onRevokeAllDevices: () -> Unit,
    onRegenerateKey: (Boolean) -> Unit,
    onHideGeneratedKey: () -> Unit,
) {
    var deviceToRevoke by remember { mutableStateOf<NativeSecurityDevice?>(null) }
    var confirmRevokeAll by remember { mutableStateOf(false) }
    var confirmRegenerate by remember { mutableStateOf<Boolean?>(null) }

    // The page body never scrolls on its own: PwaPage already provides the single
    // vertical scroll. Nesting scrolls here threw IllegalStateException on measure and
    // closed the app as soon as Segurança was opened.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Segurança", style = MaterialTheme.typography.headlineMedium)
            PwaFlowRow { PwaOutlineButton("Atualizar", onRefresh) }
        }
        when (state) {
            NativeSecurityUiState.Loading -> {
                CircularProgressIndicator(modifier = Modifier.padding(12.dp))
                Text("Carregando dispositivos e eventos…")
            }
            is NativeSecurityUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeSecurityUiState.Loaded -> {
                state.data.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.data.pendingAction?.let { Text("Processando…", style = MaterialTheme.typography.bodySmall) }
                GeneratedKeyCard(state.data, onHideGeneratedKey)
                SecurityActions(
                    onRegenerate = { confirmRegenerate = false },
                    onRegenerateAndRevoke = { confirmRegenerate = true },
                    onRevokeAll = { confirmRevokeAll = true },
                )
                DevicesCard(state.data.devices, onRevoke = { deviceToRevoke = it })
                EventsCard(state.data.events)
            }
        }
    }

    deviceToRevoke?.let { device ->
        AlertDialog(
            onDismissRequest = { deviceToRevoke = null },
            title = { Text("Remover aparelho?") },
            text = { Text("O acesso deste aparelho será revogado e ele precisará ser autorizado novamente.") },
            confirmButton = {
                TextButton(onClick = { onRevokeDevice(device.id); deviceToRevoke = null }) { Text("Remover") }
            },
            dismissButton = { TextButton(onClick = { deviceToRevoke = null }) { Text("Cancelar") } },
        )
    }
    if (confirmRevokeAll) {
        AlertDialog(
            onDismissRequest = { confirmRevokeAll = false },
            title = { Text("Revogar todos os aparelhos?") },
            text = { Text("Todos os aparelhos autorizados serão desconectados. Essa ação não pode ser desfeita.") },
            confirmButton = {
                TextButton(onClick = { onRevokeAllDevices(); confirmRevokeAll = false }) { Text("Revogar todos") }
            },
            dismissButton = { TextButton(onClick = { confirmRevokeAll = false }) { Text("Cancelar") } },
        )
    }
    confirmRegenerate?.let { revokeDevices ->
        AlertDialog(
            onDismissRequest = { confirmRegenerate = null },
            title = { Text("Regenerar chave?") },
            text = {
                Text(
                    if (revokeDevices) "Uma nova chave será criada e todos os aparelhos atuais serão revogados."
                    else "Uma nova chave será criada. A chave atual deixará de funcionar.",
                )
            },
            confirmButton = {
                TextButton(onClick = { onRegenerateKey(revokeDevices); confirmRegenerate = null }) { Text("Regenerar") }
            },
            dismissButton = { TextButton(onClick = { confirmRegenerate = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun GeneratedKeyCard(data: NativeSecurityData, onHide: () -> Unit) {
    data.generatedKey?.let { key ->
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nova chave de autorização", style = MaterialTheme.typography.titleMedium)
                Text("Guarde-a agora. Ela fica visível apenas nesta tela e não é copiada automaticamente.", style = MaterialTheme.typography.bodySmall)
                Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = onHide) { Text("Ocultar e limpar") }
            }
        }
    }
}

@Composable
private fun SecurityActions(
    onRegenerate: () -> Unit,
    onRegenerateAndRevoke: () -> Unit,
    onRevokeAll: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Controles de segurança", style = MaterialTheme.typography.titleMedium)
            Text("A chave é mostrada uma única vez nesta sessão de tela.", style = MaterialTheme.typography.bodySmall)
            PwaFlowRow {
                PwaOutlineButton("Nova chave", onRegenerate)
                PwaOutlineButton("Nova chave + revogar", onRegenerateAndRevoke)
            }
            PwaPrimaryButton("Revogar todos os aparelhos", onRevokeAll, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DevicesCard(devices: List<NativeSecurityDevice>, onRevoke: (NativeSecurityDevice) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Aparelhos autorizados (${devices.size})", style = MaterialTheme.typography.titleMedium)
            if (devices.isEmpty()) Text("Nenhum aparelho autorizado.", style = MaterialTheme.typography.bodySmall)
            devices.forEach { device ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(device.deviceName ?: "Aparelho sem nome", style = MaterialTheme.typography.titleSmall)
                        device.userAgent?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text("Último acesso: ${device.lastSeenAt ?: "indisponível"}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onRevoke(device) }) { Text("Remover aparelho") }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventsCard(events: List<NativeSecurityEvent>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Eventos recentes", style = MaterialTheme.typography.titleMedium)
            if (events.isEmpty()) Text("Nenhum evento registrado.", style = MaterialTheme.typography.bodySmall)
            events.take(20).forEach { event ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(event.eventType, style = MaterialTheme.typography.bodyMedium)
                    Text(event.createdAt ?: "data indisponível", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import work.notifique_me.nativeapp.auth.NativeBillingData
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import java.util.Locale

@Composable
internal fun NativeBillingContent(
    state: NativeBillingUiState,
    onRefresh: () -> Unit,
    onPlanCheckout: (String) -> Unit,
    onCreditCheckout: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Plano e cobrança", style = MaterialTheme.typography.titleLarge)
        when (state) {
            NativeBillingUiState.Hidden -> Unit
            NativeBillingUiState.Loading -> { CircularProgressIndicator(); Text("Carregando cobrança…") }
            is NativeBillingUiState.Failed -> { Text(state.message, color = MaterialTheme.colorScheme.error); OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") } }
            is NativeBillingUiState.Loaded -> BillingLoaded(state.data, onRefresh, onPlanCheckout, onCreditCheckout)
        }
    }
}

@Composable
private fun BillingLoaded(data: NativeBillingData, onRefresh: () -> Unit, onPlanCheckout: (String) -> Unit, onCreditCheckout: (String) -> Unit) {
    data.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("billing-error")) }
    data.success?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("billing-success")) }
    if (data.isSuperAdmin) {
        Text(
            "👑 OWNER COM ACESSO GLOBAL IRRESTRITO.",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("billing-owner-banner"),
        )
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Status da assinatura", style = MaterialTheme.typography.titleMedium)
            Text("${data.planName} — R$ ${data.planPrice}/mês")
            Text("Status: ${data.status} | ${data.daysRemaining} dia(s) restantes")
            Text("Créditos/dia: ${data.dailyCredits} | Usuários: ${data.maxUsers} | Destinatários/envio: ${data.maxRecipients}")
            Text("Uso hoje: ${data.usage} / ${data.usageLimit} — restantes: ${data.usageRemaining}")
            Text("Saldo extra: ${data.walletBalance} créditos")
            data.expiresAt?.let { Text("Vencimento: $it") }
        }
    }
    if (!data.isSuperAdmin) Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Planos disponíveis", style = MaterialTheme.typography.titleMedium)
            data.plans.forEach { plan ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(plan.name)
                        Text("R$ ${plan.price} | ${plan.credits} créditos/dia | até ${plan.users} usuários")
                    }
                    Button(onClick = { onPlanCheckout(plan.id) }, enabled = data.configured && data.pending == null, modifier = Modifier.testTag("billing-plan-${plan.id}")) { Text("Assinar") }
                }
            }
            if (!data.configured) Text("Checkout indisponível: Mercado Pago não está configurado no servidor.", color = MaterialTheme.colorScheme.error)
        }
    }
    if (!data.isSuperAdmin) Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Créditos extras", style = MaterialTheme.typography.titleMedium)
            data.packs.forEach { pack ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("+${pack.credits} créditos — R$ ${pack.price}", modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { onCreditCheckout(pack.id) }, enabled = data.configured && data.pending == null, modifier = Modifier.testTag("billing-pack-${pack.id}")) { Text("Comprar") }
                }
            }
        }
    }
    if (!data.isSuperAdmin) Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Histórico financeiro", style = MaterialTheme.typography.titleMedium)
            if (data.history.isEmpty()) Text("Nenhuma movimentação registrada.")
            else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.history.forEach { payment ->
                    Text("${payment.kind.uppercase()} — R$ ${String.format(Locale("pt", "BR"), "%.2f", payment.amountCents / 100.0)} — ${payment.status}")
                    payment.createdAt?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Atualizar cobrança") }
}

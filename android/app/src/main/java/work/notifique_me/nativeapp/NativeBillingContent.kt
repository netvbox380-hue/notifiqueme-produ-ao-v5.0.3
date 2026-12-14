package work.notifique_me.nativeapp

import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.auth.NativeBillingData
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.nativeScheduleDisplayDate
import java.util.Locale

@Composable
internal fun NativeBillingContent(
    state: NativeBillingUiState,
    onRefresh: () -> Unit,
    onPlanCheckout: (String) -> Unit,
    onCreditCheckout: (String) -> Unit,
    onUpdateBranding: (String?, String?, String?, String?, String?) -> Unit = { _, _, _, _, _ -> },
    onUploadLogo: (String, String, String) -> Unit = { _, _, _ -> },
    onBrandingError: (String) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Plano e cobrança", style = MaterialTheme.typography.titleLarge)
        when (state) {
            NativeBillingUiState.Hidden -> Unit
            NativeBillingUiState.Loading -> { CircularProgressIndicator(); Text("Carregando cobrança…") }
            is NativeBillingUiState.Failed -> { Text(state.message, color = MaterialTheme.colorScheme.error); OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") } }
            is NativeBillingUiState.Loaded -> BillingLoaded(state.data, onRefresh, onPlanCheckout, onCreditCheckout, onUpdateBranding, onUploadLogo, onBrandingError)
        }
    }
}

@Composable
private fun BillingLoaded(
    data: NativeBillingData,
    onRefresh: () -> Unit,
    onPlanCheckout: (String) -> Unit,
    onCreditCheckout: (String) -> Unit,
    onUpdateBranding: (String?, String?, String?, String?, String?) -> Unit,
    onUploadLogo: (String, String, String) -> Unit,
    onBrandingError: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    data.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("billing-error")) }
    data.success?.let { Text(it, color = Pwa.Green, modifier = Modifier.testTag("billing-success")) }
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
            data.expiresAt?.let { Text("Vencimento: ${nativeScheduleDisplayDate(it)}") }
        }
    }
    if (!data.isSuperAdmin) {
        WhiteLabelBrandingCard(data, onUpdateBranding, onUploadLogo, onBrandingError, context, clipboard, scope)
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
                    payment.createdAt?.let { Text(nativeScheduleDisplayDate(it), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Atualizar cobrança") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhiteLabelBrandingCard(
    data: NativeBillingData,
    onUpdateBranding: (String?, String?, String?, String?, String?) -> Unit,
    onUploadLogo: (String, String, String) -> Unit,
    onBrandingError: (String) -> Unit,
    context: android.content.Context,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    var brandName by remember(data.brandName) { mutableStateOf(data.brandName.orEmpty()) }
    var brandColor by remember(data.brandPrimaryColor) { mutableStateOf(data.brandPrimaryColor.orEmpty()) }
    var supportPhone by remember(data.supportPhone) { mutableStateOf(data.supportPhone.orEmpty()) }
    var pixKey by remember(data.pixKey) { mutableStateOf(data.pixKey.orEmpty()) }
    var mpLink by remember(data.mercadoPagoLink) { mutableStateOf(data.mercadoPagoLink.orEmpty()) }
    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val allowed = setOf("image/png", "image/jpeg", "image/webp")
                    val rawMime = context.contentResolver.getType(uri)?.substringBefore(';')?.lowercase()
                    val mime = if (rawMime in allowed) rawMime else {
                        val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.lowercase()?.takeIf { it in allowed }
                    } ?: error("Use uma imagem PNG, JPG ou WebP.")
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Não foi possível ler o arquivo selecionado.")
                    require(bytes.isNotEmpty() && bytes.size <= 2 * 1024 * 1024) { "A logo deve ter no máximo 2 MB." }
                    val filename = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "logo.png"
                    Triple(filename, mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
            }
            result.onSuccess { (filename, mime, b64) -> onUploadLogo(filename, mime, b64) }
                .onFailure { onBrandingError(it.message ?: "Não foi possível carregar a logo.") }
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Personalização White-Label", style = MaterialTheme.typography.titleMedium)
            if (!data.whiteLabel) {
                Text("Disponível nos planos Pro e Business. Faça upgrade para personalizar nome, logo, cor e dados de pagamento.", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            OutlinedTextField(brandName, { brandName = it }, label = { Text("Nome da marca") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(brandColor, { brandColor = it }, label = { Text("Cor primária (ex.: #FF0000)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(supportPhone, { supportPhone = it }, label = { Text("WhatsApp / Telefone de suporte") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pixKey, { pixKey = it }, label = { Text("Chave PIX") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(mpLink, { mpLink = it }, label = { Text("Link de pagamento Mercado Pago (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            PwaFlowRow {
                PwaPrimaryButton(
                    text = if (data.pending == "branding") "Salvando…" else "Salvar marca",
                    onClick = { onUpdateBranding(brandName, brandColor, supportPhone, pixKey, mpLink) },
                    enabled = data.pending == null,
                )
                PwaOutlineButton(
                    text = if (data.pending == "logo") "Enviando…" else "Enviar logo",
                    onClick = { logoPicker.launch("image/*") },
                    enabled = data.pending == null,
                )
                if (pixKey.isNotBlank()) {
                    PwaOutlineButton("Copiar PIX", onClick = {
                        clipboard.setText(AnnotatedString(pixKey.trim()))
                        Toast.makeText(context, "Chave PIX copiada.", Toast.LENGTH_SHORT).show()
                    })
                }
                if (mpLink.startsWith("https://", ignoreCase = true)) {
                    PwaOutlineButton("Abrir link", onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(mpLink.trim()))) }
                    })
                }
            }
        }
    }
}

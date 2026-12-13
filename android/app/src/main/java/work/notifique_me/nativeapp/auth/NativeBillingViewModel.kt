package work.notifique_me.nativeapp.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException
import java.net.URL

internal data class NativeBillingPlan(val id: String, val name: String, val price: String, val credits: Int, val users: Int, val recipients: Int)
internal data class NativeBillingPack(val id: String, val credits: Int, val price: String)
internal data class NativeBillingPayment(val id: Long, val kind: String, val amountCents: Int, val status: String, val createdAt: String?)
internal data class NativeBillingData(
    val planName: String = "",
    val plan: String = "",
    val planPrice: String = "",
    val status: String = "",
    val daysRemaining: Int = 0,
    val isSuperAdmin: Boolean = false,
    val expiresAt: String? = null,
    val dailyCredits: Int = 0,
    val maxRecipients: Int = 0,
    val maxUsers: Int = 0,
    val usage: Int = 0,
    val usageLimit: Int = 0,
    val usageRemaining: Int = 0,
    val walletBalance: Int = 0,
    val configured: Boolean = false,
    val plans: List<NativeBillingPlan> = emptyList(),
    val packs: List<NativeBillingPack> = emptyList(),
    val history: List<NativeBillingPayment> = emptyList(),
    val error: String? = null,
    val pending: String? = null,
    val success: String? = null,
)

internal sealed interface NativeBillingUiState {
    data object Hidden : NativeBillingUiState
    data object Loading : NativeBillingUiState
    data class Loaded(val data: NativeBillingData) : NativeBillingUiState
    data class Failed(val message: String) : NativeBillingUiState
}

internal class NativeBillingViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let { NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application)) }
    private val mutableState = MutableStateFlow<NativeBillingUiState>(NativeBillingUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() { generation++; busy = false; mutableState.value = NativeBillingUiState.Hidden }

    fun refresh() {
        val mgr = manager ?: run { mutableState.value = NativeBillingUiState.Failed("Servidor não configurado."); return }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeBillingUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeBillingUiState.Loading else NativeBillingUiState.Loaded(previous.copy(error = null, success = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { load(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }
                if (request == generation) mutableState.value = NativeBillingUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) {
                if (request == generation) mutableState.value = previous?.let { NativeBillingUiState.Loaded(it.copy(error = friendlyMessage(error))) } ?: NativeBillingUiState.Failed(friendlyMessage(error))
            } finally { if (request == generation) busy = false }
        }
    }

    fun createPlanCheckout(plan: String) = checkout("plan:$plan") { client ->
        client.mutation("billing.createPlanCheckout", JSONObject().put("plan", plan).put("recurring", true))
    }

    fun createCreditCheckout(packId: String) = checkout("credits:$packId") { client ->
        client.mutation("billing.createCreditCheckout", JSONObject().put("packId", packId))
    }

    private fun checkout(action: String, operation: (TrpcClient) -> Any?) {
        val mgr = manager ?: run { setError("Servidor não configurado."); return }
        val current = (mutableState.value as? NativeBillingUiState.Loaded)?.data ?: return
        if (busy) return
        busy = true
        val request = ++generation
        mutableState.value = NativeBillingUiState.Loaded(current.copy(error = null, success = null, pending = action))
        viewModelScope.launch {
            try {
                val checkoutUrl = withContext(Dispatchers.IO) { parseCheckoutUrl(operation(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)))) }
                if (request == generation) {
                    val next = (mutableState.value as? NativeBillingUiState.Loaded)?.data ?: current
                    mutableState.value = NativeBillingUiState.Loaded(next.copy(pending = null, success = "Checkout pronto. Confirme o pagamento no Mercado Pago.", error = null))
                    onCheckoutUrl?.invoke(checkoutUrl)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) { if (request == generation) setError(friendlyMessage(error)) }
            finally { if (request == generation) busy = false }
        }
    }

    var onCheckoutUrl: ((String) -> Unit)? = null

    private fun load(client: TrpcClient): NativeBillingData {
        val subscription = client.query("tenant.getSubscription") as? JSONObject ?: JSONObject()
        val catalog = client.query("tenant.getPlanCatalog") as? JSONObject ?: JSONObject()
        // Subscription.tsx only enables usage/billing queries when !isSuperAdmin:
        // billing.* and tenant.getUsageToday require a tenant admin on the server.
        val isSuperAdmin = subscription.optBoolean("isSuperAdmin", false)
        val usage = if (isSuperAdmin) JSONObject() else client.query("tenant.getUsageToday") as? JSONObject ?: JSONObject()
        val status = if (isSuperAdmin) JSONObject() else client.query("billing.status") as? JSONObject ?: JSONObject()
        val history = if (isSuperAdmin) JSONArray() else client.query("billing.history")
        val limits = subscription.optJSONObject("limits") ?: JSONObject()
        val wallet = status.optJSONObject("wallet") ?: JSONObject()
        return NativeBillingData(
            planName = subscription.optString("planDisplayName", subscription.optString("plan")), plan = subscription.optString("plan"),
            planPrice = subscription.optString("monthlyPrice", "0"), status = subscription.optString("status", "unknown"),
            daysRemaining = subscription.optInt("daysRemaining", 0), expiresAt = subscription.stringOrNull("subscriptionExpiresAt"),
            isSuperAdmin = isSuperAdmin,
            dailyCredits = limits.optInt("dailyCredits", 0), maxRecipients = limits.optInt("maxRecipientsPerSend", 0), maxUsers = limits.optInt("maxUsers", 0),
            usage = usage.optInt("creditsUsed", 0), usageLimit = usage.optInt("limit", limits.optInt("dailyCredits", 0)), usageRemaining = usage.optInt("remaining", limits.optInt("dailyCredits", 0)),
            walletBalance = wallet.optInt("balance", 0), configured = status.optBoolean("configured", false),
            plans = parsePlans(catalog.optJSONArray("plans")), packs = parsePacks(catalog.optJSONArray("extraCredits")), history = parseHistory(history),
        )
    }

    private fun parseCheckoutUrl(value: Any?): String {
        val json = value as? JSONObject ?: throw IOException("Resposta de checkout inválida")
        val raw = json.stringOrNull("checkoutUrl") ?: throw IOException("Mercado Pago não retornou o endereço de pagamento")
        val url = URL(raw)
        require(url.protocol.equals("https", true) && url.userInfo == null) { "Endereço de checkout inválido" }
        require(url.host.isNotBlank()) { "Endereço de checkout inválido" }
        return url.toString()
    }

    private fun parsePlans(array: JSONArray?): List<NativeBillingPlan> = array?.objects()?.map { json ->
        NativeBillingPlan(json.optString("id"), json.optString("displayName", json.optString("id")), json.optString("monthlyPrice", "0"), json.optInt("dailyCredits"), json.optInt("maxUsers"), json.optInt("maxRecipientsPerSend"))
    } ?: emptyList()
    private fun parsePacks(array: JSONArray?): List<NativeBillingPack> = array?.objects()?.map { json -> NativeBillingPack(json.optString("id"), json.optInt("credits"), json.optString("price", "0")) } ?: emptyList()
    private fun parseHistory(value: Any?): List<NativeBillingPayment> = (value as? JSONArray)?.objects()?.mapNotNull { json ->
        val id = json.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
        NativeBillingPayment(id, json.optString("kind"), json.optInt("amountCents"), json.optString("status"), json.stringOrNull("createdAt"))
    } ?: emptyList()

    private fun setError(message: String) {
        val current = (mutableState.value as? NativeBillingUiState.Loaded)?.data
        mutableState.value = current?.let { NativeBillingUiState.Loaded(it.copy(error = message, pending = null)) } ?: NativeBillingUiState.Failed(message)
    }
    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when { error.isUnauthorized -> "Sua sessão expirou. Entre novamente."; error.isForbidden -> "Seu perfil não tem acesso à cobrança."; error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."; else -> error.message ?: "Não foi possível concluir a operação." }
        is NativeAuthException -> when (error.httpStatus) { 401 -> "Sua sessão expirou. Entre novamente."; 403 -> "Seu perfil não tem acesso à cobrança."; 429 -> "Muitas consultas. Aguarde e tente novamente."; else -> error.message ?: "Falha de autenticação." }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível concluir a operação com segurança."
    }
}

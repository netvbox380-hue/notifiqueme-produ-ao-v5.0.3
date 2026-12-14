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

internal data class NativeReferral(
    val id: Long,
    val status: String,
    val recipientName: String?,
    val recipientEmail: String?,
    val invitedName: String?,
    val createdAt: String?,
    val acceptedAt: String?,
    val expiresAt: String?,
    val subscriptionConfirmed: Boolean,
    val inviterName: String? = null,
    val inviterOpenId: String? = null,
    val invitedUserId: Long? = null,
    val invitedOpenId: String? = null,
    val subscriptionSource: String? = null,
    val paymentMethod: String? = null,
    val amountCents: Int? = null,
    val note: String? = null,
    val paidAt: String? = null,
    val rewardStatus: String = "pending",
    val eventsSummary: List<String> = emptyList(),
)

internal sealed interface NativeReferralsUiState {
    data object Hidden : NativeReferralsUiState
    data object Loading : NativeReferralsUiState
    data class Failed(val message: String) : NativeReferralsUiState
    data class Loaded(
        val invites: List<NativeReferral>,
        val error: String? = null,
        val successMessage: String? = null,
        val pendingAction: String? = null,
    ) : NativeReferralsUiState
}

/**
 * Admin referral list & lifecycle actions (referrals.adminList, confirmSubscriptionManual,
 * cancelManualSubscription, setRewardStatus). Tenant and creator scoping stay server-side;
 * the app never widens the query and never invents invites.
 */
internal class NativeReferralsViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeReferralsUiState>(NativeReferralsUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeReferralsUiState.Hidden
    }

    fun refresh() {
        val mgr = manager ?: run {
            mutableState.value = NativeReferralsUiState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = mutableState.value as? NativeReferralsUiState.Loaded
        mutableState.value = previous?.copy(error = null) ?: NativeReferralsUiState.Loading
        viewModelScope.launch {
            try {
                val invites = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    (client.query("referrals.adminList") as? JSONArray)?.objects().orEmpty().map(::parseInvite)
                }
                if (request == generation) mutableState.value = NativeReferralsUiState.Loaded(invites, successMessage = previous?.successMessage)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(error = message, pendingAction = null) ?: NativeReferralsUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    fun confirmManual(inviteId: Long, paymentMethod: String, amountCents: Int?, note: String?) =
        mutate("confirm", "Assinatura confirmada manualmente.") { client ->
            val input = JSONObject().put("inviteId", inviteId).put("paymentMethod", paymentMethod)
            if (amountCents != null && amountCents >= 0) input.put("amountCents", amountCents)
            if (!note.isNullOrBlank()) input.put("note", note.trim())
            client.mutation("referrals.confirmSubscriptionManual", input)
        }

    fun cancelManual(inviteId: Long, reason: String?) =
        mutate("cancel", "Confirmação manual cancelada.") { client ->
            val input = JSONObject().put("inviteId", inviteId)
            if (!reason.isNullOrBlank()) input.put("reason", reason.trim())
            client.mutation("referrals.cancelManualSubscription", input)
        }

    fun setRewardStatus(inviteId: Long, status: String, note: String? = null) =
        mutate("reward", if (status == "delivered") "Recompensa marcada como entregue." else "Recompensa marcada como pendente.") { client ->
            val input = JSONObject().put("inviteId", inviteId).put("status", status)
            if (!note.isNullOrBlank()) input.put("note", note.trim())
            client.mutation("referrals.setRewardStatus", input)
        }

    private fun mutate(action: String, successMsg: String, operation: (TrpcClient) -> Any?) {
        val mgr = manager ?: run {
            mutableState.value = NativeReferralsUiState.Failed("Servidor não configurado.")
            return
        }
        val previous = mutableState.value as? NativeReferralsUiState.Loaded ?: return
        if (busy) return
        busy = true
        val request = ++generation
        mutableState.value = previous.copy(pendingAction = action, error = null, successMessage = null)
        viewModelScope.launch {
            try {
                val invites = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    operation(client)
                    (client.query("referrals.adminList") as? JSONArray)?.objects().orEmpty().map(::parseInvite)
                }
                if (request == generation) {
                    mutableState.value = NativeReferralsUiState.Loaded(invites, successMessage = successMsg)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    mutableState.value = previous.copy(error = friendlyMessage(error), pendingAction = null)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso às indicações."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível concluir a operação."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível carregar as indicações."
    }

    private fun parseInvite(row: JSONObject): NativeReferral {
        val invited = row.optJSONObject("invitedUser")
        val subscription = row.optJSONObject("subscription")
        val events = row.optJSONArray("events")?.objects().orEmpty().map { ev ->
            val type = when (ev.stringOrNull("eventType")) {
                "confirmed_manual" -> "Assinatura confirmada"
                "canceled_manual" -> "Confirmação cancelada"
                "reward_delivered" -> "Recompensa entregue"
                "reward_pending" -> "Recompensa pendente"
                else -> ev.stringOrNull("eventType") ?: "Evento"
            }
            val at = ev.stringOrNull("createdAt")?.take(16)?.replace("T", " ") ?: ""
            if (at.isNotBlank()) "$type ($at)" else type
        }
        return NativeReferral(
            id = row.optLong("id"),
            status = row.stringOrNull("status") ?: "pending",
            recipientName = row.stringOrNull("recipientName"),
            recipientEmail = row.stringOrNull("recipientEmail"),
            invitedName = invited?.stringOrNull("name") ?: invited?.stringOrNull("openId"),
            createdAt = row.stringOrNull("createdAt"),
            acceptedAt = row.stringOrNull("acceptedAt"),
            expiresAt = row.stringOrNull("expiresAt"),
            subscriptionConfirmed = subscription?.optBoolean("confirmed", false) == true,
            inviterName = row.stringOrNull("inviterName"),
            inviterOpenId = row.stringOrNull("inviterOpenId"),
            invitedUserId = invited?.optLong("id")?.takeIf { it > 0 } ?: row.optLong("invitedUserId").takeIf { it > 0 },
            invitedOpenId = invited?.stringOrNull("openId"),
            subscriptionSource = subscription?.stringOrNull("source"),
            paymentMethod = subscription?.stringOrNull("paymentMethod"),
            amountCents = subscription?.takeIf { it.has("amountCents") && !it.isNull("amountCents") }?.optInt("amountCents"),
            note = subscription?.stringOrNull("note"),
            paidAt = subscription?.stringOrNull("paidAt"),
            rewardStatus = subscription?.stringOrNull("rewardStatus") ?: "pending",
            eventsSummary = events,
        )
    }
}

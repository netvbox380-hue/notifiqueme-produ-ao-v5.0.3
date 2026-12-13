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
)

internal sealed interface NativeReferralsUiState {
    data object Hidden : NativeReferralsUiState
    data object Loading : NativeReferralsUiState
    data class Failed(val message: String) : NativeReferralsUiState
    data class Loaded(val invites: List<NativeReferral>, val error: String? = null) : NativeReferralsUiState
}

/**
 * Admin referral list (referrals.adminList). Tenant and creator scoping stay server-side;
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
        mutableState.value = previous ?: NativeReferralsUiState.Loading
        viewModelScope.launch {
            try {
                val invites = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    (client.query("referrals.adminList") as? JSONArray)?.objects().orEmpty().map(::parseInvite)
                }
                if (request == generation) mutableState.value = NativeReferralsUiState.Loaded(invites)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = when (error) {
                        is TrpcException -> when {
                            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
                            error.isForbidden -> "Seu perfil não tem acesso às indicações."
                            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
                            else -> error.message ?: "Não foi possível carregar as indicações."
                        }
                        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
                        else -> "Não foi possível carregar as indicações."
                    }
                    mutableState.value = previous?.copy(error = message) ?: NativeReferralsUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    private fun parseInvite(row: JSONObject): NativeReferral {
        val invited = row.optJSONObject("invitedUser")
        val subscription = row.optJSONObject("subscription")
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
        )
    }
}

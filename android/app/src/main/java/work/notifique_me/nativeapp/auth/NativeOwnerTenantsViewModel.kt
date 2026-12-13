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
import work.notifique_me.nativeapp.NativeOwnerTenant
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException

internal sealed interface NativeOwnerTenantsState {
    data object Hidden : NativeOwnerTenantsState
    data object Loading : NativeOwnerTenantsState
    data class Loaded(val tenants: List<NativeOwnerTenant>) : NativeOwnerTenantsState
    data class Failed(val message: String) : NativeOwnerTenantsState
}

/**
 * Owner tenant selector of the PWA (`Notifications.tsx` / `Schedule.tsx` call
 * `superadmin.listTenants` and pass the chosen `tenantId` to every procedure).
 * Only the owner profile can read this list; the server enforces `ownerProcedure`.
 */
internal class NativeOwnerTenantsViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeOwnerTenantsState>(NativeOwnerTenantsState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeOwnerTenantsState.Hidden
    }

    fun refresh() {
        val mgr = manager ?: run {
            mutableState.value = NativeOwnerTenantsState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeOwnerTenantsState.Loaded)?.tenants
        mutableState.value = if (previous == null) NativeOwnerTenantsState.Loading else NativeOwnerTenantsState.Loaded(previous)
        viewModelScope.launch {
            try {
                val tenants = withContext(Dispatchers.IO) {
                    val result = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)).query("superadmin.listTenants")
                    val array = when (result) {
                        is JSONArray -> result
                        is JSONObject -> result.optJSONArray("data") ?: JSONArray()
                        else -> JSONArray()
                    }
                    array.objects().mapNotNull { row ->
                        val id = row.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
                        NativeOwnerTenant(id, row.stringOrNull("name") ?: "Cliente #$id")
                    }
                }
                if (request == generation) mutableState.value = NativeOwnerTenantsState.Loaded(tenants)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = when (error) {
                        is TrpcException -> when {
                            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
                            error.isForbidden -> "Seu perfil não tem acesso à lista de clientes."
                            else -> error.message ?: "Não foi possível carregar os clientes."
                        }
                        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
                        else -> "Não foi possível carregar os clientes com segurança."
                    }
                    mutableState.value = previous?.let { NativeOwnerTenantsState.Loaded(it) }
                        ?: NativeOwnerTenantsState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }
}

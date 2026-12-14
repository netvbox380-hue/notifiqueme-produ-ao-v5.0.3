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

internal data class NativeSecurityDevice(
    val id: Long,
    val deviceName: String?,
    val userAgent: String?,
    val lastSeenAt: String?,
)

internal data class NativeSecurityEvent(
    val id: Long,
    val eventType: String,
    val createdAt: String?,
)

internal data class NativeSecurityData(
    val devices: List<NativeSecurityDevice> = emptyList(),
    val events: List<NativeSecurityEvent> = emptyList(),
    /** Chave efêmera: nunca persistida, logada ou enviada à área de transferência. */
    val generatedKey: String? = null,
    val pendingAction: String? = null,
    val error: String? = null,
)

internal sealed interface NativeSecurityUiState {
    data object Loading : NativeSecurityUiState
    data class Loaded(val data: NativeSecurityData) : NativeSecurityUiState
    data class Failed(val message: String) : NativeSecurityUiState
}

internal class NativeSecurityViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeSecurityUiState>(NativeSecurityUiState.Loading)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    // Do not call refresh() in init: MainActivity triggers refresh() only when an
    // authorized profile (admin/owner/reseller) is authenticated.

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeSecurityUiState.Loading
    }

    fun refresh() {
        val mgr = manager ?: run {
            mutableState.value = NativeSecurityUiState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeSecurityUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeSecurityUiState.Loading
        else NativeSecurityUiState.Loaded(previous.copy(error = null, pendingAction = "refresh"))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    loadData(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)), previous?.generatedKey)
                }
                if (request == generation) mutableState.value = NativeSecurityUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    mutableState.value = previous?.let {
                        NativeSecurityUiState.Loaded(it.copy(error = friendlyMessage(error), pendingAction = null))
                    } ?: NativeSecurityUiState.Failed(friendlyMessage(error))
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    fun revokeDevice(id: Long) = mutate("revokeDevice") { client ->
        client.mutation("security.revokeDevice", JSONObject().put("id", id))
    }

    fun revokeAllDevices() = mutate("revokeAllDevices") { client ->
        client.mutation("security.revokeAllDevices")
    }

    fun regenerateKey(revokeDevices: Boolean) = mutate("regenerateKey") { client ->
        val response = client.mutation(
            "security.regenerateKey",
            JSONObject().put("revokeDevices", revokeDevices),
        ) as? JSONObject ?: error("Resposta inválida ao regenerar a chave.")
        val key = response.stringOrNull("authorizationKey")
            ?: error("O servidor não retornou a chave de autorização.")
        val current = (mutableState.value as? NativeSecurityUiState.Loaded)?.data ?: NativeSecurityData()
        // A chave permanece somente no StateFlow em memória; não é logada nem persistida.
        mutableState.value = NativeSecurityUiState.Loaded(
            current.copy(generatedKey = key, pendingAction = null, error = null),
        )
    }

    fun hideGeneratedKey() {
        val current = (mutableState.value as? NativeSecurityUiState.Loaded)?.data ?: return
        mutableState.value = NativeSecurityUiState.Loaded(current.copy(generatedKey = null))
    }

    private fun loadData(client: TrpcClient, generatedKey: String?): NativeSecurityData {
        val devices = (client.query("security.devices") as? JSONArray)
            ?.objects().orEmpty().map(::parseDevice)
        val events = (client.query("security.events") as? JSONArray)
            ?.objects().orEmpty().map(::parseEvent)
        return NativeSecurityData(devices = devices, events = events, generatedKey = generatedKey)
    }

    private fun parseDevice(row: JSONObject) = NativeSecurityDevice(
        id = row.optLong("id"),
        deviceName = row.stringOrNull("deviceName"),
        userAgent = row.stringOrNull("userAgent"),
        lastSeenAt = row.stringOrNull("lastSeenAt"),
    )

    private fun parseEvent(row: JSONObject) = NativeSecurityEvent(
        id = row.optLong("id"),
        eventType = row.stringOrNull("eventType") ?: "evento",
        createdAt = row.stringOrNull("createdAt"),
    )

    private fun mutate(action: String, request: (TrpcClient) -> Any?) {
        val mgr = manager ?: run { setError("Servidor não configurado."); return }
        if (busy) return
        busy = true
        val requestGeneration = generation
        val current = (mutableState.value as? NativeSecurityUiState.Loaded)?.data
        if (current != null) mutableState.value = NativeSecurityUiState.Loaded(current.copy(pendingAction = action, error = null))
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { request(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }
                if (requestGeneration == generation) {
                    busy = false
                    refresh()
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                busy = false
                if (requestGeneration == generation) setError(friendlyMessage(error))
            }
        }
    }

    private fun setError(message: String) {
        val current = (mutableState.value as? NativeSecurityUiState.Loaded)?.data
        mutableState.value = current?.let {
            NativeSecurityUiState.Loaded(it.copy(pendingAction = null, error = message))
        } ?: NativeSecurityUiState.Failed(message)
    }

    private fun friendlyMessage(error: Exception) = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso à Segurança."
            else -> error.message ?: "Não foi possível concluir a operação de segurança."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível concluir a operação de segurança."
    }
}

package work.notifique_me.nativeapp.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException

internal data class NativeLog(
    val id: Long,
    val tenantId: Long,
    val createdByAdminId: Long,
    val userId: Long?,
    val action: String,
    val entityType: String?,
    val entityId: Long?,
    val details: String?,
    val createdAt: String?,
)

internal data class NativeLogsData(
    val logs: List<NativeLog> = emptyList(),
    val total: Int = 0,
    val limit: Int = DEFAULT_LOGS_PAGE_SIZE,
    val offset: Int = 0,
    val error: String? = null,
)

internal sealed interface NativeLogsUiState {
    data object Loading : NativeLogsUiState
    data class Loaded(val data: NativeLogsData) : NativeLogsUiState
    data class Failed(val message: String) : NativeLogsUiState
}

internal const val DEFAULT_LOGS_PAGE_SIZE = 50

/** Independent ADMIN logs front: authorization, tenant isolation and redaction stay server-side. */
internal class NativeLogsViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeLogsUiState>(NativeLogsUiState.Loading)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun refresh() = loadPage((mutableState.value as? NativeLogsUiState.Loaded)?.data?.offset ?: 0)

    fun previous() {
        val data = (mutableState.value as? NativeLogsUiState.Loaded)?.data ?: return
        if (data.offset > 0) loadPage((data.offset - data.limit).coerceAtLeast(0))
    }

    fun next() {
        val data = (mutableState.value as? NativeLogsUiState.Loaded)?.data ?: return
        if (data.offset + data.logs.size < data.total) loadPage(data.offset + data.limit)
    }

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeLogsUiState.Loading
    }

    private fun loadPage(offset: Int) {
        val mgr = manager ?: run {
            mutableState.value = NativeLogsUiState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeLogsUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeLogsUiState.Loading
        else NativeLogsUiState.Loaded(previous.copy(error = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query(
                        "tenant.listLogs",
                        JSONObject().put("limit", DEFAULT_LOGS_PAGE_SIZE).put("offset", offset.coerceAtLeast(0)),
                    ) as? JSONObject ?: error("Resposta inválida de logs.")
                    val rows = result.optJSONArray("data")?.objects().orEmpty().map(::parseLog)
                    NativeLogsData(rows, result.optInt("total", rows.size), DEFAULT_LOGS_PAGE_SIZE, offset.coerceAtLeast(0))
                }
                if (request == generation) mutableState.value = NativeLogsUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.let { NativeLogsUiState.Loaded(it.copy(error = message)) }
                        ?: NativeLogsUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    private fun parseLog(row: JSONObject) = NativeLog(
        id = row.optLong("id"),
        tenantId = row.optLong("tenantId"),
        createdByAdminId = row.optLong("createdByAdminId"),
        userId = row.longOrNull("userId"),
        action = row.optString("action").ifBlank { "Ação não informada" },
        entityType = row.stringOrNull("entityType"),
        entityId = row.longOrNull("entityId"),
        details = row.stringOrNull("details"),
        createdAt = row.stringOrNull("createdAt"),
    )

    private fun JSONObject.longOrNull(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key).takeIf { it > 0 }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso aos logs administrativos."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível consultar os logs."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão expirou. Entre novamente."
            403 -> "Seu perfil não tem acesso aos logs administrativos."
            else -> "Não foi possível consultar os logs."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível consultar os logs."
    }
}

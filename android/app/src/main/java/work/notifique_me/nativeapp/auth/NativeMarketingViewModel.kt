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

internal data class NativeMarketingTemplate(
    val id: Long,
    val title: String,
    val body: String,
    val scope: String,
    val segment: String,
    val category: String?,
)

internal data class NativeFeedbackPreset(
    val key: String,
    val label: String,
    val emoji: String,
)

internal data class NativeMarketingData(
    val templates: List<NativeMarketingTemplate> = emptyList(),
    val segments: List<String> = listOf("generic"),
    val feedbackSegment: String = "generic",
    val feedback: List<NativeFeedbackPreset> = emptyList(),
    val error: String? = null,
    val pendingAction: String? = null,
    val successMessage: String? = null,
)

internal sealed interface NativeMarketingUiState {
    data object Hidden : NativeMarketingUiState
    data object Loading : NativeMarketingUiState
    data class Loaded(val data: NativeMarketingData) : NativeMarketingUiState
    data class Failed(val message: String) : NativeMarketingUiState
}

/**
 * Marketing ADMIN nativo. O backend continua decidindo plano, tenant, role e escopo;
 * o cliente apenas chama as procedures registradas e representa seus estados.
 */
internal class NativeMarketingViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeMarketingUiState>(NativeMarketingUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeMarketingUiState.Hidden
    }

    fun refresh() {
        val mgr = manager ?: run { mutableState.value = NativeMarketingUiState.Failed("Servidor não configurado."); return }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeMarketingUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeMarketingUiState.Loading else NativeMarketingUiState.Loaded(previous.copy(error = null, successMessage = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    load(client, previous?.feedbackSegment ?: "generic")
                }
                if (request == generation) mutableState.value = NativeMarketingUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.let { NativeMarketingUiState.Loaded(it.copy(error = message, pendingAction = null)) }
                        ?: NativeMarketingUiState.Failed(message)
                }
            } finally { if (request == generation) busy = false }
        }
    }

    fun selectFeedbackSegment(segment: String) {
        val current = (mutableState.value as? NativeMarketingUiState.Loaded)?.data ?: return
        if (current.feedbackSegment == segment || busy) return
        val mgr = manager ?: return
        busy = true
        val request = ++generation
        mutableState.value = NativeMarketingUiState.Loaded(current.copy(feedbackSegment = segment, error = null, pendingAction = "feedback"))
        viewModelScope.launch {
            try {
                val feedback = withContext(Dispatchers.IO) {
                    parseFeedback(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)).query("marketing.feedbackPresets", JSONObject().put("segment", segment)))
                }
                if (request == generation) mutableState.value = NativeMarketingUiState.Loaded(current.copy(feedbackSegment = segment, feedback = feedback))
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) { if (request == generation) setError(friendlyMessage(error)) }
            finally { if (request == generation) busy = false }
        }
    }

    fun createTemplate(scope: String, segment: String, category: String?, title: String, body: String) = mutate("create") { client ->
        client.mutation("marketing.create", JSONObject()
            .put("scope", scope).put("segment", segment).putOptional("category", category)
            .put("title", title).put("body", body))
    }

    fun duplicateTemplate(id: Long) = mutate("duplicate") { client -> client.mutation("marketing.duplicatePersonal", JSONObject().put("id", id)) }
    fun removeTemplate(id: Long) = mutate("remove") { client -> client.mutation("marketing.remove", JSONObject().put("id", id)) }

    fun saveFeedback(options: List<NativeFeedbackPreset>) = mutate("feedback") { client ->
        val current = (mutableState.value as? NativeMarketingUiState.Loaded)?.data ?: return@mutate null
        val array = JSONArray().apply { options.forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("emoji", it.emoji)) } }
        client.mutation("marketing.saveFeedbackPresets", JSONObject()
            .put("segment", current.feedbackSegment).put("options", array))
    }

    private fun load(client: TrpcClient, feedbackSegment: String): NativeMarketingData {
        val templates = parseTemplates(client.query("marketing.list"))
        val segments = parseStrings(client.query("marketing.segmentsCatalog")).ifEmpty { listOf("generic") }
        val feedback = parseFeedback(client.query("marketing.feedbackPresets", JSONObject().put("segment", feedbackSegment)))
        return NativeMarketingData(templates = templates, segments = segments, feedbackSegment = feedbackSegment, feedback = feedback)
    }

    private fun mutate(action: String, operation: (TrpcClient) -> Any?) {
        val mgr = manager ?: run { setError("Servidor não configurado."); return }
        val current = (mutableState.value as? NativeMarketingUiState.Loaded)?.data ?: return
        if (busy) return
        busy = true
        val request = ++generation
        mutableState.value = NativeMarketingUiState.Loaded(current.copy(error = null, successMessage = null, pendingAction = action))
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { operation(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }
                if (request == generation) {
                    val refreshed = withContext(Dispatchers.IO) { load(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)), current.feedbackSegment) }
                    mutableState.value = NativeMarketingUiState.Loaded(refreshed.copy(successMessage = when (action) {
                        "create" -> "Modelo salvo."
                        "duplicate" -> "Cópia criada em Meus modelos."
                        "remove" -> "Modelo removido."
                        else -> "Reações atualizadas."
                    }))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) { if (request == generation) setError(friendlyMessage(error)) }
            finally { if (request == generation) busy = false }
        }
    }

    private fun setError(message: String) {
        val current = (mutableState.value as? NativeMarketingUiState.Loaded)?.data
        mutableState.value = current?.let { NativeMarketingUiState.Loaded(it.copy(error = message, pendingAction = null)) }
            ?: NativeMarketingUiState.Failed(message)
    }

    private fun parseTemplates(value: Any?): List<NativeMarketingTemplate> = array(value).objects().mapNotNull { json ->
        val id = json.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
        NativeMarketingTemplate(id, json.optString("title", "Modelo sem título"), json.optString("body"), json.optString("scope", "personal"), json.optString("segment", "generic"), json.stringOrNull("category"))
    }

    private fun parseFeedback(value: Any?): List<NativeFeedbackPreset> = array(value).objects().mapNotNull { json ->
        val key = json.optString("key").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        NativeFeedbackPreset(key, json.optString("label", key), json.optString("emoji", "💬"))
    }

    private fun parseStrings(value: Any?): List<String> = when (value) {
        is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
        else -> emptyList()
    }

    private fun array(value: Any?): JSONArray = when (value) {
        is JSONArray -> value
        is JSONObject -> value.optJSONArray("data") ?: JSONArray()
        else -> JSONArray()
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when { error.isUnauthorized -> "Sua sessão expirou. Entre novamente."; error.isForbidden -> "Seu perfil ou plano não permite esta operação."; error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."; else -> error.message ?: "Não foi possível concluir a operação." }
        is NativeAuthException -> when (error.httpStatus) { 401 -> "Sua sessão expirou. Entre novamente."; 403 -> "Seu perfil não tem acesso a esta área."; 429 -> "Muitas consultas. Aguarde e tente novamente."; else -> "Não foi possível consultar o Marketing." }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível concluir a operação com segurança."
    }

    private fun JSONObject.putOptional(key: String, value: String?): JSONObject = apply { if (value.isNullOrBlank()) put(key, JSONObject.NULL) else put(key, value) }
}

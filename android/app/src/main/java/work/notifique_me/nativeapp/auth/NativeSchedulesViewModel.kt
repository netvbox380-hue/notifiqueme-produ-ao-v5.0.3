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
import work.notifique_me.nativeapp.api.TrpcSuperJsonInput
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

internal data class NativeSchedule(
    val id: Long,
    val title: String,
    val content: String,
    val priority: String,
    val targetType: String,
    val targetIds: List<Long>,
    val scheduledFor: String?,
    val recurrence: String,
    val isActive: Boolean,
    val lastRunAt: String?,
    val lastRunStatus: String?,
    val lastRunMessage: String?,
    val lastTargetCount: Int?,
    val lastSuccessCount: Int?,
    val lastFailureCount: Int?,
    val feedbackSegment: String?,
)

internal data class NativeScheduleTarget(val id: Long, val name: String, val detail: String?)
internal data class NativeScheduleTimelineItem(val type: String, val at: String?, val title: String, val description: String?)

internal fun nativeScheduleInstant(value: String): String {
    try { return DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.parse(value.trim()).atZone(ZoneId.systemDefault()).toInstant()) }
    catch (_: DateTimeParseException) { throw IllegalArgumentException("Informe uma data e hora válidas (AAAA-MM-DDTHH:MM).") }
}

/** Converts an ISO-8601 UTC timestamp from the server into local `yyyy-MM-dd'T'HH:mm` for editing. */
internal fun nativeScheduleLocalInput(rawIso: String?): String {
    if (rawIso.isNullOrBlank()) return ""
    return runCatching {
        val instant = runCatching { java.time.OffsetDateTime.parse(rawIso).toInstant() }
            .recoverCatching { java.time.Instant.parse(rawIso) }
            .getOrThrow()
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm").format(instant.atZone(ZoneId.systemDefault()))
    }.getOrElse { rawIso.take(16) }
}

internal fun nativeScheduleDisplayDate(rawIso: String?): String {
    if (rawIso.isNullOrBlank()) return "Data não informada"
    return runCatching {
        val instant = runCatching { java.time.OffsetDateTime.parse(rawIso).toInstant() }
            .recoverCatching { java.time.Instant.parse(rawIso) }
            .getOrThrow()
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").format(instant.atZone(ZoneId.systemDefault()))
    }.getOrElse { rawIso }
}

internal data class NativeSchedulesData(
    val schedules: List<NativeSchedule> = emptyList(),
    val total: Int = 0,
    val users: List<NativeScheduleTarget> = emptyList(),
    val groups: List<NativeScheduleTarget> = emptyList(),
    val feedbackSegments: List<String> = listOf("generic"),
    val selectedTimelineId: Long? = null,
    val timeline: List<NativeScheduleTimelineItem> = emptyList(),
    val pendingAction: String? = null,
    val error: String? = null,
    val successMessage: String? = null,
    val templates: List<NativeAdminTemplate> = emptyList(),
)

internal sealed interface NativeSchedulesUiState {
    data object Hidden : NativeSchedulesUiState
    data object Loading : NativeSchedulesUiState
    data class Failed(val message: String) : NativeSchedulesUiState
    data class Loaded(val data: NativeSchedulesData) : NativeSchedulesUiState
}

internal class NativeSchedulesViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeSchedulesUiState>(NativeSchedulesUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0
    /** Owner-only tenant filter, mirroring the PWA `ownerTenantId`. */
    private var tenantFilter: Long? = null

    fun clear() { generation++; busy = false; tenantFilter = null; mutableState.value = NativeSchedulesUiState.Hidden }
    fun refresh(ownerTenantId: Long? = tenantFilter) {
        val tenantChanged = ownerTenantId != tenantFilter
        tenantFilter = ownerTenantId
        val mgr = manager ?: run { mutableState.value = NativeSchedulesUiState.Failed("Servidor não configurado."); return }
        if (tenantChanged) {
            generation++
            busy = false
            mutableState.value = NativeSchedulesUiState.Loading
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = if (tenantChanged) null else (mutableState.value as? NativeSchedulesUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeSchedulesUiState.Loading else NativeSchedulesUiState.Loaded(previous.copy(error = null, successMessage = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { loadData(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)), previous) }
                if (request == generation) mutableState.value = NativeSchedulesUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel
            } catch (error: Exception) {
                if (request == generation) mutableState.value = previous?.let { NativeSchedulesUiState.Loaded(it.copy(error = friendlyMessage(error))) }
                    ?: NativeSchedulesUiState.Failed(friendlyMessage(error))
            } finally { if (request == generation) busy = false }
        }
    }

    fun create(title: String, content: String, priority: String, targetType: String, targetIds: Set<Long>, recurrence: String, scheduledFor: String, feedbackSegment: String?) = mutate("create") { client ->
        client.mutation("schedules.create", withTenant(scheduleInput(title, content, priority, targetType, targetIds, recurrence, scheduledFor, feedbackSegment)))
    }
    fun update(id: Long, title: String, content: String, priority: String, targetType: String, targetIds: Set<Long>, recurrence: String, scheduledFor: String, feedbackSegment: String?, isActive: Boolean? = null) = mutate("update") { client ->
        val input = scheduleInput(title, content, priority, targetType, targetIds, recurrence, scheduledFor, feedbackSegment).json as JSONObject
        input.put("id", id)
        tenantFilter?.let { input.put("tenantId", it) }
        isActive?.let { input.put("isActive", it) }
        val meta = JSONObject().put("values", JSONObject().put("scheduledFor", JSONArray().put("Date")))
        client.mutation("schedules.update", TrpcSuperJsonInput(input, meta))
    }
    fun toggle(id: Long, active: Boolean) = mutate("toggle") { client ->
        val input = JSONObject().put("id", id).put("isActive", active)
        tenantFilter?.let { tenant -> input.put("tenantId", tenant) }
        client.mutation("schedules.toggle", input)
    }
    fun delete(id: Long) = mutate("delete") { client ->
        val input = JSONObject().put("id", id)
        tenantFilter?.let { tenant -> input.put("tenantId", tenant) }
        client.mutation("schedules.delete", input)
    }
    fun openTimeline(id: Long) {
        val current = (mutableState.value as? NativeSchedulesUiState.Loaded)?.data ?: return
        mutableState.value = NativeSchedulesUiState.Loaded(current.copy(selectedTimelineId = id, timeline = emptyList(), error = null))
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val input = JSONObject().put("id", id)
                    tenantFilter?.let { input.put("tenantId", it) }
                    TrpcClient(apiOrigin, ManagedTrpcSessions(mgr)).query("schedules.timeline", input) as? JSONObject ?: error("Resposta inválida da timeline.")
                }
                val items = result.optJSONArray("items")?.objects().orEmpty().map { row -> NativeScheduleTimelineItem(row.optString("type"), row.stringOrNull("at"), row.optString("title"), row.stringOrNull("description")) }
                val latest = mutableState.value as? NativeSchedulesUiState.Loaded
                if (request == generation && latest?.data?.selectedTimelineId == id) mutableState.value = NativeSchedulesUiState.Loaded(latest.data.copy(timeline = items, error = null))
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel
            } catch (error: Exception) { setError(friendlyMessage(error)) }
        }
    }
    fun closeTimeline() { (mutableState.value as? NativeSchedulesUiState.Loaded)?.let { mutableState.value = NativeSchedulesUiState.Loaded(it.data.copy(selectedTimelineId = null, timeline = emptyList())) } }

    private fun scheduleInput(title: String, content: String, priority: String, targetType: String, targetIds: Set<Long>, recurrence: String, scheduledFor: String, feedbackSegment: String?): TrpcSuperJsonInput {
        val instant = nativeScheduleInstant(scheduledFor)
        val json = JSONObject().put("title", title).put("content", content).put("priority", priority).put("targetType", targetType)
            .put("targetIds", JSONArray().apply { targetIds.forEach { put(it) } }).put("recurrence", recurrence).put("scheduledFor", instant)
        feedbackSegment?.takeIf { it.isNotBlank() }?.let { json.put("feedbackSegment", it) }
        return TrpcSuperJsonInput(json, JSONObject().put("values", JSONObject().put("scheduledFor", JSONArray().put("Date"))))
    }

    private fun withTenant(input: TrpcSuperJsonInput): TrpcSuperJsonInput {
        val json = input.json as? JSONObject ?: return input
        tenantFilter?.let { tenant -> json.put("tenantId", tenant) }
        return input
    }

    private fun loadData(client: TrpcClient, previous: NativeSchedulesData?): NativeSchedulesData {
        val listInput = JSONObject().put("limit", 200)
        tenantFilter?.let { listInput.put("tenantId", it) }
        val result = client.query("schedules.list", listInput) as? JSONObject ?: error("Resposta inválida de agendamentos.")
        val schedules = result.optJSONArray("data")?.objects().orEmpty().map(::parseSchedule)
        val tenant = tenantFilter
        val usersRaw: JSONArray? = if (tenant != null) {
            val admins = client.query("superadmin.listAdmins")
            when (admins) {
                is JSONArray -> JSONArray().apply {
                    admins.objects().filter { it.optLong("tenantId") == tenant }.forEach { put(it) }
                }
                else -> JSONArray()
            }
        } else {
            client.query("tenant.listMyUsers") as? JSONArray
        }
        val users = usersRaw?.objects().orEmpty().map { NativeScheduleTarget(it.optLong("id"), it.stringOrNull("name") ?: it.stringOrNull("openId") ?: "Usuário", it.stringOrNull("email")) }
        val groupsResult = if (tenant != null) {
            client.query("superadmin.listGroupsByTenant", JSONObject().put("tenantId", tenant)) as? JSONObject
        } else {
            client.query("groups.list", JSONObject().put("limit", 200)) as? JSONObject
        }
        val groups = groupsResult?.optJSONArray("data")?.objects().orEmpty().map { NativeScheduleTarget(it.optLong("id"), it.stringOrNull("name") ?: "Grupo", it.stringOrNull("description")) }
        val segments = (client.query("marketing.segmentsCatalog") as? JSONArray)?.let { (0 until it.length()).mapNotNull { i -> it.optString(i).takeIf { s -> s.isNotBlank() && s != "null" } } }.orEmpty().ifEmpty { listOf("generic") }
        val templates = runCatching {
            (client.query("marketing.list") as? JSONArray)?.objects().orEmpty().mapNotNull { json ->
                val id = json.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
                NativeAdminTemplate(
                    id = id,
                    title = json.stringOrNull("title") ?: "Modelo",
                    body = json.stringOrNull("body").orEmpty(),
                    segment = json.stringOrNull("segment") ?: "generic",
                    category = json.stringOrNull("category"),
                    scope = json.stringOrNull("scope") ?: "personal",
                )
            }
        }.getOrDefault(emptyList())
        return NativeSchedulesData(schedules, result.optInt("total", schedules.size), users, groups, segments, previous?.selectedTimelineId, previous?.timeline.orEmpty(), templates = templates)
    }
    private fun parseSchedule(row: JSONObject) = NativeSchedule(row.optLong("id"), row.stringOrNull("title") ?: "Sem título", row.stringOrNull("content").orEmpty(), row.stringOrNull("priority") ?: "normal", row.stringOrNull("targetType") ?: "all", row.optJSONArray("targetIds")?.let { (0 until it.length()).map { i -> it.optLong(i) } }.orEmpty(), row.stringOrNull("scheduledFor"), row.stringOrNull("recurrence") ?: "none", row.optBoolean("isActive"), row.stringOrNull("lastRunAt"), row.stringOrNull("lastRunStatus"), row.stringOrNull("lastRunMessage"), row.optIntOrNull("lastTargetCount"), row.optIntOrNull("lastSuccessCount"), row.optIntOrNull("lastFailureCount"), row.stringOrNull("feedbackSegment"))
    private fun mutate(action: String, request: (TrpcClient) -> Any?) {
        val mgr = manager ?: run { setError("Servidor não configurado."); return }
        if (busy) return
        busy = true; val requestGeneration = generation
        val current = (mutableState.value as? NativeSchedulesUiState.Loaded)?.data
        if (current != null) mutableState.value = NativeSchedulesUiState.Loaded(current.copy(pendingAction = action, error = null, successMessage = null))
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { request(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }; if (requestGeneration == generation) { busy = false; refresh() } }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) { busy = false; if (requestGeneration == generation) setError(friendlyMessage(error)) }
        }
    }
    private fun setError(message: String) { val current = (mutableState.value as? NativeSchedulesUiState.Loaded)?.data; if (current != null) mutableState.value = NativeSchedulesUiState.Loaded(current.copy(pendingAction = null, error = message)) else mutableState.value = NativeSchedulesUiState.Failed(message) }
    private fun friendlyMessage(error: Exception) = when (error) { is TrpcException -> when { error.isUnauthorized -> "Sua sessão expirou. Entre novamente."; error.isForbidden -> "Seu perfil não tem acesso a agendamentos."; else -> error.message ?: "Não foi possível concluir o agendamento." }; is IOException -> "Sem conexão. Verifique a internet e tente novamente."; else -> error.message ?: "Não foi possível concluir o agendamento." }
    private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
}

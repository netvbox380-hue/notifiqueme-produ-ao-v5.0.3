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

internal data class NativeAdminUser(
    val id: Long,
    val name: String,
    val login: String,
    val email: String?,
    val lastSignedIn: String?,
    val groupNames: List<String>,
    val readRate: Int,
    val deliveredCount: Int,
    val readCount: Int,
    val failedCount: Int,
)

internal data class NativeAdminGroup(
    val id: Long,
    val name: String,
    val description: String?,
    val memberCount: Int,
    val readRate: Int,
)

internal data class NativeAdminTemplate(
    val id: Long,
    val title: String,
    val body: String,
    val segment: String,
    val category: String?,
    val scope: String,
)

internal data class NativeAdminUiData(
    val users: List<NativeAdminUser> = emptyList(),
    val groups: List<NativeAdminGroup> = emptyList(),
    val totalGroups: Int = 0,
    val groupedUsers: Int = 0,
    val selectedGroupId: Long? = null,
    val selectedUserId: Long? = null,
    val selectedMemberIds: Set<Long> = emptySet(),
    val pendingAction: String? = null,
    val error: String? = null,
    val templates: List<NativeAdminTemplate> = emptyList(),
    val feedbackSegments: List<String> = listOf("generic"),
)

internal sealed interface NativeAdminUiState {
    data object Hidden : NativeAdminUiState
    data object Loading : NativeAdminUiState
    data class Loaded(val data: NativeAdminUiData) : NativeAdminUiState
    data class Failed(val message: String) : NativeAdminUiState
}

/**
 * Native admin-tenant management. Authorization, tenant isolation and creator ownership remain
 * server-side; this ViewModel only calls the active tRPC procedures and renders their DTOs.
 */
internal class NativeAdminViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeAdminUiState>(NativeAdminUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeAdminUiState.Hidden
    }

    fun refresh() {
        val mgr = manager ?: run {
            mutableState.value = NativeAdminUiState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = (mutableState.value as? NativeAdminUiState.Loaded)?.data
        mutableState.value = if (previous == null) NativeAdminUiState.Loading
        else NativeAdminUiState.Loaded(previous.copy(error = null))
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    loadData(client, previous)
                }
                if (request == generation) mutableState.value = NativeAdminUiState.Loaded(data)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.let { NativeAdminUiState.Loaded(it.copy(error = message)) }
                        ?: NativeAdminUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    fun createUser(name: String, login: String, password: String, email: String?, groupId: Long?) = mutate("create-user") { client ->
        val input = JSONObject().put("name", name).put("loginId", login).put("password", password)
            .putOptional("email", email).putOptionalLong("groupId", groupId)
        client.mutation("tenant.createUser", input)
    }

    fun sendNotification(title: String, content: String, targetType: String, targetIds: Set<Long>, feedbackSegment: String) = mutate("send-notification") { client ->
        val ids = JSONArray().apply { targetIds.forEach { put(it) } }
        client.mutation(
            "notifications.send",
            JSONObject()
                .put("title", title)
                .put("content", content)
                .put("targetType", targetType)
                .put("targetIds", ids)
                .put("feedbackSegment", feedbackSegment)
                .put("audience", "users"),
        )
    }

    fun updateUser(id: Long, name: String, email: String?) = mutate("update-user") { client ->
        val input = JSONObject().put("id", id).put("name", name).putOptional("email", email)
        client.mutation("tenant.updateUser", input)
    }

    fun deleteUser(id: Long) = mutate("delete-user") { client ->
        client.mutation("tenant.deleteUser", JSONObject().put("id", id))
    }

    fun createGroup(name: String, description: String?) = mutate("create-group") { client ->
        val input = JSONObject().put("name", name).putOptional("description", description)
        client.mutation("groups.create", input)
    }

    fun updateGroup(id: Long, name: String, description: String?) = mutate("update-group") { client ->
        val input = JSONObject().put("id", id).put("name", name).putOptional("description", description)
        client.mutation("groups.update", input)
    }

    fun deleteGroup(id: Long) = mutate("delete-group") { client ->
        client.mutation("groups.delete", JSONObject().put("id", id))
    }

    fun loadMembers(groupId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedGroupId = groupId, selectedUserId = null, selectedMemberIds = emptySet(), error = null))
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val memberIds = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query("groups.getMembers", JSONObject().put("groupId", groupId)) as? JSONObject
                    result?.optJSONArray("userIds")?.toLongSet() ?: emptySet()
                }
                val state = mutableState.value as? NativeAdminUiState.Loaded
                if (request == generation && state != null && state.data.selectedGroupId == groupId) {
                    mutableState.value = NativeAdminUiState.Loaded(state.data.copy(selectedMemberIds = memberIds, error = null))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) setError(friendlyMessage(error))
            }
        }
    }

    fun saveMembers(groupId: Long, memberIds: Set<Long>) = mutate("save-members") { client ->
        val ids = JSONArray().apply { memberIds.forEach { put(it) } }
        client.mutation("groups.setMembers", JSONObject().put("groupId", groupId).put("memberUserIds", ids))
    }

    fun loadUserGroups(userId: Long) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedUserId = userId, selectedGroupId = null, selectedMemberIds = emptySet(), error = null))
        val mgr = manager ?: return
        val request = generation
        viewModelScope.launch {
            try {
                val groupIds = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val result = client.query("tenant.getUserGroups", JSONObject().put("id", userId)) as? JSONObject
                    result?.optJSONArray("groupIds")?.toLongSet() ?: emptySet()
                }
                val state = mutableState.value as? NativeAdminUiState.Loaded
                if (request == generation && state != null && state.data.selectedUserId == userId) {
                    mutableState.value = NativeAdminUiState.Loaded(state.data.copy(selectedMemberIds = groupIds, error = null))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) setError(friendlyMessage(error))
            }
        }
    }

    fun saveUserGroups(userId: Long, groupIds: Set<Long>) = mutate("save-user-groups") { client ->
        val ids = JSONArray().apply { groupIds.forEach { put(it) } }
        client.mutation("tenant.setUserGroups", JSONObject().put("userId", userId).put("groupIds", ids))
    }

    fun clearSelection() {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data ?: return
        mutableState.value = NativeAdminUiState.Loaded(current.copy(selectedGroupId = null, selectedUserId = null, selectedMemberIds = emptySet()))
    }

    private fun mutate(action: String, request: suspend (TrpcClient) -> Any?) {
        val mgr = manager ?: run {
            setError("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val requestGeneration = generation
        val previous = (mutableState.value as? NativeAdminUiState.Loaded)?.data
        if (previous != null) mutableState.value = NativeAdminUiState.Loaded(previous.copy(pendingAction = action, error = null))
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
                if (requestGeneration == generation) {
                    val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
                    if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.copy(pendingAction = null, error = friendlyMessage(error)))
                    else mutableState.value = NativeAdminUiState.Failed(friendlyMessage(error))
                }
            }
        }
    }

    private fun loadData(client: TrpcClient, previous: NativeAdminUiData?): NativeAdminUiData {
        val users = (client.query("tenant.listMyUsers") as? JSONArray)?.objects().orEmpty().map(::parseUser)
        val groupsResult = client.query("groups.list", JSONObject().put("limit", 200)) as? JSONObject
        val groups = groupsResult?.optJSONArray("data")?.objects().orEmpty().map(::parseGroup)
        val overview = client.query("groups.overview") as? JSONObject
        val templates = (client.query("marketing.list") as? JSONArray)?.objects().orEmpty().map(::parseTemplate)
        val feedbackSegments = (client.query("marketing.segmentsCatalog") as? JSONArray)?.toStringList().orEmpty().ifEmpty { listOf("generic") }
        return NativeAdminUiData(
            users = users,
            groups = groups,
            templates = templates,
            feedbackSegments = feedbackSegments,
            totalGroups = overview?.optInt("totalGroups", groups.size) ?: groups.size,
            groupedUsers = overview?.optInt("groupedUsers", 0) ?: 0,
            selectedGroupId = previous?.selectedGroupId,
            selectedUserId = previous?.selectedUserId,
            selectedMemberIds = previous?.selectedMemberIds.orEmpty(),
        )
    }

    private fun parseUser(json: JSONObject): NativeAdminUser = NativeAdminUser(
        id = json.optLong("id"),
        name = json.optString("name").ifBlank { "Sem nome" },
        login = json.optString("openId"),
        email = json.stringOrNull("email"),
        lastSignedIn = json.stringOrNull("lastSignedIn"),
        groupNames = json.optJSONArray("groupNames")?.toStringList().orEmpty(),
        readRate = json.optInt("readRate"),
        deliveredCount = json.optInt("deliveredCount"),
        readCount = json.optInt("readCount"),
        failedCount = json.optInt("failedCount"),
    )

    private fun parseGroup(json: JSONObject): NativeAdminGroup = NativeAdminGroup(
        id = json.optLong("id"),
        name = json.optString("name").ifBlank { "Grupo sem nome" },
        description = json.stringOrNull("description"),
        memberCount = json.optInt("memberCount"),
        readRate = json.optInt("readRate"),
    )

    private fun parseTemplate(json: JSONObject): NativeAdminTemplate = NativeAdminTemplate(
        id = json.optLong("id"),
        title = json.optString("title").ifBlank { "Modelo sem título" },
        body = json.optString("body"),
        segment = json.optString("segment").ifBlank { "generic" },
        category = json.stringOrNull("category"),
        scope = json.optString("scope").ifBlank { "personal" },
    )

    private fun setError(message: String) {
        val current = (mutableState.value as? NativeAdminUiState.Loaded)?.data
        if (current != null) mutableState.value = NativeAdminUiState.Loaded(current.copy(error = message, pendingAction = null))
        else mutableState.value = NativeAdminUiState.Failed(message)
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso a esta área."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível concluir a operação."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão expirou. Entre novamente."
            403 -> "Seu perfil não tem acesso a esta área."
            429 -> "Muitas consultas. Aguarde e tente novamente."
            else -> "Não foi possível consultar a gestão."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> error.message ?: "Não foi possível concluir a operação com segurança."
    }

    private fun JSONArray.toStringList(): List<String> = (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }
    private fun JSONArray.toLongSet(): Set<Long> = (0 until length()).map { optLong(it) }.filter { it > 0 }.toSet()
    private fun JSONObject.putOptional(key: String, value: String?): JSONObject = apply { if (value.isNullOrBlank()) put(key, JSONObject.NULL) else put(key, value) }
    private fun JSONObject.putOptionalLong(key: String, value: Long?): JSONObject = apply { if (value != null && value > 0) put(key, value) }
}

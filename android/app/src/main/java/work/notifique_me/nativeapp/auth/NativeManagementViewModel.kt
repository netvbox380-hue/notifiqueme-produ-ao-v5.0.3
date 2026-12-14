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

internal data class NativeManagementRow(
    val id: Long,
    val title: String,
    val detail: String,
    val meta: String? = null,
    val kind: String = "user",
    val tenantId: Long? = null,
    val plan: String? = null,
    val status: String? = null,
    val expiresAt: String? = null,
    val slug: String? = null,
    val brandName: String? = null,
    val brandPrimaryColor: String? = null,
    val supportPhone: String? = null,
    val pixKey: String? = null,
    val mercadoPagoLink: String? = null,
    val email: String? = null,
    val login: String? = null,
)

internal data class NativeManagementSection(
    val title: String,
    val rows: List<NativeManagementRow>,
)

internal data class NativeManagementStats(
    val totalTenants: Long,
    val totalUsers: Long,
    val totalNotifications: Long,
)

internal sealed interface NativeManagementUiState {
    data object Hidden : NativeManagementUiState
    data object Loading : NativeManagementUiState
    data class Loaded(
        val sections: List<NativeManagementSection>,
        val stats: NativeManagementStats,
        val error: String? = null,
    ) : NativeManagementUiState
    data class Failed(val message: String) : NativeManagementUiState
}

/**
 * Read-only first slice of native administration. The backend remains the authority for role,
 * tenant scope and trusted-device checks; this client only renders procedures explicitly allowed
 * for the authenticated profile.
 */
internal class NativeManagementViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }
    private val mutableState = MutableStateFlow<NativeManagementUiState>(NativeManagementUiState.Hidden)
    val state = mutableState.asStateFlow()
    private var busy = false
    private var generation = 0

    fun clear() {
        generation++
        busy = false
        mutableState.value = NativeManagementUiState.Hidden
    }

    fun createTenant(role: String, name: String, slug: String, plan: String, months: Long) = mutate(role, "create-tenant") { client ->
        val input = JSONObject().put("name", name).put("slug", slug).put("plan", plan).put("months", months)
        client.mutation(if (role == "owner") "superadmin.createTenant" else "reseller.createTenant", input)
    }

    fun renewTenant(role: String, tenantId: Long, months: Long) = mutate(role, "renew-tenant") { client ->
        val input = JSONObject().put("tenantId", tenantId).put("months", months)
        client.mutation(if (role == "owner") "tenant.renewSubscription" else "reseller.renewSubscription", input)
    }

    fun deleteTenant(role: String, tenantId: Long) = mutate(role, "delete-tenant") { client ->
        client.mutation(if (role == "owner") "superadmin.deleteTenant" else "reseller.deleteTenant", tenantId)
    }

    fun updateTenant(role: String, tenantId: Long, name: String?, plan: String?, status: String?, brandName: String?, brandPrimaryColor: String?, supportPhone: String?, pixKey: String?, mercadoPagoLink: String?) = mutate(role, "update-tenant") { client ->
        val input = JSONObject().put("id", tenantId).putOptional("name", name).putOptional("plan", plan).putOptional("status", status)
            .putOptional("brandName", brandName).putOptional("brandPrimaryColor", brandPrimaryColor).putOptional("supportPhone", supportPhone)
            .putOptional("pixKey", pixKey).putOptional("mercadoPagoLink", mercadoPagoLink)
        client.mutation(if (role == "owner") "superadmin.updateTenant" else "reseller.updateTenant", input)
    }

    fun uploadLogo(role: String, tenantId: Long, filename: String, mimeType: String, fileData: String) = mutate(role, "upload-logo") { client ->
        val input = JSONObject().put("tenantId", tenantId).put("filename", filename).put("mimeType", mimeType).put("fileData", fileData)
        client.mutation("tenant.uploadLogo", input)
    }

    fun setTenantExpiry(role: String, tenantId: Long, expiresAt: String?) = mutate(role, "set-expiry") { client ->
        val input = JSONObject().put("id", tenantId).put("expiresAt", expiresAt ?: JSONObject.NULL)
        client.mutation(if (role == "owner") "superadmin.setExpiryDate" else "reseller.setExpiryDate", input)
    }

    fun createAdmin(role: String, name: String, tenantId: Long?, loginId: String, password: String, email: String?, targetRole: String = "admin") = mutate(role, "create-admin") { client ->
        val effectiveTargetRole = if (role == "owner" && targetRole in setOf("admin", "reseller")) targetRole else "admin"
        val input = JSONObject().put("name", name)
            .putOptionalLong("tenantId", if (effectiveTargetRole == "reseller") null else tenantId)
            .put("loginId", loginId).put("password", password).putOptional("email", email).put("role", effectiveTargetRole)
        client.mutation(if (role == "owner") "superadmin.createAdmin" else "reseller.createAdmin", input)
    }

    fun reportError(message: String) {
        val current = mutableState.value as? NativeManagementUiState.Loaded
        if (current != null) mutableState.value = current.copy(error = message)
    }

    fun deleteAdmin(role: String, id: Long) = mutate(role, "delete-admin") { client ->
        client.mutation(if (role == "owner") "superadmin.deleteAdmin" else "reseller.deleteAdmin", id)
    }

    fun resetAdminPassword(role: String, id: Long, password: String) = mutate(role, "reset-admin-password") { client ->
        client.mutation(if (role == "owner") "superadmin.resetAdminPassword" else "reseller.resetAdminPassword", JSONObject().put("id", id).put("password", password))
    }

    fun updateAdmin(role: String, id: Long, name: String?, email: String?, tenantId: Long?, targetRole: String?) = mutate(role, "update-admin") { client ->
        val input = JSONObject().put("id", id).putOptional("name", name).putOptional("email", email)
            .putOptionalLong("tenantId", tenantId).putOptional("role", targetRole)
        client.mutation(if (role == "owner") "superadmin.updateAdmin" else "reseller.updateAdmin", input)
    }

    fun refresh(role: String) {
        if (role !in setOf("owner", "reseller")) {
            clear()
            return
        }
        val mgr = manager ?: run {
            mutableState.value = NativeManagementUiState.Failed("Servidor não configurado.")
            return
        }
        if (busy) return
        busy = true
        val request = ++generation
        val previous = mutableState.value as? NativeManagementUiState.Loaded
        mutableState.value = if (previous == null) NativeManagementUiState.Loading else previous.copy(error = null)
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    if (role == "owner") loadOwner(client) else loadReseller(client)
                }
                if (request == generation) mutableState.value = NativeManagementUiState.Loaded(loaded.first, loaded.second)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (request == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(error = message)
                        ?: NativeManagementUiState.Failed(message)
                }
            } finally {
                if (request == generation) busy = false
            }
        }
    }

    private fun loadOwner(client: TrpcClient): Pair<List<NativeManagementSection>, NativeManagementStats> {
        val stats = stats(client.query("superadmin.getStats"))
        val tenants = rows(client.query("superadmin.listTenants"), "tenant")
        val admins = rows(client.query("superadmin.listAdmins"), "admin")
        val users = rows(client.query("superadmin.listAllUsers"), "user")
        return listOf(
            NativeManagementSection("Clientes (tenants)", tenants),
            NativeManagementSection("Administradores", admins),
            NativeManagementSection("Usuários", users),
        ) to stats
    }

    private fun loadReseller(client: TrpcClient): Pair<List<NativeManagementSection>, NativeManagementStats> {
        val stats = stats(client.query("reseller.getStats"))
        val tenants = rows(client.query("reseller.listTenants"), "tenant")
        val admins = rows(client.query("reseller.listAdmins"), "admin")
        return listOf(
            NativeManagementSection("Clientes (tenants)", tenants),
            NativeManagementSection("Administradores dos clientes", admins),
        ) to stats
    }

    private fun stats(value: Any?): NativeManagementStats {
        val json = when (value) {
            is JSONObject -> value.optJSONObject("data") ?: value
            else -> JSONObject()
        }
        return NativeManagementStats(
            totalTenants = json.optLong("totalTenants"),
            totalUsers = json.optLong("totalUsers"),
            totalNotifications = json.optLong("totalNotifications"),
        )
    }

    private fun mutate(role: String, action: String, request: (TrpcClient) -> Any?) {
        val mgr = manager ?: run {
            mutableState.value = NativeManagementUiState.Failed("Servidor não configurado.")
            return
        }
        if (role !in setOf("owner", "reseller") || busy) return
        busy = true
        val requestGeneration = generation
        val previous = mutableState.value as? NativeManagementUiState.Loaded
        if (previous != null) mutableState.value = previous.copy(error = null)
        viewModelScope.launch {
            var refreshStarted = false
            try {
                withContext(Dispatchers.IO) { request(TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))) }
                if (requestGeneration == generation) {
                    busy = false
                    refreshStarted = true
                    refresh(role)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (requestGeneration == generation) {
                    val message = friendlyMessage(error)
                    mutableState.value = previous?.copy(error = "$action: $message")
                        ?: NativeManagementUiState.Failed(message)
                }
            } finally {
                if (requestGeneration == generation && !refreshStarted) busy = false
            }
        }
    }

    private fun rows(value: Any?, kind: String): List<NativeManagementRow> {
        val array = when (value) {
            is JSONArray -> value
            is JSONObject -> value.optJSONArray("data") ?: JSONArray()
            else -> JSONArray()
        }
        return array.objects().mapNotNull { json ->
            val id = json.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            when (kind) {
                "tenant" -> NativeManagementRow(
                    id = id,
                    title = json.stringOrNull("name") ?: "Cliente sem nome",
                    detail = "Slug: ${json.stringOrNull("slug") ?: "—"}",
                    meta = "Plano: ${json.stringOrNull("plan") ?: "—"} • Status: ${json.stringOrNull("status") ?: "—"}",
                    kind = "tenant",
                    plan = json.stringOrNull("plan"),
                    status = json.stringOrNull("status"),
                    expiresAt = json.stringOrNull("subscriptionExpiresAt") ?: json.stringOrNull("expiresAt"),
                    slug = json.stringOrNull("slug"),
                    brandName = json.stringOrNull("brandName"),
                    brandPrimaryColor = json.stringOrNull("brandPrimaryColor"),
                    supportPhone = json.stringOrNull("supportPhone"),
                    pixKey = json.stringOrNull("pixKey"),
                    mercadoPagoLink = json.stringOrNull("mercadoPagoLink"),
                )
                else -> NativeManagementRow(
                    id = id,
                    title = json.stringOrNull("name") ?: json.stringOrNull("openId") ?: "Usuário",
                    detail = json.stringOrNull("email") ?: json.stringOrNull("openId") ?: "Sem e-mail",
                    meta = "Perfil: ${json.stringOrNull("role") ?: "—"} • Tenant: ${json.optLong("tenantId").takeIf { it > 0 } ?: "—"}",
                    kind = json.stringOrNull("role") ?: "user",
                    tenantId = json.optLong("tenantId").takeIf { it > 0 },
                    email = json.stringOrNull("email"),
                    login = json.stringOrNull("openId"),
                )
            }
        }
    }

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> when {
            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
            error.isForbidden -> "Seu perfil não tem acesso a esta área."
            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
            else -> error.message ?: "Não foi possível carregar a gestão."
        }
        is NativeAuthException -> when (error.httpStatus) {
            401 -> "Sua sessão expirou. Entre novamente."
            403 -> "Seu perfil não tem acesso a esta área."
            429 -> "Muitas consultas. Aguarde e tente novamente."
            else -> "Não foi possível consultar a gestão."
        }
        is IOException -> "Sem conexão. Verifique a internet e tente novamente."
        else -> "Não foi possível carregar a gestão com segurança."
    }

    private fun JSONObject.putOptional(key: String, value: String?): JSONObject = apply {
        if (!value.isNullOrBlank()) put(key, value)
    }

    private fun JSONObject.putOptionalLong(key: String, value: Long?): JSONObject = apply {
        if (value != null && value > 0) put(key, value)
    }
}

package work.notifique_me.nativeapp

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Routes reproduced from client/src/App.tsx and client/src/components/DashboardLayout.tsx.
 * The path is kept identical to the PWA so the parity matrix can be verified route by route.
 */
internal enum class NativePage(val route: String) {
    Dashboard("/dashboard"),
    Users("/users"),
    Groups("/groups"),
    Messages("/messages"),
    Conversations("/conversations"),
    Marketing("/marketing"),
    Referrals("/referrals"),
    Schedule("/schedule"),
    History("/history"),
    Logs("/logs"),
    Subscription("/subscription"),
    Security("/security"),
    OwnerArea("/superadmin"),
    Inbox("/my-notifications"),
    ;

    companion object {
        fun fromRoute(route: String): NativePage? = entries.firstOrNull { it.route == route }
    }
}

internal data class NativeNavItem(
    val page: NativePage,
    val label: String,
    val icon: ImageVector,
    val ownerOnly: Boolean = false,
    val badgeCount: Int = 0,
)

/** Subscription data rendered by the PWA shell (brand, plan, gating flags). */
internal data class NativeShellInfo(
    val brandName: String,
    val brandLogoUrl: String? = null,
    val brandPrimaryColor: String? = null,
    val supportPhone: String? = null,
    val plan: String? = null,
    val status: String? = null,
    val daysRemaining: Int? = null,
    val scheduling: Boolean = true,
    val deliveryReports: Boolean = true,
    val isSuperAdmin: Boolean = false,
    val tenantId: Long? = null,
)

internal const val NATIVE_BRAND_FALLBACK = "NOTIFIQUE-ME"

/**
 * Navigation exactly as DashboardLayout.tsx builds it:
 * base items in order, owner appends "Área do Dono", reseller replaces the list.
 */
internal fun nativeNavItems(role: String, info: NativeShellInfo?, unreadInboxCount: Int = 0): List<NativeNavItem> {
    if (role == "user") {
        return listOf(NativeNavItem(NativePage.Inbox, "Minhas notificações", Icons.Outlined.Notifications))
    }
    if (role == "reseller") {
        return listOf(
            NativeNavItem(NativePage.OwnerArea, "Área da Revenda", Icons.Outlined.Shield),
            NativeNavItem(NativePage.Users, "Admins dos Clientes", Icons.Outlined.People),
        )
    }
    val base = buildList {
        add(NativeNavItem(NativePage.Dashboard, "Dashboard", Icons.Outlined.Dashboard))
        if (role == "admin") {
            add(NativeNavItem(NativePage.Inbox, "Avisos", Icons.Outlined.Notifications, badgeCount = unreadInboxCount))
        }
        add(NativeNavItem(NativePage.Users, "Usuários", Icons.Outlined.People))
        add(NativeNavItem(NativePage.Groups, "Grupos", Icons.Outlined.Groups))
        add(NativeNavItem(NativePage.Messages, "Mensagens", Icons.Outlined.Send))
        add(NativeNavItem(NativePage.Conversations, "Conversas", Icons.Outlined.Forum))
        add(NativeNavItem(NativePage.Marketing, "Central de Marketing", Icons.Outlined.Campaign))
        if (role != "owner") add(NativeNavItem(NativePage.Referrals, "Indicações", Icons.Outlined.CardGiftcard))
        // The PWA hides these items when the plan does not include them; unknown
        // subscription data keeps the item so a transient failure never removes access.
        if (info?.scheduling != false) add(NativeNavItem(NativePage.Schedule, "Agendamentos", Icons.Outlined.CalendarMonth))
        if (info?.deliveryReports != false) add(NativeNavItem(NativePage.History, "Histórico", Icons.Outlined.History))
        add(NativeNavItem(NativePage.Logs, "Logs", Icons.Outlined.Description))
        add(NativeNavItem(NativePage.Subscription, "Plano & Cobrança", Icons.Outlined.ShoppingCart))
        add(NativeNavItem(NativePage.Security, "Segurança", Icons.Outlined.Shield))
    }
    return if (role == "owner") {
        base + NativeNavItem(NativePage.OwnerArea, "Área do Dono", Icons.Outlined.AdminPanelSettings, ownerOnly = true)
    } else {
        base
    }
}

/** Landing route after login, identical to Login.tsx (admin with unread inbox is handled in the UI). */
internal fun nativeLandingPage(role: String): NativePage = when (role) {
    "owner", "reseller" -> NativePage.OwnerArea
    "user" -> NativePage.Inbox
    else -> NativePage.Dashboard
}

/** PWA panel label under the brand name in the sidebar. */
internal fun nativePanelLabel(role: String): String = when (role) {
    "owner" -> "Super Admin Panel"
    "reseller" -> "Reseller Panel"
    "admin" -> "Admin Panel"
    else -> "Área do usuário"
}

internal fun nativeRoleBadge(role: String): String = when (role) {
    "owner" -> "OWNER"
    "reseller" -> "REVENDA"
    "admin" -> "ADMIN"
    else -> "USER"
}

/** Removes literal "null"/"undefined" and blanks coming from JSON or empty columns. */
internal fun String?.nativeDisplay(fallback: String = ""): String {
    val value = this?.trim().orEmpty()
    return if (value.isEmpty() || value == "null" || value == "undefined" || value == "NaN") fallback else value
}

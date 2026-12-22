package work.notifique_me.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import work.notifique_me.nativeapp.auth.AuthScreenState

private val SidebarWidth = 256.dp // --sidebar-width: 16rem
private val MobileDrawerWidth = 288.dp // --sidebar-width-mobile: 18rem

/**
 * Application shell reproduced from client/src/components/DashboardLayout.tsx:
 * a fixed 16rem sidebar from the md breakpoint (768dp), and below it a sticky
 * top bar with the drawer trigger, brand, account e-mail and the logout button.
 */
@Composable
internal fun NativePwaFrame(
    user: AuthScreenState.SignedIn?,
    navItems: List<NativeNavItem>,
    selected: NativePage,
    info: NativeShellInfo?,
    onNavigate: (NativePage) -> Unit,
    onLogout: () -> Unit,
    fullscreen: Boolean = false,
    unreadInboxCount: Int = 0,
    onOpenInbox: (() -> Unit)? = null,
    content: @Composable (PwaWindowInfo) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Pwa.Background)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        val window = PwaWindowInfo(maxWidth)
        if (user == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content(window) }
            return@BoxWithConstraints
        }
        if (fullscreen) {
            Box(Modifier.fillMaxSize()) { content(window) }
            return@BoxWithConstraints
        }
        if (window.compact) {
            val drawerState = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            ModalNavigationDrawer(
                drawerState = drawerState,
                scrimColor = Color.Black.copy(alpha = 0.7f),
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = Pwa.Sidebar,
                        drawerShape = PwaRect,
                        modifier = Modifier.width(MobileDrawerWidth),
                    ) {
                        SidebarPanel(
                            user = user,
                            navItems = navItems,
                            selected = selected,
                            info = info,
                            onNavigate = {
                                onNavigate(it)
                                scope.launch { drawerState.close() }
                            },
                            onLogout = onLogout,
                        )
                    }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    MobileTopBar(
                        user = user,
                        info = info,
                        onMenu = { scope.launch { drawerState.open() } },
                        onLogout = onLogout,
                        unreadInboxCount = unreadInboxCount,
                        onOpenInbox = onOpenInbox,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) { content(window) }
                }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                SidebarPanel(
                    user = user,
                    navItems = navItems,
                    selected = selected,
                    info = info,
                    onNavigate = onNavigate,
                    onLogout = onLogout,
                    modifier = Modifier.width(SidebarWidth).fillMaxHeight(),
                )
                Box(Modifier.weight(1f).fillMaxHeight()) { content(window) }
            }
        }
    }
}

@Composable
private fun SidebarPanel(
    user: AuthScreenState.SignedIn,
    navItems: List<NativeNavItem>,
    selected: NativePage,
    info: NativeShellInfo?,
    onNavigate: (NativePage) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val brandColor = info?.brandPrimaryColor?.let(::parseHexColor)
    val brandName = info?.brandName?.nativeDisplay(NATIVE_BRAND_FALLBACK) ?: NATIVE_BRAND_FALLBACK
    Column(modifier.fillMaxHeight().background(Pwa.Sidebar)) {
        // SidebarHeader: border-b-2 p-4 with px-2 py-2 inner block.
        Column(Modifier.fillMaxWidth().padding(16.dp).padding(horizontal = 8.dp, vertical = 8.dp)) {
            if (brandColor != null) {
                Box(Modifier.padding(bottom = 12.dp).height(6.dp).width(80.dp).background(brandColor))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandLogo(url = info?.brandLogoUrl, size = 48.dp, brandColor = brandColor)
                Column(Modifier.weight(1f)) {
                    PwaText(
                        brandName,
                        style = Pwa.H3.copy(fontSize = 20.sp, lineHeight = 24.sp),
                        color = brandColor ?: Pwa.Foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    PwaText(nativePanelLabel(user.role), style = Pwa.BodyXs, color = Pwa.MutedForeground)
                }
            }
            Spacer(Modifier.height(8.dp))
            RoleBadge(user.role)
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Pwa.Border))
        // SidebarContent: min-h-0 flex-1 overflow-y-auto p-2 / menu p-2.
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            navItems.forEach { item -> SidebarNavItem(item, selected == item.page) { onNavigate(item.page) } }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Pwa.Border))
        // SidebarFooter: border-t-2 p-4, safe area respected by the activity insets.
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Column(Modifier.padding(horizontal = 8.dp)) {
                PwaText(user.name.nativeDisplay("Usuário"), style = Pwa.BodySm.copy(fontFamily = Pwa.Mono), color = Pwa.Foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PwaText(user.email.nativeDisplay(""), style = Pwa.BodyXs, color = Pwa.MutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                PwaText(user.role.nativeDisplay("user").uppercase(), style = Pwa.BodyXs.copy(fontWeight = FontWeight.Bold), color = Pwa.Primary)
            }
            val context = androidx.compose.ui.platform.LocalContext.current
            info?.supportPhone?.nativeDisplay()?.takeIf { it.isNotEmpty() }?.let { phone ->
                Spacer(Modifier.height(12.dp))
                // PWA links the support number to wa.me; keep the same real action.
                Column(
                    Modifier.fillMaxWidth()
                        .border(2.dp, Pwa.Border, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .clickable {
                            val digits = phone.filter(Char::isDigit)
                            if (digits.isNotEmpty()) {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse("https://wa.me/$digits"),
                                        ),
                                    )
                                }
                            }
                        }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PwaText("SUPORTE", style = Pwa.Caption.copy(fontWeight = FontWeight.Bold), color = Pwa.MutedForeground)
                    PwaText(phone, style = Pwa.BodySm.copy(fontWeight = FontWeight.Medium), color = Pwa.Foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(12.dp))
            LogoutButton(onLogout, fullWidth = true)
        }
    }
}

@Composable
private fun SidebarNavItem(item: NativeNavItem, active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nav-" + item.page.route.removePrefix("/"))
            .heightIn(min = 44.dp) // h-11
            .background(if (active) Pwa.Primary else Color.Transparent)
            .border(2.dp, if (active) Pwa.Primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            item.icon,
            contentDescription = null,
            tint = if (active) Color.White else if (item.ownerOnly) Pwa.Primary else Pwa.Foreground,
            modifier = Modifier.size(20.dp),
        )
        PwaText(
            item.label,
            modifier = Modifier.weight(1f),
            style = Pwa.Label.copy(fontWeight = if (item.ownerOnly) FontWeight.SemiBold else FontWeight.Medium),
            color = if (active) Color.White else if (item.ownerOnly) Pwa.Primary else Pwa.Foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.badgeCount > 0) {
            Box(
                modifier = Modifier
                    .background(
                        if (active) Color.White else Pwa.Primary,
                        androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                PwaText(
                    if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                    style = Pwa.Caption.copy(fontWeight = FontWeight.Bold),
                    color = if (active) Pwa.Primary else Color.White,
                )
            }
        }
        if (item.ownerOnly) {
            Icon(Icons.Outlined.Star, contentDescription = null, tint = if (active) Color.White else Pwa.Primary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun RoleBadge(role: String) {
    val (background, foreground, icon) = when (role) {
        "owner" -> Triple(Pwa.Primary, Color.White, Icons.Outlined.Star)
        "reseller" -> Triple(Pwa.Muted, Pwa.Foreground, Icons.Outlined.Shield)
        "admin" -> Triple(Pwa.Secondary, Pwa.SecondaryForeground, null)
        else -> Triple(Pwa.Muted, Pwa.Foreground, null)
    }
    PwaBadge(nativeRoleBadge(role), background = background, foreground = foreground, icon = icon)
}

@Composable
private fun MobileTopBar(
    user: AuthScreenState.SignedIn,
    info: NativeShellInfo?,
    onMenu: () -> Unit,
    onLogout: () -> Unit,
    unreadInboxCount: Int = 0,
    onOpenInbox: (() -> Unit)? = null,
) {
    val brandColor = info?.brandPrimaryColor?.let(::parseHexColor)
    Column(Modifier.fillMaxWidth().background(Pwa.Background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onMenu, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Menu, contentDescription = "Abrir menu", tint = Pwa.Foreground)
            }
            BrandLogo(url = info?.brandLogoUrl, size = 32.dp, brandColor = brandColor, borderWidth = 1.dp)
            Column(Modifier.weight(1f)) {
                PwaText(
                    info?.brandName?.nativeDisplay(NATIVE_BRAND_FALLBACK) ?: NATIVE_BRAND_FALLBACK,
                    style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold),
                    color = brandColor ?: Pwa.Foreground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PwaText(user.email.nativeDisplay(""), style = Pwa.Caption, color = Pwa.MutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (user.role == "admin" && onOpenInbox != null) {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    IconButton(onClick = onOpenInbox, modifier = Modifier.size(40.dp).testTag("topbar-admin-inbox")) {
                        Icon(
                            Icons.Outlined.Notifications,
                            contentDescription = "Avisos",
                            tint = if (unreadInboxCount > 0) Pwa.Primary else Pwa.Foreground,
                        )
                    }
                    if (unreadInboxCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .background(Pwa.Primary, androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            PwaText(
                                if (unreadInboxCount > 99) "99+" else unreadInboxCount.toString(),
                                style = Pwa.Caption.copy(fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                }
            }
            PwaOutlineButton("Sair", onLogout)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pwa.Border))
    }
}

@Composable
private fun LogoutButton(onLogout: () -> Unit, fullWidth: Boolean) {
    Row(
        modifier = Modifier
            .then(if (fullWidth) Modifier.fillMaxWidth().testTag("sidebar-logout") else Modifier)
            .heightIn(min = 44.dp)
            .border(2.dp, Pwa.Border)
            .clickable(onClick = onLogout)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.Logout, contentDescription = null, tint = Pwa.Foreground, modifier = Modifier.size(18.dp))
        PwaText("Sair", style = Pwa.Label, color = Pwa.Foreground)
    }
}

@Composable
private fun BrandLogo(url: String?, size: Dp, brandColor: Color?, borderWidth: Dp = 2.dp) {
    val modifier = Modifier.size(size).background(Pwa.Background).border(borderWidth, Pwa.Border)
    val resolved = url?.nativeDisplay()?.takeIf { it.isNotEmpty() }
    if (resolved != null) {
        AsyncImage(
            model = resolved,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        androidx.compose.foundation.Image(
            painter = painterResource(R.drawable.pwa_logo),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    }
}

/** Parses #RRGGBB / #RGB brand colours; invalid values fall back to the default theme. */
internal fun parseHexColor(raw: String?): Color? {
    val value = raw?.nativeDisplay()?.removePrefix("#") ?: return null
    return when (value.length) {
        6 -> runCatching { Color(android.graphics.Color.parseColor("#$value")) }.getOrNull()
        3 -> runCatching {
            val expanded = value.map { "$it$it" }.joinToString("")
            Color(android.graphics.Color.parseColor("#$expanded"))
        }.getOrNull()
        else -> null
    }
}

/** Small helper used by pages that need the same icon in headers. */
internal fun nativePageIcon(page: NativePage): ImageVector = when (page) {
    NativePage.Dashboard -> Icons.Outlined.Dashboard
    NativePage.Users -> Icons.Outlined.People
    NativePage.Groups -> Icons.Outlined.Groups
    NativePage.Messages -> Icons.Outlined.Send
    NativePage.Conversations -> Icons.Outlined.Forum
    NativePage.Marketing -> Icons.Outlined.Campaign
    NativePage.Referrals -> Icons.Outlined.CardGiftcard
    NativePage.Schedule -> Icons.Outlined.CalendarMonth
    NativePage.History -> Icons.Outlined.History
    NativePage.Logs -> Icons.Outlined.Description
    NativePage.Subscription -> Icons.Outlined.ShoppingCart
    NativePage.Security -> Icons.Outlined.Shield
    NativePage.OwnerArea -> Icons.Outlined.AdminPanelSettings
    NativePage.Inbox -> Icons.Outlined.Notifications
}

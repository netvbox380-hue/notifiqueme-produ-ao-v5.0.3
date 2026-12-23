package work.notifique_me.nativeapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.NativeDashboardUiState
import work.notifique_me.nativeapp.auth.NativeFeedbackPreset
import work.notifique_me.nativeapp.auth.NativeInboxAttachment
import work.notifique_me.nativeapp.auth.NativeInboxUiState
import work.notifique_me.nativeapp.auth.NativeLogsUiState
import work.notifique_me.nativeapp.auth.NativeManagementUiState
import work.notifique_me.nativeapp.auth.NativeMarketingUiState
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeReferral
import work.notifique_me.nativeapp.auth.NativeReferralsUiState
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState
import work.notifique_me.nativeapp.auth.NativeSecurityUiState
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState
import work.notifique_me.nativeapp.auth.nativeScheduleDisplayDate
import java.util.Locale

internal data class NativeAppActions(
    val onMessagesRefresh: () -> Unit = {},
    val onMessagesPreviousPage: () -> Unit = {},
    val onMessagesNextPage: () -> Unit = {},
    val onMessagesPurge: (String, String?, String?, Int?) -> Unit = { _, _, _, _ -> },
    val onMessagesSearch: (String) -> Unit = { _ -> },
    val onMessageDetails: (Long) -> Unit = { _ -> },
    val onCloseMessageDetails: () -> Unit = {},
    val onOpenAttachment: (NativeInboxAttachment) -> Unit = { _ -> },
    val onCloseAttachmentPreview: () -> Unit = {},
    val onDashboardRefresh: () -> Unit = {},
    val onManagementRefresh: () -> Unit = {},
    val onManagementCreateTenant: (String, String, String, Long) -> Unit = { _, _, _, _ -> },
    val onManagementRenewTenant: (Long, Long) -> Unit = { _, _ -> },
    val onManagementDeleteTenant: (Long) -> Unit = { _ -> },
    val onManagementUpdateTenant: (Long, String?, String?, String?, String?, String?, String?, String?, String?) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    val onManagementUploadLogo: (Long, String, String, String) -> Unit = { _, _, _, _ -> },
    val onManagementSetTenantExpiry: (Long, String?) -> Unit = { _, _ -> },
    val onManagementCreateAdmin: (String, Long?, String, String, String?, String) -> Unit = { _, _, _, _, _, _ -> },
    val onManagementUpdateAdmin: (Long, String?, String?, Long?, String?) -> Unit = { _, _, _, _, _ -> },
    val onManagementDeleteAdmin: (Long) -> Unit = { _ -> },
    val onManagementResetAdminPassword: (Long, String) -> Unit = { _, _ -> },
    val onManagementError: (String) -> Unit = { _ -> },
    val onAdminRefresh: () -> Unit = {},
    val onAdminCreateUser: (String, String, String, String?, Long?) -> Unit = { _, _, _, _, _ -> },
    val onAdminUpdateUser: (Long, String, String?, Boolean?, String?) -> Unit = { _, _, _, _, _ -> },
    val onAdminResetUserPassword: (Long, String) -> Unit = { _, _ -> },
    val onAdminDeleteUser: (Long) -> Unit = { _ -> },
    val onAdminCreateGroup: (String, String?) -> Unit = { _, _ -> },
    val onAdminUpdateGroup: (Long, String, String?) -> Unit = { _, _, _ -> },
    val onAdminDeleteGroup: (Long) -> Unit = { _ -> },
    val onAdminLoadMembers: (Long) -> Unit = { _ -> },
    val onAdminSaveMembers: (Long, Set<Long>) -> Unit = { _, _ -> },
    val onAdminLoadUserGroups: (Long) -> Unit = { _ -> },
    val onAdminSaveUserGroups: (Long, Set<Long>) -> Unit = { _, _ -> },
    val onAdminClearMembers: () -> Unit = {},
    val onAdminSendNotification: (String, String, String, Set<Long>, String, List<work.notifique_me.nativeapp.auth.NativeAdminAttachment>, String) -> Unit = { _, _, _, _, _, _, _ -> },
    val onAdminUploadAttachment: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    val onAdminUploadAttachmentWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onAdminUploadAttachment(name, mime, bytes) },
    val onAdminUploadUri: (android.net.Uri, String, String, Long, ByteArray?, Long?) -> Unit = { _, _, _, _, _, _ -> },
    val onAdminUploadImage: (String, String, ByteArray, Long?, Boolean) -> Unit = { _, _, _, _, _ -> },
    val onAdminRestoreOriginalAttachment: (Long) -> Unit = { _ -> },
    val onAdminRemoveAttachment: (Long) -> Unit = { _ -> },
    val onAdminUploadError: (String) -> Unit = { _ -> },
    val onStickersRefresh: () -> Unit = {},
    val onStickersLoadBytes: (String) -> Unit = { _ -> },
    val onStickersCreate: (String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    val onStickersRename: (Long, String) -> Unit = { _, _ -> },
    val onStickersDelete: (Long) -> Unit = { _ -> },
    val onStickersPrepareAttachment: (NativePersonalSticker, (Result<work.notifique_me.nativeapp.auth.NativeAdminAttachment>) -> Unit) -> Unit = { _, _ -> },
    val onSchedulesRefresh: () -> Unit = {},
    val onSchedulesCreate: (String, String, String, String, Set<Long>, String, String, String?) -> Unit = { _, _, _, _, _, _, _, _ -> },
    val onSchedulesUpdate: (Long, String, String, String, String, Set<Long>, String, String, String?, Boolean?) -> Unit = { _, _, _, _, _, _, _, _, _, _ -> },
    val onSchedulesToggle: (Long, Boolean) -> Unit = { _, _ -> },
    val onSchedulesDelete: (Long) -> Unit = { _ -> },
    val onSchedulesTimeline: (Long) -> Unit = { _ -> },
    val onSchedulesCloseTimeline: () -> Unit = {},
    val onLogsRefresh: () -> Unit = {},
    val onLogsPrevious: () -> Unit = {},
    val onLogsNext: () -> Unit = {},
    val onSecurityRefresh: () -> Unit = {},
    val onSecurityRevokeDevice: (Long) -> Unit = { _ -> },
    val onSecurityRevokeAll: () -> Unit = {},
    val onSecurityRegenerateKey: (Boolean) -> Unit = { _ -> },
    val onSecurityHideGeneratedKey: () -> Unit = {},
    val onMarketingRefresh: () -> Unit = {},
    val onMarketingSelectSegment: (String) -> Unit = { _ -> },
    val onMarketingCreateTemplate: (String, String, String?, String, String) -> Unit = { _, _, _, _, _ -> },
    val onMarketingDuplicateTemplate: (Long) -> Unit = { _ -> },
    val onMarketingRemoveTemplate: (Long) -> Unit = { _ -> },
    val onMarketingSaveFeedback: (List<work.notifique_me.nativeapp.auth.NativeFeedbackPreset>) -> Unit = { _ -> },
    val onMarketingSelectAdmin: (Long) -> Unit = { _ -> },
    val onMarketingSaveAdminSegments: (Long, Set<String>) -> Unit = { _, _ -> },
    val onMarketingInstallDefaultFeedbackPresets: () -> Unit = {},
    val onBillingRefresh: () -> Unit = {},
    val onBillingPlanCheckout: (String) -> Unit = { _ -> },
    val onBillingCreditCheckout: (String) -> Unit = { _ -> },
    val onBillingUpdateBranding: (String?, String?, String?, String?, String?) -> Unit = { _, _, _, _, _ -> },
    val onBillingUploadLogo: (String, String, String) -> Unit = { _, _, _ -> },
    val onBillingBrandingError: (String) -> Unit = { _ -> },
    val onAdminSectionChanged: (String) -> Unit = { _ -> },
    val onReferralsRefresh: () -> Unit = {},
    val onReferralsConfirmManual: (Long, String, Int?, String?) -> Unit = { _, _, _, _ -> },
    val onReferralsCancelManual: (Long, String?) -> Unit = { _, _ -> },
    val onReferralsSetRewardStatus: (Long, String, String?) -> Unit = { _, _, _ -> },
    val onComposeForUser: (Long) -> Unit = { _ -> },
    val prefillUserId: Long? = null,
    val onPrefillConsumed: () -> Unit = {},
    val onNavigate: (NativePage) -> Unit = { _ -> },
    val onInboxRefresh: () -> Unit = {},
    val onInboxMarkRead: (Long) -> Unit = { _ -> },
    val onInboxLoadMore: () -> Unit = {},
    val onInboxMarkAllRead: () -> Unit = {},
    val onInboxClearAll: () -> Unit = {},
    val onInboxSetFeedback: (Long, String) -> Unit = { _, _ -> },
    val onInboxLoadImagePreview: (Long) -> Unit = { _ -> },
    val onInboxLoadAttachments: (Long) -> Unit = { _ -> },
    val onInboxCloseAttachments: () -> Unit = {},
    val onInboxLoadAttachmentPreview: (Long, String, String) -> Unit = { _, _, _ -> },
    val onInboxCloseImagePreview: () -> Unit = {},
    val onInboxPlayMedia: (Long, String, String) -> Unit = { _, _, _ -> },
    val onInboxRetryMedia: () -> Unit = {},
    val onInboxCloseMedia: () -> Unit = {},
    val onInboxLogout: () -> Unit = {},
    val focusDeliveryId: Long? = null,
    val onFocusDeliveryConsumed: () -> Unit = {},
)

/** Inner padding of DashboardLayout `<main className="p-3 md:p-6">`. */
internal fun pwaMainPadding(window: PwaWindowInfo) = if (window.compact) 12.dp else 24.dp

/**
 * Scrollable page body that mirrors the PWA main area. Pages that manage their own
 * scrolling (inbox, conversation split view) use [PwaFillPage] instead.
 */
@Composable
internal fun PwaPage(
    window: PwaWindowInfo,
    spacing: androidx.compose.ui.unit.Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(pwaMainPadding(window)),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** Non-scrolling page body for pages with their own list/detail scrolling. */
@Composable
internal fun PwaFillPage(window: PwaWindowInfo, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(pwaMainPadding(window)),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
internal fun NativeSignedOutContent(
    state: AuthScreenState,
    onLogin: (String, String) -> Unit,
    onAuthorize: (String) -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
) {
    // PWA /login: a 28rem card anchored near the top of a black page, no logo block.
    Column(
        Modifier.fillMaxSize().background(Pwa.Background).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 448.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (state) {
                AuthScreenState.Loading -> PwaLoadingRow("Verificando sessão…")
                AuthScreenState.Unconfigured -> LoginSurface {
                    PwaText("Servidor não configurado", style = Pwa.H2)
                    Spacer(Modifier.height(8.dp))
                    PwaText("Este APK de desenvolvimento não possui servidor configurado.", style = Pwa.BodySm, color = Pwa.MutedForeground)
                }
                is AuthScreenState.Login -> LoginCard(state.error, onLogin)
                is AuthScreenState.Challenge -> ChallengeCard(state, onAuthorize, onCancel)
                is AuthScreenState.Blocked -> LoginSurface {
                    PwaText(
                        if (state.isConnectivityIssue) "Conexão indisponível" else "Acesso bloqueado",
                        style = Pwa.H2,
                    )
                    Spacer(Modifier.height(8.dp))
                    PwaText(
                        state.message,
                        style = Pwa.BodySm,
                        color = if (state.isConnectivityIssue) Pwa.MutedForeground else Pwa.Primary,
                    )
                    if (state.isConnectivityIssue) {
                        Spacer(Modifier.height(6.dp))
                        PwaText(
                            "Sua sessão permanece salva com segurança e será restaurada automaticamente assim que a conexão voltar.",
                            style = Pwa.BodyXs,
                            color = Pwa.MutedForeground,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    PwaPrimaryButton(
                        text = "Tentar novamente",
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    PwaOutlineButton(
                        text = if (state.logoutPending) "Saindo…" else "Sair",
                        onClick = onLogout,
                        enabled = !state.logoutPending,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is AuthScreenState.SignedIn -> PwaLoadingRow("Abrindo painel…")
            }
        }
    }
}

/** PWA Card: rounded 0.75rem, card background and a 1dp border. */
@Composable
private fun LoginSurface(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Pwa.Sidebar)
            .border(1.dp, Pwa.Border, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .padding(24.dp),
        content = content,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LoginCard(error: String?, onLogin: (String, String) -> Unit) {
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val submitLogin: () -> Unit = {
        val secret = password
        password = ""
        onLogin(login, secret)
    }
    LoginSurface {
        PwaText("Entrar", style = Pwa.H2.copy(fontFamily = Pwa.Sans), color = Pwa.Foreground)
        Spacer(Modifier.height(4.dp))
        PwaText("Use seu usuário e senha.", style = Pwa.BodySm, color = Pwa.MutedForeground)
        Spacer(Modifier.height(16.dp))
        LoginField(
            value = login,
            onValueChange = { login = it.take(254) },
            label = "Usuário ou e-mail",
            icon = Icons.Outlined.Person,
            isPassword = false,
            tag = "login-id",
            autofillType = AutofillType.Username,
            imeAction = ImeAction.Next,
            onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
        )
        Spacer(Modifier.height(16.dp))
        LoginField(
            value = password,
            onValueChange = { password = it.take(1024) },
            label = "Senha",
            icon = Icons.Outlined.Lock,
            isPassword = true,
            tag = "login-password",
            autofillType = AutofillType.Password,
            imeAction = ImeAction.Done,
            onImeAction = {
                if (login.isNotBlank() && password.isNotEmpty()) submitLogin()
                else focusManager.clearFocus()
            },
        )
        error?.let {
            Spacer(Modifier.height(12.dp))
            PwaText(it, style = Pwa.BodySm, color = Pwa.Primary)
        }
        Spacer(Modifier.height(16.dp))
        // Login.tsx disables the button only while the request is in flight; the
        // empty-field case is sent to the server, which returns the error message.
        PwaPrimaryButton(
            text = "Entrar",
            onClick = submitLogin,
            enabled = true,
            modifier = Modifier.fillMaxWidth().testTag("login-submit"),
        )
    }
}

/** Label row (icon + text) above a square 40dp input, as in the PWA Login form. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LoginField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isPassword: Boolean,
    tag: String,
    autofillType: AutofillType? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
) {
    val autofill = LocalAutofill.current
    val autofillTree = LocalAutofillTree.current
    val autofillNode = remember(autofillType) {
        autofillType?.let {
            AutofillNode(
                autofillTypes = listOf(it),
                onFill = onValueChange,
            )
        }
    }
    if (autofillNode != null) {
        autofillTree += autofillNode
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = Pwa.Foreground, modifier = Modifier.size(14.dp))
            PwaText(label, style = Pwa.BodySm.copy(fontWeight = FontWeight.SemiBold))
        }
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = if (isPassword) KeyboardType.Password else KeyboardType.Email,
                imeAction = imeAction,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onNext = { onImeAction?.invoke() },
                onDone = { onImeAction?.invoke() },
            ),
            textStyle = Pwa.Body.copy(color = Pwa.Foreground),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Pwa.Primary),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(Pwa.Background)
                .border(1.dp, Pwa.Border, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp)
                .onGloballyPositioned { coords ->
                    autofillNode?.boundingBox = coords.boundsInWindow()
                }
                .onFocusChanged { focusState ->
                    if (autofillNode != null) {
                        if (focusState.isFocused) autofill?.requestAutofillForNode(autofillNode)
                        else autofill?.cancelAutofillForNode(autofillNode)
                    }
                }
                .testTag(tag),
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { inner() }
            },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChallengeCard(state: AuthScreenState.Challenge, authorize: (String) -> Unit, cancel: () -> Unit) {
    var key by remember { mutableStateOf("") }
    LoginSurface {
        PwaText("Autorizar aparelho", style = Pwa.H2.copy(fontFamily = Pwa.Sans), color = Pwa.Foreground)
        Spacer(Modifier.height(12.dp))
        if (state.challenge.setupRequired) {
            PwaText("Guarde sua chave em local seguro. Ela não será exibida novamente pelo servidor.", style = Pwa.BodySm, color = Pwa.MutedForeground)
            Spacer(Modifier.height(8.dp))
            PwaText(state.challenge.initialAuthorizationKey ?: "Chave indisponível", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
        } else {
            PwaText("Informe sua chave administrativa para continuar.", style = Pwa.BodySm, color = Pwa.MutedForeground)
        }
        Spacer(Modifier.height(12.dp))
        LoginField(key, { key = it.take(64) }, "Chave de autorização", Icons.Outlined.Key, true, "device-key")
        state.error?.let {
            Spacer(Modifier.height(12.dp))
            PwaText(it, style = Pwa.BodySm, color = Pwa.Primary)
        }
        Spacer(Modifier.height(16.dp))
        PwaPrimaryButton(
            text = "Autorizar",
            onClick = { val secret = key; key = ""; authorize(secret) },
            enabled = key.length >= 8,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        PwaOutlineButton("Cancelar", cancel, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NativeSignedInContent(
    page: NativePage,
    user: AuthScreenState.SignedIn,
    window: PwaWindowInfo,
    dashboardState: NativeDashboardUiState,
    messagesState: NativeMessagesUiState,
    managementState: NativeManagementUiState,
    adminState: NativeAdminUiState,
    schedulesState: NativeSchedulesUiState,
    logsState: NativeLogsUiState,
    securityState: NativeSecurityUiState,
    marketingState: NativeMarketingUiState,
    billingState: NativeBillingUiState,
    referralsState: NativeReferralsUiState,
    shellInfo: NativeShellInfo?,
    ownerTenants: List<NativeOwnerTenant> = emptyList(),
    selectedTenantId: Long? = null,
    onSelectTenant: (Long) -> Unit = {},
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    inboxState: NativeInboxUiState = NativeInboxUiState.Hidden,
    notificationSettings: (@Composable (Boolean, Boolean) -> Unit)? = null,
    actions: NativeAppActions,
) {
    when (page) {
        NativePage.Dashboard -> NativeDashboardPage(dashboardState, user, shellInfo, window, actions)
        NativePage.Users -> {
            when (user.role) {
                "reseller" -> NativeManagementPage("reseller", managementState, window, actions, onlyAdmins = true)
                // PWA Users.tsx for owner lists the client admins (superadmin.listAdmins),
                // not tenant users: tenant.listMyUsers is admin-only on the server.
                "owner" -> NativeManagementPage("owner", managementState, window, actions, onlyAdmins = true)
                else -> {
                PwaPage(window) {
                    PwaPageHeader("USUÁRIOS", "Gerencie os usuários do seu tenant.", compact = window.compact)
                    NativeAdminContent(
                        state = adminState,
                        onRefresh = actions.onAdminRefresh,
                        onCreateUser = actions.onAdminCreateUser,
                        onUpdateUser = actions.onAdminUpdateUser,
                        onDeleteUser = actions.onAdminDeleteUser,
                        onCreateGroup = actions.onAdminCreateGroup,
                        onUpdateGroup = actions.onAdminUpdateGroup,
                        onDeleteGroup = actions.onAdminDeleteGroup,
                        onLoadMembers = actions.onAdminLoadMembers,
                        onSaveMembers = actions.onAdminSaveMembers,
                        onLoadUserGroups = actions.onAdminLoadUserGroups,
                        onSaveUserGroups = actions.onAdminSaveUserGroups,
                        onClearMembers = actions.onAdminClearMembers,
                        onSendNotification = actions.onAdminSendNotification,
                        onUploadAttachment = actions.onAdminUploadAttachment,
                        onRemoveAttachment = actions.onAdminRemoveAttachment,
                        initialTab = "users",
                        showTabs = false,
                        onResetUserPassword = actions.onAdminResetUserPassword,
                        onUploadError = actions.onAdminUploadError,
                    )
                }
                }
            }
        }
        NativePage.Groups -> if (user.role == "owner") {
            NativeUnavailablePage(
                title = "GRUPOS",
                subtitle = "Organize usuários em grupos de entrega.",
                message = "Os grupos pertencem ao tenant e são gerenciados pelo administrador do cliente. " +
                    "O servidor restringe groups.list ao perfil admin (requireTenantAdmin), então o OWNER " +
                    "não carrega dados nesta rota — o mesmo comportamento da PWA.",
                window = window,
            )
        } else PwaPage(window) {
            PwaPageHeader("GRUPOS", "Organize usuários em grupos de entrega.", compact = window.compact)
            NativeAdminContent(
                state = adminState,
                onRefresh = actions.onAdminRefresh,
                onCreateUser = actions.onAdminCreateUser,
                onUpdateUser = actions.onAdminUpdateUser,
                onDeleteUser = actions.onAdminDeleteUser,
                onCreateGroup = actions.onAdminCreateGroup,
                onUpdateGroup = actions.onAdminUpdateGroup,
                onDeleteGroup = actions.onAdminDeleteGroup,
                onLoadMembers = actions.onAdminLoadMembers,
                onSaveMembers = actions.onAdminSaveMembers,
                onLoadUserGroups = actions.onAdminLoadUserGroups,
                onSaveUserGroups = actions.onAdminSaveUserGroups,
                onClearMembers = actions.onAdminClearMembers,
                onSendNotification = actions.onAdminSendNotification,
                onUploadAttachment = actions.onAdminUploadAttachment,
                onRemoveAttachment = actions.onAdminRemoveAttachment,
                initialTab = "groups",
                showTabs = false,
                onResetUserPassword = actions.onAdminResetUserPassword,
                onUploadError = actions.onAdminUploadError,
            )
        }
        NativePage.Messages -> {
            BackHandler { actions.onNavigate(NativePage.Conversations) }
            Box(
                Modifier.fillMaxSize().background(Pwa.Background),
            ) {
                NativeComposerPage(
                    state = adminState,
                    onRefresh = actions.onAdminRefresh,
                    onSend = actions.onAdminSendNotification,
                    onUpload = actions.onAdminUploadAttachment,
                    onRemoveAttachment = actions.onAdminRemoveAttachment,
                    onUploadError = actions.onAdminUploadError,
                    isOwner = user.role == "owner",
                    prefillUserId = actions.prefillUserId,
                    onPrefillConsumed = actions.onPrefillConsumed,
                    onAttachImage = actions.onAdminUploadImage,
                    onRestoreOriginalAttachment = actions.onAdminRestoreOriginalAttachment,
                    onUploadWithMeta = actions.onAdminUploadAttachmentWithMeta,
                    onUploadUri = actions.onAdminUploadUri,
                    stickersState = stickersState,
                    onStickersRefresh = actions.onStickersRefresh,
                    onStickersLoadBytes = actions.onStickersLoadBytes,
                    onStickersCreate = actions.onStickersCreate,
                    onStickersRename = actions.onStickersRename,
                    onStickersDelete = actions.onStickersDelete,
                    onStickersPrepareAttachment = actions.onStickersPrepareAttachment,
                    onBack = { actions.onNavigate(NativePage.Conversations) },
                    headerExtra = if (user.role == "owner") {
                        { NativeTenantSelector(ownerTenants, selectedTenantId, onSelectTenant) }
                    } else null,
                    contentHorizontalPadding = if (window.compact) 12.dp else 24.dp,
                    fillViewport = true,
                )
            }
        }
        NativePage.Conversations -> PwaPage(window, spacing = 16.dp) {
            NativeConversationsContent(
                state = messagesState,
                window = window,
                ownerTenants = if (user.role == "owner") ownerTenants else emptyList(),
                selectedTenantId = selectedTenantId,
                onSelectTenant = onSelectTenant,
                onRefresh = actions.onMessagesRefresh,
                onPreviousPage = actions.onMessagesPreviousPage,
                onNextPage = actions.onMessagesNextPage,
                onPurge = actions.onMessagesPurge,
                onOpenDetails = actions.onMessageDetails,
                onCloseDetails = actions.onCloseMessageDetails,
                onOpenAttachment = actions.onOpenAttachment,
                onCloseAttachmentPreview = actions.onCloseAttachmentPreview,
                onSearch = actions.onMessagesSearch,
                onCompose = { actions.onNavigate(NativePage.Messages) },
            )
        }
        NativePage.Marketing -> PwaPage(window) {
            PwaPageHeader("CENTRAL DE MARKETING", "Templates, segmentos e feedbacks.", compact = window.compact)
            if (user.role == "owner") {
                NativeTenantSelector(ownerTenants, selectedTenantId, onSelectTenant)
            }
            NativeMarketingContent(
                state = marketingState,
                onRefresh = actions.onMarketingRefresh,
                onSelectSegment = actions.onMarketingSelectSegment,
                onCreateTemplate = actions.onMarketingCreateTemplate,
                onDuplicateTemplate = actions.onMarketingDuplicateTemplate,
                onRemoveTemplate = actions.onMarketingRemoveTemplate,
                onSaveFeedback = actions.onMarketingSaveFeedback,
                isOwner = user.role == "owner",
                onSelectAdmin = actions.onMarketingSelectAdmin,
                onSaveAdminSegments = actions.onMarketingSaveAdminSegments,
                onInstallDefaultFeedbackPresets = actions.onMarketingInstallDefaultFeedbackPresets,
            )
        }
        NativePage.Referrals -> PwaPage(window) {
            PwaPageHeader("INDICAÇÕES", "Convide novos clientes e acompanhe o status.", compact = window.compact)
            NativeReferralsPage(
                state = referralsState,
                window = window,
                onRefresh = actions.onReferralsRefresh,
                onConfirmManual = actions.onReferralsConfirmManual,
                onCancelManual = actions.onReferralsCancelManual,
                onSetRewardStatus = actions.onReferralsSetRewardStatus,
                onComposeForUser = actions.onComposeForUser,
            )
        }
        NativePage.Schedule -> PwaPage(window) {
            PwaPageHeader("AGENDAMENTOS", "Programe notificações para envio automático.", compact = window.compact)
            if (user.role == "owner") {
                NativeTenantSelector(ownerTenants, selectedTenantId, onSelectTenant)
            }
            NativeSchedulesContent(
                state = schedulesState,
                onRefresh = actions.onSchedulesRefresh,
                onCreate = actions.onSchedulesCreate,
                onUpdate = actions.onSchedulesUpdate,
                onToggle = actions.onSchedulesToggle,
                onDelete = actions.onSchedulesDelete,
                onTimeline = actions.onSchedulesTimeline,
                onCloseTimeline = actions.onSchedulesCloseTimeline,
                isOwner = user.role == "owner",
            )
        }
        NativePage.History -> PwaPage(window) {
            PwaPageHeader("HISTÓRICO", "Histórico completo de entregas, leituras e anexos.", compact = window.compact)
            if (user.role == "owner") {
                NativeTenantSelector(ownerTenants, selectedTenantId, onSelectTenant)
            }
            NativeMessagesContent(
                state = messagesState,
                onRefresh = actions.onMessagesRefresh,
                onPreviousPage = actions.onMessagesPreviousPage,
                onNextPage = actions.onMessagesNextPage,
                onPurge = actions.onMessagesPurge,
                onOpenDetails = actions.onMessageDetails,
                onCloseDetails = actions.onCloseMessageDetails,
                onOpenAttachment = actions.onOpenAttachment,
                onCloseAttachmentPreview = actions.onCloseAttachmentPreview,
                onHistorySearch = actions.onMessagesSearch,
            )
        }
        NativePage.Logs -> if (user.role == "owner") {
            NativeUnavailablePage(
                title = "LOGS",
                subtitle = "Registro de atividades e eventos de entrega.",
                message = "O log administrativo é isolado por tenant e por administrador criador. " +
                    "tenant.listLogs exige o perfil admin do tenant (requireTenantAdmin); o OWNER não " +
                    "carrega dados nesta rota — o mesmo comportamento da PWA.",
                window = window,
            )
        } else PwaPage(window) {
            PwaPageHeader("LOGS", "Registro de atividades e eventos de entrega.", compact = window.compact)
            NativeLogsContent(
                state = logsState,
                onRefresh = actions.onLogsRefresh,
                onPrevious = actions.onLogsPrevious,
                onNext = actions.onLogsNext,
            )
        }
        NativePage.Subscription -> PwaPage(window) {
            PwaPageHeader("PLANO & COBRANÇA", "Plano atual, créditos e histórico de cobrança.", compact = window.compact)
            NativeBillingContent(
                state = billingState,
                onRefresh = actions.onBillingRefresh,
                onPlanCheckout = actions.onBillingPlanCheckout,
                onCreditCheckout = actions.onBillingCreditCheckout,
                onUpdateBranding = actions.onBillingUpdateBranding,
                onUploadLogo = actions.onBillingUploadLogo,
                onBrandingError = actions.onBillingBrandingError,
            )
        }
        NativePage.Security -> PwaPage(window) {
            PwaPageHeader("SEGURANÇA", "Dispositivos autorizados e chaves de acesso.", compact = window.compact)
            NativeSecurityContent(
                state = securityState,
                onRefresh = actions.onSecurityRefresh,
                onRevokeDevice = actions.onSecurityRevokeDevice,
                onRevokeAllDevices = actions.onSecurityRevokeAll,
                onRegenerateKey = actions.onSecurityRegenerateKey,
                onHideGeneratedKey = actions.onSecurityHideGeneratedKey,
            )
        }
        NativePage.OwnerArea -> NativeManagementPage(
            managerRole = if (user.role == "reseller") "reseller" else "owner",
            state = managementState,
            window = window,
            actions = actions,
        )
        NativePage.Inbox -> {
            NativeInboxContent(
                state = inboxState,
                onRefresh = actions.onInboxRefresh,
                onMarkRead = actions.onInboxMarkRead,
                onLoadMore = actions.onInboxLoadMore,
                onMarkAllRead = actions.onInboxMarkAllRead,
                onClearAll = actions.onInboxClearAll,
                onLogout = actions.onInboxLogout,
                onSetFeedback = actions.onInboxSetFeedback,
                onLoadImagePreview = actions.onInboxLoadImagePreview,
                onLoadAttachments = actions.onInboxLoadAttachments,
                onCloseAttachments = actions.onInboxCloseAttachments,
                onLoadAttachmentPreview = actions.onInboxLoadAttachmentPreview,
                onCloseImagePreview = actions.onInboxCloseImagePreview,
                onPlayMedia = actions.onInboxPlayMedia,
                onRetryMedia = actions.onInboxRetryMedia,
                onCloseMedia = actions.onInboxCloseMedia,
                focusDeliveryId = actions.focusDeliveryId,
                onFocusDeliveryConsumed = actions.onFocusDeliveryConsumed,
                modifier = Modifier.fillMaxSize(),
                headerContent = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Pwa.Card)
                            .border(2.dp, Pwa.Border)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            PwaText("AVISOS E AGENDAMENTOS", style = Pwa.H3, color = Pwa.Foreground)
                            PwaText(
                                "Alertas de envio e falhas dos seus agendamentos.",
                                style = Pwa.BodySm,
                                color = Pwa.MutedForeground,
                            )
                        }
                        PwaFlowRow(horizontalGap = 8.dp, verticalGap = 8.dp) {
                            PwaPrimaryButton(
                                text = "Voltar ao Painel",
                                onClick = { actions.onNavigate(NativePage.Dashboard) },
                            )
                            PwaOutlineButton(
                                text = "Agendamentos",
                                onClick = { actions.onNavigate(NativePage.Schedule) },
                            )
                        }
                    }
                },
                footerContent = notificationSettings?.let { settings ->
                    {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            settings(!user.installationRevoked, user.installationRegistered)
                            user.installationStatus?.let { PwaText(it, style = Pwa.BodyXs, color = Pwa.MutedForeground) }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun NativeManagementPage(
    managerRole: String,
    state: NativeManagementUiState,
    window: PwaWindowInfo,
    actions: NativeAppActions,
    onlyAdmins: Boolean = false,
) {
    PwaPage(window) {
        PwaPageHeader(
            title = when {
                onlyAdmins -> "ADMINS DOS CLIENTES"
                managerRole == "reseller" -> "ÁREA DA REVENDA"
                else -> "ÁREA DO DONO"
            },
            subtitle = when {
                onlyAdmins -> "Administradores vinculados aos clientes (superadmin.listAdmins)."
                managerRole == "reseller" -> "Gerencie os clientes e administradores da sua revenda."
                else -> "Gestão global de clientes, administradores e assinaturas."
            },
            compact = window.compact,
        )
        NativeManagementContent(
            managerRole = managerRole,
            state = state,
            onlyAdmins = onlyAdmins,
            onRefresh = actions.onManagementRefresh,
            onCreateTenant = actions.onManagementCreateTenant,
            onRenewTenant = actions.onManagementRenewTenant,
            onDeleteTenant = actions.onManagementDeleteTenant,
            onUpdateTenant = actions.onManagementUpdateTenant,
            onUploadLogo = actions.onManagementUploadLogo,
            onSetTenantExpiry = actions.onManagementSetTenantExpiry,
            onCreateAdmin = actions.onManagementCreateAdmin,
            onUpdateAdmin = actions.onManagementUpdateAdmin,
            onDeleteAdmin = actions.onManagementDeleteAdmin,
            onResetAdminPassword = actions.onManagementResetAdminPassword,
            onError = actions.onManagementError,
        )
    }
}

/** Route the PWA shows but whose backend procedure is restricted to tenant admins. */
@Composable
private fun NativeUnavailablePage(title: String, subtitle: String, message: String, window: PwaWindowInfo) {
    PwaPage(window) {
        PwaPageHeader(title, subtitle, compact = window.compact)
        BrutalistCard(padding = 20.dp) {
            PwaText("Disponível apenas para o administrador do tenant", style = Pwa.H3)
            Spacer(Modifier.height(8.dp))
            PwaText(message, style = Pwa.BodySm, color = Pwa.MutedForeground)
        }
    }
}

/** Owner tenant selector used by the PWA Schedule/Notifications pages. */
@Composable
private fun NativeTenantSelector(tenants: List<NativeOwnerTenant>, selected: Long?, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    if (tenants.isEmpty()) return
    Box {
        PwaOutlineButton(
            text = "Cliente: " + (tenants.firstOrNull { it.id == selected }?.name ?: "selecionar"),
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            tenants.forEach { tenant ->
                DropdownMenuItem(
                    text = { Text(tenant.name, style = Pwa.BodySm) },
                    onClick = {
                        expanded = false
                        onSelect(tenant.id)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeReferralsPage(
    state: NativeReferralsUiState,
    window: PwaWindowInfo,
    onRefresh: () -> Unit,
    onConfirmManual: (Long, String, Int?, String?) -> Unit = { _, _, _, _ -> },
    onCancelManual: (Long, String?) -> Unit = { _, _ -> },
    onSetRewardStatus: (Long, String, String?) -> Unit = { _, _, _ -> },
    onComposeForUser: (Long) -> Unit = {},
) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var confirmInvite by remember { mutableStateOf<NativeReferral?>(null) }
    var cancelInvite by remember { mutableStateOf<NativeReferral?>(null) }

    when (state) {
        NativeReferralsUiState.Hidden, NativeReferralsUiState.Loading -> PwaLoadingRow("Carregando indicações…")
        is NativeReferralsUiState.Failed -> PwaErrorPanel(state.message, onRefresh)
        is NativeReferralsUiState.Loaded -> {
            state.error?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Primary) }
            state.successMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Green) }
            state.pendingAction?.let { PwaText("Processando…", style = Pwa.BodyXs, color = Pwa.MutedForeground) }
            val totalInvites = state.invites.size
            val accountsCreated = state.invites.count { it.status == "accepted" || it.invitedUserId != null }
            val confirmedSubs = state.invites.count { it.subscriptionConfirmed }
            val rewardsDelivered = state.invites.count { it.rewardStatus == "delivered" }
            PwaGrid(
                items = listOf(
                    "Convites" to totalInvites.toString(),
                    "Contas criadas" to accountsCreated.toString(),
                    "Assinaturas" to confirmedSubs.toString(),
                    "Recompensas" to rewardsDelivered.toString(),
                ),
                columns = if (window.compact) 2 else 4,
                gap = 8.dp,
            ) { (label, value) ->
                BrutalistCard(padding = 12.dp) {
                    PwaField(label = label, value = value)
                }
            }
            PwaFlowRow {
                listOf(
                    "all" to "Todos",
                    "pending" to "Pendentes",
                    "accepted" to "Conta criada",
                    "confirmed" to "Confirmadas",
                    "reward_pending" to "Recompensa pendente",
                ).forEach { (id, label) ->
                    if (filter == id) PwaPrimaryButton(label, onClick = { filter = id })
                    else PwaOutlineButton(label, onClick = { filter = id })
                }
                PwaOutlineButton("Atualizar", onRefresh)
            }
            PwaTextField(search, { search = it }, label = "Buscar por indicado, quem indicou ou e-mail", modifier = Modifier.fillMaxWidth())
            val q = search.trim().lowercase()
            val visible = state.invites.filter { item ->
                val matchesFilter = when (filter) {
                    "pending" -> item.status == "pending" || item.status == "opened"
                    "accepted" -> item.status == "accepted" && !item.subscriptionConfirmed
                    "confirmed" -> item.subscriptionConfirmed
                    "reward_pending" -> item.subscriptionConfirmed && item.rewardStatus != "delivered"
                    else -> true
                }
                val hay = listOf(item.invitedName, item.recipientName, item.recipientEmail, item.inviterName, item.inviterOpenId, item.invitedOpenId)
                    .filterNotNull().joinToString(" ").lowercase()
                matchesFilter && (q.isBlank() || hay.contains(q))
            }
            if (visible.isEmpty()) {
                PwaEmptyState(if (state.invites.isEmpty()) "Nenhuma indicação registrada ainda. Quando um usuário gerar um convite, ele aparece aqui com o status atualizado." else "Nenhuma indicação corresponde aos filtros.")
            }
            PwaGrid(visible, if (window.compact) 1 else 2) { invite ->
                var showHistory by remember(invite.id) { mutableStateOf(false) }
                BrutalistCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        PwaText(invite.invitedName ?: invite.recipientName ?: "Convite #${invite.id}", style = Pwa.Body.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                        PwaBadge(
                            text = nativeReferralStatus(invite.status),
                            background = if (invite.subscriptionConfirmed) Pwa.Primary else Pwa.Secondary,
                            foreground = if (invite.subscriptionConfirmed) Color.White else Pwa.SecondaryForeground,
                        )
                    }
                    invite.inviterName?.let {
                        Spacer(Modifier.height(4.dp))
                        PwaText("Indicado por: $it", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                    }
                    invite.recipientEmail?.let {
                        Spacer(Modifier.height(2.dp))
                        PwaText(it, style = Pwa.BodyXs, color = Pwa.MutedForeground)
                    }
                    Spacer(Modifier.height(10.dp))
                    PwaField("Criado em", nativeScheduleDisplayDate(invite.createdAt))
                    if (invite.acceptedAt != null) {
                        Spacer(Modifier.height(6.dp))
                        PwaField("Conta criada em", nativeScheduleDisplayDate(invite.acceptedAt))
                    }
                    Spacer(Modifier.height(8.dp))
                    val subLabel = when {
                        invite.subscriptionConfirmed && invite.subscriptionSource == "mercado_pago" -> "Assinatura confirmada (Mercado Pago)"
                        invite.subscriptionConfirmed -> {
                            val amount = invite.amountCents?.let { " • R$ ${String.format(Locale("pt", "BR"), "%.2f", it / 100.0)}" }.orEmpty()
                            "Assinatura confirmada (${invite.paymentMethod ?: "manual"}$amount)"
                        }
                        else -> "Assinatura pendente"
                    }
                    PwaText(subLabel, style = Pwa.BodyXs, color = if (invite.subscriptionConfirmed) Pwa.Green else Pwa.MutedForeground)
                    if (invite.subscriptionConfirmed) {
                        PwaText(
                            if (invite.rewardStatus == "delivered") "Recompensa: entregue" else "Recompensa: pendente",
                            style = Pwa.BodyXs,
                            color = if (invite.rewardStatus == "delivered") Pwa.Green else Pwa.Yellow,
                        )
                    }
                    invite.note?.let { PwaText("Obs.: $it", style = Pwa.BodyXs, color = Pwa.MutedForeground) }
                    Spacer(Modifier.height(10.dp))
                    PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                        if (invite.status == "accepted" && !invite.subscriptionConfirmed) {
                            PwaPrimaryButton("Confirmar assinatura", onClick = { confirmInvite = invite }, enabled = state.pendingAction == null)
                        }
                        if (invite.subscriptionConfirmed && invite.subscriptionSource == "manual") {
                            PwaOutlineButton("Cancelar confirmação", onClick = { cancelInvite = invite }, enabled = state.pendingAction == null)
                        }
                        if (invite.subscriptionConfirmed) {
                            val nextStatus = if (invite.rewardStatus == "delivered") "pending" else "delivered"
                            PwaOutlineButton(
                                text = if (nextStatus == "delivered") "Entregar recompensa" else "Voltar pendente",
                                onClick = { onSetRewardStatus(invite.id, nextStatus, null) },
                                enabled = state.pendingAction == null,
                            )
                        }
                        invite.invitedUserId?.let { uid ->
                            PwaOutlineButton("Enviar mensagem", onClick = { onComposeForUser(uid) })
                        }
                        if (invite.eventsSummary.isNotEmpty()) {
                            PwaTextButton(if (showHistory) "Ocultar histórico" else "Histórico (${invite.eventsSummary.size})", onClick = { showHistory = !showHistory })
                        }
                    }
                    if (showHistory) {
                        Spacer(Modifier.height(6.dp))
                        invite.eventsSummary.forEach { line ->
                            PwaText("• $line", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                        }
                    }
                }
            }
        }
    }

    confirmInvite?.let { target ->
        var method by remember(target.id) { mutableStateOf("pix") }
        var amountText by remember(target.id) { mutableStateOf("") }
        var note by remember(target.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirmInvite = null },
            title = { Text("Confirmar assinatura manual") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Indicado: ${target.invitedName ?: target.recipientName ?: "#${target.id}"}")
                    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                        listOf("pix" to "PIX", "cash" to "Dinheiro", "card" to "Cartão", "transfer" to "Transferência", "other" to "Outro").forEach { (id, label) ->
                            if (method == id) PwaPrimaryButton(label, onClick = { method = id })
                            else PwaOutlineButton(label, onClick = { method = id })
                        }
                    }
                    OutlinedTextField(amountText, { amountText = it }, label = { Text("Valor opcional em reais (ex.: 39,90)") }, singleLine = true)
                    OutlinedTextField(note, { note = it }, label = { Text("Observação opcional") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsedCents = amountText.trim().replace(",", ".").toDoubleOrNull()?.let { Math.round(it * 100).toInt() }
                    onConfirmManual(target.id, method, parsedCents, note.trim().ifBlank { null })
                    confirmInvite = null
                }) { Text("Confirmar") }
            },
            dismissButton = { TextButton(onClick = { confirmInvite = null }) { Text("Cancelar") } },
        )
    }

    cancelInvite?.let { target ->
        var reason by remember(target.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { cancelInvite = null },
            title = { Text("Cancelar confirmação manual?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A assinatura manual de ${target.invitedName ?: "#${target.id}"} voltará para pendente.")
                    OutlinedTextField(reason, { reason = it }, label = { Text("Motivo opcional") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCancelManual(target.id, reason.trim().ifBlank { null })
                    cancelInvite = null
                }) { Text("Cancelar confirmação") }
            },
            dismissButton = { TextButton(onClick = { cancelInvite = null }) { Text("Fechar") } },
        )
    }
}

private fun nativeReferralStatus(status: String): String = when (status) {
    "pending" -> "PENDENTE"
    "opened" -> "ABERTO"
    "accepted" -> "CONTA CRIADA"
    "expired" -> "EXPIRADO"
    "canceled", "cancelled" -> "CANCELADO"
    else -> status.uppercase()
}

/** Dashboard exactly as client/src/pages/Dashboard.tsx (cards, banners and quick actions). */
@Composable
internal fun NativeDashboardPage(
    state: NativeDashboardUiState,
    user: AuthScreenState.SignedIn,
    info: NativeShellInfo?,
    window: PwaWindowInfo,
    actions: NativeAppActions,
) {
    val isOwner = user.role == "owner"
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(pwaMainPadding(window)),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PwaPageHeader(title = "DASHBOARD", accentWidth = 128.dp, compact = window.compact)
            PwaOutlineButton("Atualizar", actions.onDashboardRefresh)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = Pwa.MutedForeground)) { append("Bem-vindo, ") }
                withStyle(SpanStyle(color = Pwa.Primary, fontWeight = FontWeight.Bold)) {
                    append(if (isOwner) "Super Admin" else user.name.nativeDisplay("Admin"))
                }
                withStyle(SpanStyle(color = Pwa.MutedForeground)) {
                    append(if (isOwner) "! Você tem acesso total ao sistema." else "! Marca/Tenant: ${info?.brandName.nativeDisplay("N/A")}")
                }
            },
            style = Pwa.Body,
        )
        if (isOwner) {
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Pwa.Primary.copy(alpha = 0.10f))
                    .border(2.dp, Pwa.Primary)
                    .padding(16.dp),
            ) {
                PwaText(
                    text = "👑 Modo Super Admin: Você pode gerenciar todos os tenants, criar novos clientes e administradores.",
                    style = Pwa.BodySm,
                )
            }
        }
        if (!isOwner && info != null) {
            Spacer(Modifier.height(24.dp))
            PwaSurface(background = Pwa.Secondary, borderColor = Pwa.Border, padding = 16.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Row {
                            PwaText("Plano: ", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
                            PwaText((info.plan ?: "—").uppercase(), style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold), color = Pwa.Primary)
                        }
                        PwaText("Status: ${info.status.nativeDisplay("—")}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                        info.supportPhone?.nativeDisplay()?.takeIf { it.isNotEmpty() }?.let {
                            PwaText("Suporte: $it", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                        }
                    }
                    val days = info.daysRemaining
                    if (days != null && days < 30) {
                        PwaText("⚠️ $days dias restantes", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold), color = Pwa.Primary)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        when (state) {
            NativeDashboardUiState.Hidden, NativeDashboardUiState.Loading -> PwaLoadingRow("Carregando indicadores…")
            is NativeDashboardUiState.Failed -> PwaErrorPanel(state.message, actions.onDashboardRefresh)
            is NativeDashboardUiState.Loaded -> {
                val cards = if (isOwner) listOf(
                    DashboardCard("Total de Clientes", state.totalTenants.toString(), "Tenants ativos", Icons.Outlined.Business, Pwa.Cyan),
                    DashboardCard("Total de Usuários", state.totalUsers.toString(), "Em todos os tenants", Icons.Outlined.People, Pwa.Green),
                    DashboardCard("Notificações Enviadas", state.totalNotifications.toString(), "Total no sistema", Icons.Outlined.Notifications, Pwa.Primary),
                    DashboardCard("Seu Papel", "OWNER", "Super Administrador", Icons.Outlined.Shield, Pwa.Yellow),
                ) else listOf(
                    DashboardCard("Usuários do Tenant", state.users.toString(), "Usuários ativos", Icons.Outlined.People, Pwa.Green),
                    DashboardCard("Notificações Enviadas", state.notifications.toString(), "Total enviadas", Icons.Outlined.Notifications, Pwa.Primary),
                    DashboardCard("Agendamentos", state.pendingSchedules.toString(), "Pendentes de envio", Icons.Outlined.Schedule, Pwa.Yellow),
                    DashboardCard("Taxa de Leitura", "${state.readRate}%", "Mensagens lidas", Icons.Outlined.CheckCircle, Pwa.Green),
                )
                val columns = when {
                    window.expanded -> 4
                    window.medium -> 2
                    else -> 1
                }
                PwaGrid(cards, columns) { card ->
                    PwaStatCard(card.title, card.value, card.subtitle, card.icon, card.color)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        PwaSectionTitle("AÇÕES RÁPIDAS")
        Spacer(Modifier.height(16.dp))
        val quickActions = if (isOwner) listOf(
            QuickAction("Gerenciar Clientes", "Criar e administrar tenants", Icons.Outlined.Business, NativePage.OwnerArea),
            QuickAction("Assinaturas", "Renovar e gerenciar planos", Icons.Outlined.CalendarMonth, NativePage.Subscription),
            QuickAction("Usuários", "Ver todos os usuários", Icons.Outlined.People, NativePage.Users),
        ) else listOf(
            QuickAction("Enviar mensagem", "Abrir nova conversa com seus usuários", Icons.Outlined.Send, NativePage.Messages),
            QuickAction("Gerenciar Usuários", "Adicionar e remover", Icons.Outlined.People, NativePage.Users),
            QuickAction("Agendar Envio", "Programar notificações", Icons.Outlined.Schedule, NativePage.Schedule),
        )
        PwaGrid(quickActions, if (window.compact) 1 else 3, gap = 16.dp) { action ->
            BrutalistCard(
                modifier = Modifier.clickable { actions.onNavigate(action.page) },
                padding = 16.dp,
            ) {
                Icon(action.icon, contentDescription = null, tint = Pwa.Primary, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(8.dp))
                PwaText(action.title, style = Pwa.Body.copy(fontWeight = FontWeight.Bold))
                PwaText(action.subtitle, style = Pwa.BodyXs, color = Pwa.MutedForeground)
            }
        }
        Spacer(Modifier.height(32.dp))
        PwaSectionTitle("INFORMAÇÕES DA CONTA")
        Spacer(Modifier.height(16.dp))
        BrutalistCard {
            PwaGrid(
                listOf(
                    "Nome" to user.name.nativeDisplay("N/A"),
                    "Email" to user.email.nativeDisplay("N/A"),
                    "Papel" to user.role.uppercase(),
                    "Tenant ID" to (info?.tenantId?.toString() ?: "Sistema"),
                ),
                if (window.compact) 2 else 4,
                gap = 16.dp,
            ) { (label, value) ->
                PwaField(
                    label = label,
                    value = value,
                    valueColor = if (label == "Papel") Pwa.Primary else Pwa.Foreground,
                )
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

private data class DashboardCard(
    val title: String,
    val value: String,
    val subtitle: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val color: Color,
)

private data class QuickAction(
    val title: String,
    val subtitle: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val page: NativePage,
)

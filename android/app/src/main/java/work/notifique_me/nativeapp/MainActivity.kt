package work.notifique_me.nativeapp

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.webkit.MimeTypeMap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.AuthViewModel
import work.notifique_me.nativeapp.auth.NativeInboxViewModel
import work.notifique_me.nativeapp.auth.NativeInboxUiState
import work.notifique_me.nativeapp.auth.NativeDashboardUiState
import work.notifique_me.nativeapp.auth.NativeMessagesViewModel
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeSentMessage
import work.notifique_me.nativeapp.auth.NativeInboxAttachment
import work.notifique_me.nativeapp.auth.NativeDelivery
import work.notifique_me.nativeapp.auth.NativeManagementUiState
import work.notifique_me.nativeapp.auth.NativeManagementViewModel
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminViewModel
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState
import work.notifique_me.nativeapp.auth.NativeSchedulesViewModel
import work.notifique_me.nativeapp.auth.NativeLogsUiState
import work.notifique_me.nativeapp.auth.NativeLogsViewModel
import work.notifique_me.nativeapp.auth.NativeSecurityUiState
import work.notifique_me.nativeapp.auth.NativeSecurityViewModel
import work.notifique_me.nativeapp.auth.NativeMarketingUiState
import work.notifique_me.nativeapp.auth.NativeMarketingViewModel
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.NativeBillingViewModel
import java.util.concurrent.atomic.AtomicBoolean

private fun resolveLogoMime(context: Context, uri: Uri): String? {
    val allowed = setOf("image/png", "image/jpeg", "image/webp")
    val providerMime = context.contentResolver.getType(uri)?.substringBefore(';')?.lowercase()
    if (providerMime in allowed) return providerMime
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)?.lowercase()
        ?.takeIf { it in allowed }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent { NotifiqueMeApp() }
    }
}

@Composable
private fun NotifiqueMeApp(
    model: AuthViewModel = viewModel(),
    inboxModel: NativeInboxViewModel = viewModel(),
    messagesModel: NativeMessagesViewModel = viewModel(),
    managementModel: NativeManagementViewModel = viewModel(),
    adminModel: NativeAdminViewModel = viewModel(),
    schedulesModel: NativeSchedulesViewModel = viewModel(),
    logsModel: NativeLogsViewModel = viewModel(),
    securityModel: NativeSecurityViewModel = viewModel(),
    marketingModel: NativeMarketingViewModel = viewModel(),
    billingModel: NativeBillingViewModel = viewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val inboxState by inboxModel.state.collectAsStateWithLifecycle()
    val dashboardState by model.dashboardState.collectAsStateWithLifecycle()
    val messagesState by messagesModel.state.collectAsStateWithLifecycle()
    val managementState by managementModel.state.collectAsStateWithLifecycle()
    val adminState by adminModel.state.collectAsStateWithLifecycle()
    val schedulesState by schedulesModel.state.collectAsStateWithLifecycle()
    val logsState by logsModel.state.collectAsStateWithLifecycle()
    val securityState by securityModel.state.collectAsStateWithLifecycle()
    val marketingState by marketingModel.state.collectAsStateWithLifecycle()
    val billingState by billingModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    DisposableEffect(billingModel, context) {
        billingModel.onCheckoutUrl = { raw ->
            val uri = runCatching { Uri.parse(raw) }.getOrNull()
            if (uri != null && uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            }
        }
        onDispose { billingModel.onCheckoutUrl = null }
    }

    // Inbox refresh depends on account identity/role, not transient installation-status
    // messages. This prevents unrelated auth UI updates from issuing duplicate API requests.
    val inboxIdentity = (state as? AuthScreenState.SignedIn)?.copy(installationStatus = null)
    LaunchedEffect(inboxIdentity) {
        if (inboxIdentity?.role == "user") {
            NativeInboxSyncScheduler.ensurePeriodic(context)
            inboxModel.refresh()
        } else {
            NativeInboxSyncScheduler.cancelPeriodic(context)
            inboxModel.clear()
        }
    }
    val signedInRole = (state as? AuthScreenState.SignedIn)?.role
    LaunchedEffect(signedInRole) {
        if (signedInRole in setOf("admin", "owner", "reseller")) model.refreshDashboard()
        else model.clearDashboard()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") messagesModel.refresh() else messagesModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "owner" || signedInRole == "reseller") {
            managementModel.refresh(requireNotNull(signedInRole))
        } else {
            managementModel.clear()
        }
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") adminModel.refresh() else adminModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") schedulesModel.refresh() else schedulesModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") logsModel.refresh() else logsModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") securityModel.refresh() else securityModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") marketingModel.refresh() else marketingModel.clear()
    }
    LaunchedEffect(signedInRole) {
        if (signedInRole == "admin") billingModel.refresh() else billingModel.clear()
    }
    LaunchedEffect(inboxState) {
        if (inboxState is NativeInboxUiState.SessionExpired) model.restore()
    }

    DisposableEffect(lifecycleOwner, model, inboxModel, messagesModel, managementModel, adminModel, schedulesModel, logsModel, securityModel, marketingModel, billingModel, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (model.state.value is AuthScreenState.SignedIn || model.state.value is AuthScreenState.Blocked) {
                        model.restore()
                    }
                    when ((model.state.value as? AuthScreenState.SignedIn)?.role) {
                        "user" -> inboxModel.refresh()
                        "admin" -> messagesModel.refresh()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    // The visible Inbox has had the foreground opportunity to load first.
                    // Background reconciliation now owns notification watermark advancement.
                    if ((model.state.value as? AuthScreenState.SignedIn)?.role == "user") {
                        NativeInboxSyncScheduler.enqueue(context)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        // Retry a persisted logout tombstone only after Android confirms validated internet.
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val validated = AtomicBoolean(false)
        val active = AtomicBoolean(true)
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { validated.set(false) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (hasInternet && validated.compareAndSet(false, true)) {
                    main.post {
                        if (active.get() && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                            model.state.value is AuthScreenState.Blocked) model.restore()
                    }
                } else if (!hasInternet) validated.set(false)
            }
            override fun onLost(network: Network) { validated.set(false) }
        }
        connectivity.registerDefaultNetworkCallback(callback)
            onDispose {
            active.set(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }
    AuthContent(
        state = state,
        onLogin = model::login,
        onAuthorize = model::authorize,
        onCancel = model::cancelChallenge,
        onRetry = model::restore,
            onLogout = { inboxModel.clear(); messagesModel.clear(); managementModel.clear(); adminModel.clear(); schedulesModel.clear(); logsModel.clear(); securityModel.clear(); marketingModel.clear(); billingModel.clear(); model.logout() },
        notificationSettings = { canRegister, isRegistered -> NativeNotificationSettings(model::registerInstallation, model::revokeInstallation, canRegister, isRegistered) },
        inboxState = inboxState,
        dashboardState = dashboardState,
        messagesState = messagesState,
        managementState = managementState,
        adminState = adminState,
        onMessagesRefresh = messagesModel::refresh,
        onMessagesPreviousPage = messagesModel::previousPage,
        onMessagesNextPage = messagesModel::nextPage,
        onMessagesPurge = messagesModel::purgeSent,
        onMessagesSearch = messagesModel::search,
        onMessageDetails = messagesModel::openDetails,
        onCloseMessageDetails = messagesModel::closeDetails,
        onOpenAttachment = messagesModel::openAttachment,
        onCloseAttachmentPreview = messagesModel::closeAttachmentPreview,
        onDashboardRefresh = model::refreshDashboard,
        onManagementRefresh = { signedInRole?.let(managementModel::refresh) },
        onManagementCreateTenant = { name, slug, plan, months -> signedInRole?.let { managementModel.createTenant(it, name, slug, plan, months) } },
        onManagementRenewTenant = { tenantId, months -> signedInRole?.let { managementModel.renewTenant(it, tenantId, months) } },
        onManagementDeleteTenant = { tenantId -> signedInRole?.let { managementModel.deleteTenant(it, tenantId) } },
        onManagementUpdateTenant = { id, name, plan, status, brandName, color, phone, pix, mp -> signedInRole?.let { managementModel.updateTenant(it, id, name, plan, status, brandName, color, phone, pix, mp) } },
        onManagementUploadLogo = { tenantId, filename, mimeType, fileData -> signedInRole?.let { managementModel.uploadLogo(it, tenantId, filename, mimeType, fileData) } },
        onManagementSetTenantExpiry = { id, expiresAt -> signedInRole?.let { managementModel.setTenantExpiry(it, id, expiresAt) } },
        onManagementCreateAdmin = { name, tenantId, login, password, email -> signedInRole?.let { managementModel.createAdmin(it, name, tenantId, login, password, email) } },
        onManagementUpdateAdmin = { id, name, email, tenantId, targetRole -> signedInRole?.let { managementModel.updateAdmin(it, id, name, email, tenantId, targetRole) } },
        onManagementDeleteAdmin = { id -> signedInRole?.let { managementModel.deleteAdmin(it, id) } },
        onManagementResetAdminPassword = { id, password -> signedInRole?.let { managementModel.resetAdminPassword(it, id, password) } },
        onAdminRefresh = adminModel::refresh,
        onAdminCreateUser = adminModel::createUser,
        onAdminUpdateUser = adminModel::updateUser,
        onAdminDeleteUser = adminModel::deleteUser,
        onAdminCreateGroup = adminModel::createGroup,
        onAdminUpdateGroup = adminModel::updateGroup,
        onAdminDeleteGroup = adminModel::deleteGroup,
        onAdminLoadMembers = adminModel::loadMembers,
        onAdminSaveMembers = adminModel::saveMembers,
        onAdminLoadUserGroups = adminModel::loadUserGroups,
        onAdminSaveUserGroups = adminModel::saveUserGroups,
        onAdminClearMembers = adminModel::clearSelection,
        onAdminSendNotification = adminModel::sendNotification,
        onAdminUploadAttachment = adminModel::uploadAttachment,
        onAdminRemoveAttachment = adminModel::removeAttachment,
        schedulesState = schedulesState,
        onSchedulesRefresh = schedulesModel::refresh,
        onSchedulesCreate = schedulesModel::create,
        onSchedulesUpdate = schedulesModel::update,
        onSchedulesToggle = schedulesModel::toggle,
        onSchedulesDelete = schedulesModel::delete,
        onSchedulesTimeline = schedulesModel::openTimeline,
        onSchedulesCloseTimeline = schedulesModel::closeTimeline,
        logsState = logsState,
        securityState = securityState,
        onLogsRefresh = logsModel::refresh,
        onLogsPrevious = logsModel::previous,
        onLogsNext = logsModel::next,
        onSecurityRefresh = securityModel::refresh,
        onSecurityRevokeDevice = securityModel::revokeDevice,
        onSecurityRevokeAll = securityModel::revokeAllDevices,
        onSecurityRegenerateKey = securityModel::regenerateKey,
        onSecurityHideGeneratedKey = securityModel::hideGeneratedKey,
        marketingState = marketingState,
        onMarketingRefresh = marketingModel::refresh,
        onMarketingSelectSegment = marketingModel::selectFeedbackSegment,
        onMarketingCreateTemplate = marketingModel::createTemplate,
        onMarketingDuplicateTemplate = marketingModel::duplicateTemplate,
        onMarketingRemoveTemplate = marketingModel::removeTemplate,
        onMarketingSaveFeedback = marketingModel::saveFeedback,
        billingState = billingState,
        onBillingRefresh = billingModel::refresh,
        onBillingPlanCheckout = billingModel::createPlanCheckout,
        onBillingCreditCheckout = billingModel::createCreditCheckout,
        onInboxRefresh = inboxModel::refresh,
        onInboxMarkRead = inboxModel::markRead,
        onInboxLoadMore = inboxModel::loadMore,
        onInboxCreateReferral = inboxModel::createReferral,
        onInboxReferralConsumed = inboxModel::consumeReferralInvite,
        onInboxMarkAllRead = inboxModel::markAllRead,
        onInboxClearAll = inboxModel::clearAll,
        onInboxSetFeedback = inboxModel::setFeedback,
        onInboxLoadImagePreview = inboxModel::loadImagePreview,
        onInboxLoadAttachments = inboxModel::loadAttachments,
        onInboxCloseAttachments = inboxModel::closeAttachments,
        onInboxLoadAttachmentPreview = inboxModel::loadAttachmentPreview,
        onInboxCloseImagePreview = inboxModel::closeImagePreview,
        onInboxPlayMedia = inboxModel::loadMediaPlayback,
        onInboxRetryMedia = inboxModel::retryMediaPlayback,
        onInboxCloseMedia = inboxModel::closeMediaPlayback,
    )
}

/** Stateless screen boundary: tests exercise the same rendering and actions as production. */
@Composable
internal fun AuthContent(
    state: AuthScreenState,
    onLogin: (String, String) -> Unit,
    onAuthorize: (String) -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
    notificationSettings: @Composable (Boolean, Boolean) -> Unit = { _, _ -> },
    inboxState: NativeInboxUiState = NativeInboxUiState.Hidden,
    dashboardState: NativeDashboardUiState = NativeDashboardUiState.Hidden,
    messagesState: NativeMessagesUiState = NativeMessagesUiState.Hidden,
    managementState: NativeManagementUiState = NativeManagementUiState.Hidden,
    adminState: NativeAdminUiState = NativeAdminUiState.Hidden,
    schedulesState: NativeSchedulesUiState = NativeSchedulesUiState.Hidden,
    logsState: NativeLogsUiState = NativeLogsUiState.Loading,
    securityState: NativeSecurityUiState = NativeSecurityUiState.Loading,
    marketingState: NativeMarketingUiState = NativeMarketingUiState.Hidden,
    billingState: NativeBillingUiState = NativeBillingUiState.Hidden,
    onMessagesRefresh: () -> Unit = {},
    onMessagesPreviousPage: () -> Unit = {},
    onMessagesNextPage: () -> Unit = {},
    onMessagesPurge: (String, String?, String?, Int?) -> Unit = { _, _, _, _ -> },
    onMessagesSearch: (String) -> Unit = {},
    onMessageDetails: (Long) -> Unit = {},
    onCloseMessageDetails: () -> Unit = {},
    onOpenAttachment: (NativeInboxAttachment) -> Unit = {},
    onCloseAttachmentPreview: () -> Unit = {},
    onDashboardRefresh: () -> Unit = {},
    onManagementRefresh: () -> Unit = {},
    onManagementCreateTenant: (String, String, String, Long) -> Unit = { _, _, _, _ -> },
    onManagementRenewTenant: (Long, Long) -> Unit = { _, _ -> },
    onManagementDeleteTenant: (Long) -> Unit = {},
    onManagementUpdateTenant: (Long, String?, String?, String?, String?, String?, String?, String?, String?) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onManagementUploadLogo: (Long, String, String, String) -> Unit = { _, _, _, _ -> },
    onManagementSetTenantExpiry: (Long, String?) -> Unit = { _, _ -> },
    onManagementCreateAdmin: (String, Long?, String, String, String?) -> Unit = { _, _, _, _, _ -> },
    onManagementUpdateAdmin: (Long, String?, String?, Long?, String?) -> Unit = { _, _, _, _, _ -> },
    onManagementDeleteAdmin: (Long) -> Unit = {},
    onManagementResetAdminPassword: (Long, String) -> Unit = { _, _ -> },
    onAdminRefresh: () -> Unit = {},
    onAdminCreateUser: (String, String, String, String?, Long?) -> Unit = { _, _, _, _, _ -> },
    onAdminUpdateUser: (Long, String, String?) -> Unit = { _, _, _ -> },
    onAdminDeleteUser: (Long) -> Unit = {},
    onAdminCreateGroup: (String, String?) -> Unit = { _, _ -> },
    onAdminUpdateGroup: (Long, String, String?) -> Unit = { _, _, _ -> },
    onAdminDeleteGroup: (Long) -> Unit = {},
    onAdminLoadMembers: (Long) -> Unit = {},
    onAdminSaveMembers: (Long, Set<Long>) -> Unit = { _, _ -> },
    onAdminLoadUserGroups: (Long) -> Unit = {},
    onAdminSaveUserGroups: (Long, Set<Long>) -> Unit = { _, _ -> },
    onAdminClearMembers: () -> Unit = {},
    onAdminSendNotification: (String, String, String, Set<Long>, String, List<work.notifique_me.nativeapp.auth.NativeAdminAttachment>) -> Unit = { _, _, _, _, _, _ -> },
    onAdminUploadAttachment: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    onAdminRemoveAttachment: (Long) -> Unit = {},
    onSchedulesRefresh: () -> Unit = {},
    onSchedulesCreate: (String, String, String, String, Set<Long>, String, String, String?) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onSchedulesUpdate: (Long, String, String, String, String, Set<Long>, String, String, String?, Boolean?) -> Unit = { _, _, _, _, _, _, _, _, _, _ -> },
    onSchedulesToggle: (Long, Boolean) -> Unit = { _, _ -> },
    onSchedulesDelete: (Long) -> Unit = {},
    onSchedulesTimeline: (Long) -> Unit = {},
    onSchedulesCloseTimeline: () -> Unit = {},
    onLogsRefresh: () -> Unit = {},
    onLogsPrevious: () -> Unit = {},
    onLogsNext: () -> Unit = {},
    onSecurityRefresh: () -> Unit = {},
    onSecurityRevokeDevice: (Long) -> Unit = {},
    onSecurityRevokeAll: () -> Unit = {},
    onSecurityRegenerateKey: (Boolean) -> Unit = {},
    onSecurityHideGeneratedKey: () -> Unit = {},
    onMarketingRefresh: () -> Unit = {},
    onMarketingSelectSegment: (String) -> Unit = {},
    onMarketingCreateTemplate: (String, String, String?, String, String) -> Unit = { _, _, _, _, _ -> },
    onMarketingDuplicateTemplate: (Long) -> Unit = {},
    onMarketingRemoveTemplate: (Long) -> Unit = {},
    onMarketingSaveFeedback: (List<work.notifique_me.nativeapp.auth.NativeFeedbackPreset>) -> Unit = {},
    onBillingRefresh: () -> Unit = {},
    onBillingPlanCheckout: (String) -> Unit = {},
    onBillingCreditCheckout: (String) -> Unit = {},
    onAdminSectionChanged: (String) -> Unit = {},
    onInboxRefresh: () -> Unit = {},
    onInboxMarkRead: (Long) -> Unit = {},
    onInboxLoadMore: () -> Unit = {},
    onInboxCreateReferral: () -> Unit = {},
    onInboxReferralConsumed: () -> Unit = {},
    onInboxMarkAllRead: () -> Unit = {},
    onInboxClearAll: () -> Unit = {},
    onInboxSetFeedback: (Long, String) -> Unit = { _, _ -> },
    onInboxLoadImagePreview: (Long) -> Unit = {},
    onInboxLoadAttachments: (Long) -> Unit = {},
    onInboxCloseAttachments: () -> Unit = {},
    onInboxLoadAttachmentPreview: (Long, String, String) -> Unit = { _, _, _ -> },
    onInboxCloseImagePreview: () -> Unit = {},
    onInboxPlayMedia: (Long, String, String) -> Unit = { _, _, _ -> },
    onInboxRetryMedia: () -> Unit = {},
    onInboxCloseMedia: () -> Unit = {},
) {
    NotifiqueMePwaTheme {
        Scaffold { insets ->
            val userScreen = state as? AuthScreenState.SignedIn
            var adminSection by remember { mutableStateOf("dashboard") }
            var managementSection by remember { mutableStateOf("dashboard") }
            NativePwaFrame(
                user = userScreen,
                selectedSection = when {
                    userScreen?.role == "admin" -> adminSection
                    userScreen?.role == "owner" || userScreen?.role == "reseller" -> managementSection
                    else -> "inbox"
                },
                onNavigate = { selected ->
                    when (userScreen?.role) {
                        "admin" -> {
                            adminSection = if (selected == "history" || selected == "groups") "messages" else selected
                            onAdminSectionChanged(adminSection)
                        }
                        "owner", "reseller" -> managementSection = selected
                    }
                },
                onLogout = onLogout,
            ) {
            Box(modifier = Modifier.fillMaxSize().padding(insets).imePadding()) {
                if (userScreen != null && userScreen.role == "user") {
                    NativeInboxContent(
                        state = inboxState,
                        onRefresh = onInboxRefresh,
                        onMarkRead = onInboxMarkRead,
                        onLoadMore = onInboxLoadMore,
                        onCreateReferral = onInboxCreateReferral,
                        onReferralConsumed = onInboxReferralConsumed,
                        onMarkAllRead = onInboxMarkAllRead,
                        onClearAll = onInboxClearAll,
                        onLogout = onLogout,
                        onSetFeedback = onInboxSetFeedback,
                        onLoadImagePreview = onInboxLoadImagePreview,
                        onLoadAttachments = onInboxLoadAttachments,
                        onCloseAttachments = onInboxCloseAttachments,
                        onLoadAttachmentPreview = onInboxLoadAttachmentPreview,
                        onCloseImagePreview = onInboxCloseImagePreview,
                        onPlayMedia = onInboxPlayMedia,
                        onRetryMedia = onInboxRetryMedia,
                        onCloseMedia = onInboxCloseMedia,
                        modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxSize().padding(24.dp),
                        headerContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                                    Surface(color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small) {
                                        Text("N", modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp), color = Color.White, style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("NOTIFIQUE-ME", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                                    Text("Olá, ${userScreen.name}", style = MaterialTheme.typography.bodyLarge)
                                    Text("Área do usuário", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        footerContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                notificationSettings(!userScreen.installationRevoked, userScreen.installationRegistered)
                                userScreen.installationStatus?.let { Text(it) }
                            }
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxWidth()
                            .verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small) {
                                Text("N", modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp), color = Color.White, style = MaterialTheme.typography.titleLarge)
                            }
                            Text("NOTIFIQUE-ME", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        when (val screen = state) {
                            AuthScreenState.Loading -> { CircularProgressIndicator(); Text("Verificando sessão…") }
                            AuthScreenState.Unconfigured -> Text("Este APK de desenvolvimento não possui servidor configurado.")
                            is AuthScreenState.Login -> LoginForm(screen.error, onLogin)
                            is AuthScreenState.Challenge -> ChallengeForm(screen, onAuthorize, onCancel)
                            is AuthScreenState.SignedIn -> {
                                Text("Olá, ${screen.name}", style = MaterialTheme.typography.titleLarge)
                                Text(when (screen.role) {
                                    "owner" -> "Área do proprietário"
                                    "reseller" -> "Área do revendedor"
                                    "admin" -> "Área administrativa"
                                    else -> "Área do usuário"
                                })
                                if (screen.role == "admin") {
                                    Row(modifier = Modifier.testTag("admin-navigation-row").horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (adminSection == "dashboard") Button(onClick = { adminSection = "dashboard" }) { Text("Dashboard") }
                                        else OutlinedButton(onClick = { adminSection = "dashboard" }) { Text("Dashboard") }
                                        if (adminSection == "messages") Button(onClick = { adminSection = "messages" }) { Text("Mensagens") }
                                        else OutlinedButton(onClick = { adminSection = "messages" }) { Text("Mensagens") }
                                        if (adminSection == "admin") Button(onClick = { adminSection = "admin" }) { Text("Usuários/Grupos") }
                                        else OutlinedButton(onClick = { adminSection = "admin" }) { Text("Usuários/Grupos") }
                                        if (adminSection == "schedules") Button(modifier = Modifier.testTag("admin-schedules-navigation"), onClick = { adminSection = "schedules"; onAdminSectionChanged("schedules") }) { Text("Agendamentos") }
                                        else OutlinedButton(modifier = Modifier.testTag("admin-schedules-navigation"), onClick = { adminSection = "schedules"; onAdminSectionChanged("schedules") }) { Text("Agendamentos") }
                                        if (adminSection == "logs") Button(onClick = { adminSection = "logs" }) { Text("Logs") }
                                        else OutlinedButton(onClick = { adminSection = "logs" }) { Text("Logs") }
                                        if (adminSection == "security") Button(onClick = { adminSection = "security" }) { Text("Segurança") }
                                        else OutlinedButton(onClick = { adminSection = "security" }) { Text("Segurança") }
                                        if (adminSection == "marketing") Button(onClick = { adminSection = "marketing" }) { Text("Marketing") }
                                        else OutlinedButton(onClick = { adminSection = "marketing" }) { Text("Marketing") }
                                        if (adminSection == "billing") Button(onClick = { adminSection = "billing" }) { Text("Cobrança") }
                                        else OutlinedButton(onClick = { adminSection = "billing" }) { Text("Cobrança") }
                                    }
                                    when (adminSection) {
                                        "dashboard" -> NativeDashboardContent(dashboardState, onDashboardRefresh)
                                        "messages" -> NativeMessagesContent(
                                            state = messagesState,
                                            onRefresh = onMessagesRefresh,
                                            onPreviousPage = onMessagesPreviousPage,
                                            onNextPage = onMessagesNextPage,
                                            onPurge = onMessagesPurge,
                                            onOpenDetails = onMessageDetails,
                                            onCloseDetails = onCloseMessageDetails,
                                            onOpenAttachment = onOpenAttachment,
                                            onCloseAttachmentPreview = onCloseAttachmentPreview,
                                            onHistorySearch = onMessagesSearch,
                                        )
                                        "schedules" -> NativeSchedulesContent(
                                            state = schedulesState,
                                            onRefresh = onSchedulesRefresh,
                                            onCreate = onSchedulesCreate,
                                            onUpdate = onSchedulesUpdate,
                                            onToggle = onSchedulesToggle,
                                            onDelete = onSchedulesDelete,
                                            onTimeline = onSchedulesTimeline,
                                            onCloseTimeline = onSchedulesCloseTimeline,
                                        )
                                        "logs" -> NativeLogsContent(
                                            state = logsState,
                                            onRefresh = onLogsRefresh,
                                            onPrevious = onLogsPrevious,
                                            onNext = onLogsNext,
                                        )
                                        "security" -> NativeSecurityContent(
                                            state = securityState,
                                            onRefresh = onSecurityRefresh,
                                            onRevokeDevice = onSecurityRevokeDevice,
                                            onRevokeAllDevices = onSecurityRevokeAll,
                                            onRegenerateKey = onSecurityRegenerateKey,
                                            onHideGeneratedKey = onSecurityHideGeneratedKey,
                                        )
                                        "marketing" -> NativeMarketingContent(
                                            state = marketingState,
                                            onRefresh = onMarketingRefresh,
                                            onSelectSegment = onMarketingSelectSegment,
                                            onCreateTemplate = onMarketingCreateTemplate,
                                            onDuplicateTemplate = onMarketingDuplicateTemplate,
                                            onRemoveTemplate = onMarketingRemoveTemplate,
                                            onSaveFeedback = onMarketingSaveFeedback,
                                        )
                                        "billing" -> NativeBillingContent(
                                            state = billingState,
                                            onRefresh = onBillingRefresh,
                                            onPlanCheckout = { plan -> onBillingPlanCheckout(plan) },
                                            onCreditCheckout = { pack -> onBillingCreditCheckout(pack) },
                                        )
                                        else -> NativeAdminContent(
                                            state = adminState,
                                            onRefresh = onAdminRefresh,
                                            onCreateUser = onAdminCreateUser,
                                            onUpdateUser = onAdminUpdateUser,
                                            onDeleteUser = onAdminDeleteUser,
                                            onCreateGroup = onAdminCreateGroup,
                                            onUpdateGroup = onAdminUpdateGroup,
                                            onDeleteGroup = onAdminDeleteGroup,
                                            onLoadMembers = onAdminLoadMembers,
                                            onSaveMembers = onAdminSaveMembers,
                                            onLoadUserGroups = onAdminLoadUserGroups,
                                            onSaveUserGroups = onAdminSaveUserGroups,
                                            onClearMembers = onAdminClearMembers,
                                            onSendNotification = onAdminSendNotification,
                                            onUploadAttachment = onAdminUploadAttachment,
                                            onRemoveAttachment = onAdminRemoveAttachment,
                                        )
                                    }
                                } else if (screen.role == "owner" || screen.role == "reseller") {
                                    if (managementSection == "management") NativeManagementContent(
                                            screen.role,
                                            managementState,
                                            onManagementRefresh,
                                            onManagementCreateTenant,
                                            onManagementRenewTenant,
                                            onManagementDeleteTenant,
                                            onManagementUpdateTenant,
                                            onManagementUploadLogo,
                                            onManagementSetTenantExpiry,
                                            onManagementCreateAdmin,
                                            onManagementUpdateAdmin,
                                            onManagementDeleteAdmin,
                                            onManagementResetAdminPassword,
                                        )
                                    else NativeDashboardContent(dashboardState, onDashboardRefresh)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (managementSection == "dashboard") Button(onClick = { managementSection = "dashboard" }) { Text("Dashboard") }
                                        else OutlinedButton(onClick = { managementSection = "dashboard" }) { Text("Dashboard") }
                                        if (managementSection == "management") Button(onClick = { managementSection = "management" }) { Text("Gestão") }
                                        else OutlinedButton(onClick = { managementSection = "management" }) { Text("Gestão" ) }
                                    }
                                } else {
                                    NativeDashboardContent(dashboardState, onDashboardRefresh)
                                }
                                notificationSettings(!screen.installationRevoked, screen.installationRegistered)
                                screen.installationStatus?.let { Text(it) }
                                OutlinedButton(onClick = onLogout) { Text("Sair") }
                            }
                            is AuthScreenState.Blocked -> {
                                Text(screen.message, color = MaterialTheme.colorScheme.error)
                                Button(onClick = onRetry) { Text("Tentar novamente") }
                                if (!screen.logoutPending) OutlinedButton(onClick = onLogout) { Text("Sair") }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun LoginForm(error: String?, onLogin: (String, String) -> Unit) {
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Text("Entre na sua conta", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(login, { login = it.take(254) }, label = { Text("Usuário ou e-mail") },
        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("login-id"))
    OutlinedTextField(password, { password = it.take(1024) }, label = { Text("Senha") },
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth().testTag("login-password"))
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = { val secret = password; password = ""; onLogin(login, secret) },
        enabled = login.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Entrar") }
}

@Composable
private fun ChallengeForm(state: AuthScreenState.Challenge, authorize: (String) -> Unit, cancel: () -> Unit) {
    var key by remember { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current
    Text("Autorizar aparelho", style = MaterialTheme.typography.titleLarge)
    if (state.challenge.setupRequired) {
        Text("Guarde sua chave em local seguro. Ela não será exibida novamente pelo servidor.")
        Text(state.challenge.initialAuthorizationKey ?: "Chave indisponível")
    } else Text("Informe sua chave administrativa para continuar.")
    OutlinedTextField(key, { key = it.take(64) }, label = { Text("Chave de autorização") },
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }),
        modifier = Modifier.fillMaxWidth().testTag("device-key"))
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = { val secret = key; key = ""; authorize(secret) }, enabled = key.length >= 8,
        modifier = Modifier.fillMaxWidth()) { Text("Autorizar") }
    OutlinedButton(onClick = cancel) { Text("Cancelar") }
}


@Composable
private fun NativeDashboardContent(
    state: NativeDashboardUiState,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Visão geral", style = MaterialTheme.typography.titleLarge)
        when (state) {
            NativeDashboardUiState.Hidden -> Unit
            NativeDashboardUiState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Carregando indicadores…")
                }
            }
            is NativeDashboardUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeDashboardUiState.Loaded -> {
                state.metrics.forEach { metric ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(metric.label, style = MaterialTheme.typography.bodyLarge)
                            Text(metric.value, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                    Text("Atualizar indicadores")
                }
            }
        }
    }
}


@Composable
private fun NativeManagementContent(
    managerRole: String,
    state: NativeManagementUiState,
    onRefresh: () -> Unit,
    onCreateTenant: (String, String, String, Long) -> Unit,
    onRenewTenant: (Long, Long) -> Unit,
    onDeleteTenant: (Long) -> Unit,
    onUpdateTenant: (Long, String?, String?, String?, String?, String?, String?, String?, String?) -> Unit,
    onUploadLogo: (Long, String, String, String) -> Unit,
    onSetTenantExpiry: (Long, String?) -> Unit,
    onCreateAdmin: (String, Long?, String, String, String?) -> Unit,
    onUpdateAdmin: (Long, String?, String?, Long?, String?) -> Unit,
    onDeleteAdmin: (Long) -> Unit,
    onResetAdminPassword: (Long, String) -> Unit,
) {
    var createOpen by remember { mutableStateOf(false) }
    var createName by remember { mutableStateOf("") }
    var createSlug by remember { mutableStateOf("") }
    var createPlan by remember { mutableStateOf("basic") }
    var createMonths by remember { mutableStateOf("1") }
    var renewTenantId by remember { mutableStateOf<Long?>(null) }
    var renewMonths by remember { mutableStateOf("1") }
    var deleteTenantId by remember { mutableStateOf<Long?>(null) }
    var editTenantId by remember { mutableStateOf<Long?>(null) }
    var editName by remember { mutableStateOf("") }
    var editPlan by remember { mutableStateOf("") }
    var editStatus by remember { mutableStateOf("") }
    var brandName by remember { mutableStateOf("") }
    var brandColor by remember { mutableStateOf("") }
    var supportPhone by remember { mutableStateOf("") }
    var pixKey by remember { mutableStateOf("") }
    var mercadoPagoLink by remember { mutableStateOf("") }
    var logoTenantId by remember { mutableStateOf<Long?>(null) }
    val context = LocalContext.current
    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val mimeType = resolveLogoMime(context, uri) ?: error("Tipo de imagem não identificado")
            require(mimeType in setOf("image/png", "image/jpeg", "image/webp")) { "Use PNG, JPG ou WebP" }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Não foi possível ler a imagem")
            require(bytes.isNotEmpty() && bytes.size <= 2 * 1024 * 1024) { "A logo deve ter no máximo 2 MB" }
            val filename = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "logo"
            val tenantId = logoTenantId ?: error("Cliente não selecionado")
            onUploadLogo(tenantId, filename, mimeType, Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        logoTenantId = null
    }
    var expiryTenantId by remember { mutableStateOf<Long?>(null) }
    var expiryDate by remember { mutableStateOf("") }
    var createAdminOpen by remember { mutableStateOf(false) }
    var adminName by remember { mutableStateOf("") }
    var adminTenantId by remember { mutableStateOf("") }
    var adminLogin by remember { mutableStateOf("") }
    var adminPassword by remember { mutableStateOf("") }
    var adminEmail by remember { mutableStateOf("") }
    var resetAdminId by remember { mutableStateOf<Long?>(null) }
    var resetPassword by remember { mutableStateOf("") }
    var deleteAdminId by remember { mutableStateOf<Long?>(null) }
    var editAdminId by remember { mutableStateOf<Long?>(null) }
    var editAdminName by remember { mutableStateOf("") }
    var editAdminEmail by remember { mutableStateOf("") }
    var editAdminTenantId by remember { mutableStateOf("") }
    var editAdminRole by remember { mutableStateOf("admin") }
    val firstManagedAdmin = (state as? NativeManagementUiState.Loaded)?.sections
        ?.flatMap { it.rows }
        ?.firstOrNull { it.kind == "admin" || it.kind == "reseller" }

    if (createOpen) AlertDialog(
        onDismissRequest = { createOpen = false },
        title = { Text("Novo cliente") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(createName, { createName = it }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(createSlug, { createSlug = it }, label = { Text("Slug") }, singleLine = true)
            OutlinedTextField(createPlan, { createPlan = it }, label = { Text("Plano: basic, pro ou enterprise") }, singleLine = true)
            OutlinedTextField(createMonths, { createMonths = it.filter(Char::isDigit) }, label = { Text("Meses") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        } },
        confirmButton = { Button(onClick = {
            val months = createMonths.toLongOrNull() ?: 0L
            if (createName.isNotBlank() && createSlug.isNotBlank() && createPlan in setOf("basic", "pro", "enterprise") && months > 0) {
                onCreateTenant(createName.trim(), createSlug.trim(), createPlan, months); createOpen = false
            }
        }) { Text("Criar") } },
        dismissButton = { OutlinedButton(onClick = { createOpen = false }) { Text("Cancelar") } },
    )
    renewTenantId?.let { id -> AlertDialog(
        onDismissRequest = { renewTenantId = null }, title = { Text("Renovar cliente") },
        text = { OutlinedTextField(renewMonths, { renewMonths = it.filter(Char::isDigit) }, label = { Text("Meses") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
        confirmButton = { Button(onClick = { renewMonths.toLongOrNull()?.takeIf { it > 0 }?.let { onRenewTenant(id, it); renewTenantId = null } }) { Text("Renovar") } },
        dismissButton = { OutlinedButton(onClick = { renewTenantId = null }) { Text("Cancelar") } },
    ) }
    deleteTenantId?.let { id -> AlertDialog(
        onDismissRequest = { deleteTenantId = null }, title = { Text("Remover cliente?") },
        text = { Text("A remoção rebaixa usuários vinculados e não pode ser desfeita pelo aplicativo.") },
        confirmButton = { Button(onClick = { onDeleteTenant(id); deleteTenantId = null }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remover") } },
        dismissButton = { OutlinedButton(onClick = { deleteTenantId = null }) { Text("Cancelar") } },
    ) }
    editTenantId?.let { id -> AlertDialog(
        onDismissRequest = { editTenantId = null }, title = { Text("Editar cliente") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(editName, { editName = it }, label = { Text("Nome (opcional)") }, singleLine = true)
            OutlinedTextField(editPlan, { editPlan = it }, label = { Text("Plano: basic, pro ou enterprise") }, singleLine = true)
            OutlinedTextField(editStatus, { editStatus = it }, label = { Text("Status: active, suspended ou expired") }, singleLine = true)
            OutlinedTextField(brandName, { brandName = it }, label = { Text("Nome da marca") }, singleLine = true)
            OutlinedTextField(brandColor, { brandColor = it }, label = { Text("Cor primária") }, singleLine = true)
            OutlinedTextField(supportPhone, { supportPhone = it }, label = { Text("Telefone de suporte") }, singleLine = true)
            OutlinedTextField(pixKey, { pixKey = it }, label = { Text("Chave Pix") }, singleLine = true)
            OutlinedTextField(mercadoPagoLink, { mercadoPagoLink = it }, label = { Text("Link Mercado Pago HTTPS") }, singleLine = true)
            OutlinedButton(onClick = { logoTenantId = id; logoPicker.launch("image/*") }) { Text("Selecionar logo (PNG/JPG/WebP, até 2 MB)") }
        } },
        confirmButton = { Button(onClick = {
            val plan = editPlan.trim().takeIf { it in setOf("basic", "pro", "enterprise") }
            val status = editStatus.trim().takeIf { it in setOf("active", "suspended", "expired") }
            onUpdateTenant(id, editName.trim().ifBlank { null }, plan, status, brandName.trim().ifBlank { null }, brandColor.trim().ifBlank { null }, supportPhone.trim().ifBlank { null }, pixKey.trim().ifBlank { null }, mercadoPagoLink.trim().ifBlank { null }); editTenantId = null
        }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { editTenantId = null }) { Text("Cancelar") } },
    ) }
    expiryTenantId?.let { id -> AlertDialog(
        onDismissRequest = { expiryTenantId = null }, title = { Text("Vencimento") },
        text = { OutlinedTextField(expiryDate, { expiryDate = it.take(10) }, label = { Text("Data UTC AAAA-MM-DD; vazio remove") }, singleLine = true) },
        confirmButton = { Button(onClick = {
            val value = expiryDate.trim().takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }?.plus("T00:00:00.000Z")
            if (expiryDate.isBlank() || value != null) { onSetTenantExpiry(id, value); expiryTenantId = null }
        }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { expiryTenantId = null }) { Text("Cancelar") } },
    ) }
    if (createAdminOpen) AlertDialog(
        onDismissRequest = { createAdminOpen = false }, title = { Text("Novo administrador") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(adminName, { adminName = it }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(adminTenantId, { adminTenantId = it.filter(Char::isDigit) }, label = { Text("ID do tenant") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(adminLogin, { adminLogin = it }, label = { Text("Login") }, singleLine = true)
            OutlinedTextField(adminPassword, { adminPassword = it }, label = { Text("Senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(adminEmail, { adminEmail = it }, label = { Text("E-mail opcional") }, singleLine = true)
        } },
        confirmButton = { Button(onClick = {
            val tenantId = adminTenantId.toLongOrNull()
            if (adminName.isNotBlank() && tenantId != null && adminLogin.isNotBlank() && adminPassword.length >= 4) {
                onCreateAdmin(adminName.trim(), tenantId, adminLogin.trim(), adminPassword, adminEmail.trim().ifBlank { null }); createAdminOpen = false
            }
        }) { Text("Criar") } },
        dismissButton = { OutlinedButton(onClick = { createAdminOpen = false }) { Text("Cancelar") } },
    )
    editAdminId?.let { id -> AlertDialog(
        onDismissRequest = { editAdminId = null }, title = { Text("Editar administrador") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(editAdminName, { editAdminName = it }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(editAdminEmail, { editAdminEmail = it }, label = { Text("E-mail") }, singleLine = true)
            if (managerRole == "owner") {
                OutlinedTextField(editAdminRole, { editAdminRole = it.lowercase() }, label = { Text("Perfil: admin ou reseller") }, singleLine = true)
            }
            if (editAdminRole != "reseller") {
                OutlinedTextField(editAdminTenantId, { editAdminTenantId = it.filter(Char::isDigit) }, label = { Text("ID do tenant") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        } },
        confirmButton = { Button(onClick = {
            val targetRole = editAdminRole.takeIf { managerRole == "owner" && it in setOf("admin", "reseller") }
                ?: if (managerRole == "reseller") "admin" else null
            val tenantId = editAdminTenantId.toLongOrNull().takeIf { editAdminRole != "reseller" }
            if (editAdminName.isNotBlank() && (editAdminRole == "reseller" || tenantId != null) && targetRole != null) {
                onUpdateAdmin(id, editAdminName.trim(), editAdminEmail.trim().ifBlank { null }, tenantId, targetRole)
                editAdminId = null
            }
        }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { editAdminId = null }) { Text("Cancelar") } },
    ) }
    resetAdminId?.let { id -> AlertDialog(
        onDismissRequest = { resetAdminId = null }, title = { Text("Redefinir senha") },
        text = { OutlinedTextField(resetPassword, { resetPassword = it }, label = { Text("Nova senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
        confirmButton = { Button(onClick = { if (resetPassword.length >= 4) { onResetAdminPassword(id, resetPassword); resetAdminId = null } }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { resetAdminId = null }) { Text("Cancelar") } },
    ) }
    deleteAdminId?.let { id -> AlertDialog(
        onDismissRequest = { deleteAdminId = null }, title = { Text("Remover administrador?") },
        text = { Text("O administrador será rebaixado para usuário e os dispositivos confiáveis serão revogados.") },
        confirmButton = { Button(onClick = { onDeleteAdmin(id); deleteAdminId = null }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remover") } },
        dismissButton = { OutlinedButton(onClick = { deleteAdminId = null }) { Text("Cancelar") } },
    ) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Gestão", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { createOpen = true }) { Text("Novo cliente") }
                Button(onClick = { createAdminOpen = true }) { Text("Novo admin") }
            }
        }
        when (state) {
            NativeManagementUiState.Hidden -> Unit
            NativeManagementUiState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Carregando dados autorizados…")
                }
            }
            is NativeManagementUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeManagementUiState.Loaded -> {
                firstManagedAdmin?.let { row ->
                    OutlinedButton(
                        onClick = {
                            editAdminName = row.title
                            editAdminEmail = row.detail.takeUnless { it == "Sem e-mail" } ?: ""
                            editAdminTenantId = row.tenantId?.toString() ?: ""
                            editAdminRole = row.kind.takeIf { it in setOf("admin", "reseller") } ?: "admin"
                            editAdminId = row.id
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("owner-edit-admin"),
                    ) { Text("Editar admin") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    NativeManagementMetric("Clientes", state.stats.totalTenants)
                    NativeManagementMetric("Usuários", state.stats.totalUsers)
                    NativeManagementMetric("Notificações", state.stats.totalNotifications)
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.sections.forEach { section ->
                    Text(section.title, style = MaterialTheme.typography.titleMedium)
                    if (section.rows.isEmpty()) {
                        Text("Nenhum registro disponível.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        section.rows.forEach { row ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(row.title, style = MaterialTheme.typography.titleSmall)
                                    Text(row.detail, style = MaterialTheme.typography.bodyMedium)
                                    row.meta?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    if (section.title.startsWith("Clientes")) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { editName = ""; editPlan = ""; editStatus = ""; brandName = ""; brandColor = ""; supportPhone = ""; pixKey = ""; mercadoPagoLink = ""; editTenantId = row.id }) { Text("Editar/branding") }
                                            OutlinedButton(onClick = { expiryDate = ""; expiryTenantId = row.id }) { Text("Vencimento") }
                                            OutlinedButton(onClick = { renewMonths = "1"; renewTenantId = row.id }) { Text("Renovar") }
                                            OutlinedButton(onClick = { deleteTenantId = row.id }) { Text("Remover") }
                                        }
                                    }
                                    if (row.kind == "admin" || row.kind == "reseller") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { resetPassword = ""; resetAdminId = row.id }, modifier = Modifier.fillMaxWidth()) { Text("Resetar senha") }
                                            OutlinedButton(onClick = { deleteAdminId = row.id }, modifier = Modifier.fillMaxWidth()) { Text("Remover admin") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Atualizar gestão") }
            }
        }
    }
}

@Composable
private fun NativeManagementMetric(label: String, value: Long) {
    Card(modifier = Modifier.width(110.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value.toString(), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun NativeMessagesContent(
    state: NativeMessagesUiState,
    onRefresh: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onPurge: (String, String?, String?, Int?) -> Unit,
    onOpenDetails: (Long) -> Unit,
    onCloseDetails: () -> Unit,
    onOpenAttachment: (NativeInboxAttachment) -> Unit,
    onCloseAttachmentPreview: () -> Unit,
    onHistorySearch: (String) -> Unit = {},
) {
    var purgeOpen by remember { mutableStateOf(false) }
    var purgeMode by remember { mutableStateOf("all") }
    var purgeFrom by remember { mutableStateOf("") }
    var purgeTo by remember { mutableStateOf("") }
    var purgeDays by remember { mutableStateOf("30") }
    var purgeConfirmation by remember { mutableStateOf("") }
    var purgeValidationError by remember { mutableStateOf<String?>(null) }
    var historySearch by remember { mutableStateOf("") }
    LaunchedEffect(historySearch) {
        val term = historySearch.trim()
        val applied = (state as? NativeMessagesUiState.Loaded)?.search.orEmpty()
        if (term != applied) {
            kotlinx.coroutines.delay(300)
            onHistorySearch(term)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Mensagens enviadas", style = MaterialTheme.typography.titleLarge)
        when (state) {
            NativeMessagesUiState.Hidden -> Unit
            NativeMessagesUiState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Carregando mensagens…")
                }
            }
            is NativeMessagesUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeMessagesUiState.Loaded -> {
                OutlinedTextField(
                    value = historySearch,
                    onValueChange = { historySearch = it.take(120) },
                    label = { Text("Buscar em todo o histórico") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin-history-search"),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${state.total} mensagem(ns)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRefresh, enabled = !state.pageLoading && !state.purgeLoading) { Text("Atualizar") }
                        OutlinedButton(onClick = {
                            purgeValidationError = null
                            purgeConfirmation = ""
                            purgeOpen = true
                        }, enabled = !state.pageLoading && !state.purgeLoading) { Text("Limpar enviadas") }
                    }
                }
                val pageCount = if (state.total == 0) 1 else (state.total + state.pageSize - 1) / state.pageSize
                val currentPage = if (state.total == 0) 1 else state.offset / state.pageSize + 1
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onPreviousPage,
                        enabled = !state.pageLoading && state.offset > 0,
                    ) { Text("Anterior") }
                    Text("Página $currentPage de $pageCount")
                    OutlinedButton(
                        onClick = onNextPage,
                        enabled = !state.pageLoading && state.offset + state.pageSize < state.total,
                    ) { Text("Próxima") }
                }
                if (state.pageLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Carregando página…")
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.purgeMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.selectedId != null) {
                    OutlinedButton(onClick = onCloseDetails) { Text("Voltar à lista") }
                    val selected = state.messages.firstOrNull { it.id == state.selectedId }
                    selected?.let {
                        Text(it.title, style = MaterialTheme.typography.titleMedium)
                        Text(it.content)
                        Text("Destinatários: ${it.recipientLabel}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.detailLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Consultando entregas…")
                    }
                    if (state.attachmentsLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Consultando anexos…")
                    } else if (state.attachmentsError != null) {
                        Text(state.attachmentsError, color = MaterialTheme.colorScheme.error)
                    } else if (state.attachments.isNotEmpty()) {
                        Text("Anexos", style = MaterialTheme.typography.titleSmall)
                                state.attachments.forEach { attachment ->
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(attachment.filename)
                                            attachment.mediaUrl?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                                            val isVideo = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyVideoUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            )
                                            val isAudio = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyAudioUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            ) && !isVideo
                                            val isImage = work.notifique_me.nativeapp.api.NativeMediaClient.fileKeyFromImageUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            ) != null && !isVideo && !isAudio
                                            if (isImage || isVideo || isAudio) {
                                                OutlinedButton(
                                                    onClick = { onOpenAttachment(attachment) },
                                                    modifier = Modifier.testTag("admin-history-attachment-open-${attachment.id}"),
                                                ) {
                                                    Text(when {
                                                        isImage -> "Ver imagem"
                                                        isAudio -> "Ouvir áudio"
                                                        else -> "Reproduzir vídeo"
                                                    })
                                                }
                                            } else {
                                                Text("Pré-visualização não disponível para este formato.", style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                    }
                    state.summary?.let { summary ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Resumo das entregas", style = MaterialTheme.typography.titleSmall)
                                Text("Total: ${summary.total} • Enviadas: ${summary.sent} • Lidas: ${summary.read}")
                                Text("Falhas: ${summary.failed} • Pendentes: ${summary.pending}")
                                val feedbackCounts = state.deliveries
                                    .mapNotNull { it.feedback }
                                    .groupingBy { it }
                                    .eachCount()
                                if (feedbackCounts.isNotEmpty()) {
                                    Text(
                                        "Feedback: " + feedbackCounts.entries.joinToString(" • ") { "${it.key}: ${it.value}" },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                    if (state.feedbackResponders.isNotEmpty()) {
                        Text("Quem respondeu", style = MaterialTheme.typography.titleSmall)
                        state.feedbackResponders.forEach { responder ->
                            Text(
                                "${responder.name}: ${responder.feedback}" +
                                    (responder.email?.let { " ($it)" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    state.deliveries.forEach { delivery ->
                        NativeDeliveryCard(delivery)
                    }
                    if (!state.detailLoading && state.deliveries.isEmpty() && state.summary != null) {
                        Text("Nenhuma entrega registrada para esta mensagem.")
                    }
                } else {
                    // Results are already filtered by the backend across every page.
                    val visibleMessages = state.messages
                    if (visibleMessages.isEmpty()) {
                        Text(if (state.search.isBlank()) "Você ainda não enviou mensagens." else "Nenhuma mensagem corresponde à busca.")
                    } else visibleMessages.forEach { message ->
                        NativeSentMessageCard(message, onOpenDetails, state.feedbackSummary[message.id])
                    }
                }
            }
        }
    }
    if (purgeOpen) {
        AlertDialog(
            onDismissRequest = { if ((state as? NativeMessagesUiState.Loaded)?.purgeLoading != true) purgeOpen = false },
            title = { Text("Apagar mensagens enviadas") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A operação é permanente e apaga somente suas mensagens do tenant.")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("all" to "Todas", "range" to "Período", "older_than_days" to "Antigas").forEach { (value, label) ->
                            if (purgeMode == value) Button(onClick = { purgeMode = value }) { Text(label) }
                            else OutlinedButton(onClick = { purgeMode = value }) { Text(label) }
                        }
                    }
                    if (purgeMode == "range") {
                        OutlinedTextField(value = purgeFrom, onValueChange = { purgeFrom = it }, label = { Text("De (AAAA-MM-DD)") }, singleLine = true)
                        OutlinedTextField(value = purgeTo, onValueChange = { purgeTo = it }, label = { Text("Até (AAAA-MM-DD)") }, singleLine = true)
                    }
                    if (purgeMode == "older_than_days") {
                        OutlinedTextField(value = purgeDays, onValueChange = { purgeDays = it.filter(Char::isDigit) }, label = { Text("Manter últimos dias") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                    OutlinedTextField(value = purgeConfirmation, onValueChange = { purgeConfirmation = it }, label = { Text("Digite APAGAR para confirmar") }, singleLine = true)
                    purgeValidationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val days = purgeDays.toIntOrNull()
                        purgeValidationError = when {
                            purgeConfirmation != "APAGAR" -> "Digite APAGAR para confirmar."
                            purgeMode == "range" && (purgeFrom.isBlank() || purgeTo.isBlank()) -> "Informe as duas datas."
                            purgeMode == "older_than_days" && (days == null || days !in 1..3650) -> "Informe entre 1 e 3650 dias."
                            else -> null
                        }
                        if (purgeValidationError == null) {
                            onPurge(purgeMode, purgeFrom.ifBlank { null }, purgeTo.ifBlank { null }, days)
                            purgeOpen = false
                        }
                    },
                    enabled = (state as? NativeMessagesUiState.Loaded)?.purgeLoading != true,
                ) { Text("Apagar") }
            },
            dismissButton = { TextButton(onClick = { purgeOpen = false }) { Text("Cancelar") } },
        )
    }

    val loaded = state as? NativeMessagesUiState.Loaded
    loaded?.takeIf { it.attachmentPreviewTitle != null }?.let { previewState ->
        AlertDialog(
            onDismissRequest = onCloseAttachmentPreview,
            title = { Text(previewState.attachmentPreviewTitle ?: "Anexo") },
            text = {
                when {
                    previewState.attachmentPreviewLoading -> CircularProgressIndicator(
                        modifier = Modifier.testTag("admin-history-attachment-loading"),
                    )
                    previewState.attachmentPreviewBytes != null -> NativeImagePreview(
                        previewState.attachmentPreviewBytes,
                        previewState.attachmentPreviewTitle ?: "Imagem",
                    )
                    previewState.attachmentPlayback != null -> NativeMediaPlayer(
                        previewState.attachmentPlayback,
                        previewState.attachmentPlaybackIsAudio,
                    )
                    previewState.attachmentPreviewError != null -> Text(
                        previewState.attachmentPreviewError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("admin-history-attachment-error"),
                    )
                    else -> Text("Anexo indisponível.")
                }
            },
            confirmButton = { TextButton(onClick = onCloseAttachmentPreview) { Text("Fechar") } },
        )
    }
}

@Composable
private fun NativeSentMessageCard(
    message: NativeSentMessage,
    onOpenDetails: (Long) -> Unit,
    feedbackSummary: work.notifique_me.nativeapp.auth.NativeFeedbackSummary? = null,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(message.title, style = MaterialTheme.typography.titleMedium)
            Text(message.content, maxLines = 4, style = MaterialTheme.typography.bodyMedium)
            Text("Para: ${message.recipientLabel}", style = MaterialTheme.typography.bodySmall)
            Text("Entregues: ${message.delivered} • Lidas: ${message.read} • Falhas: ${message.failed}",
                style = MaterialTheme.typography.bodySmall)
            if (message.attachmentCount > 0) Text("Anexos: ${message.attachmentCount}", style = MaterialTheme.typography.bodySmall)
            feedbackSummary?.takeIf { it.total > 0 }?.let { feedback ->
                Text(
                    "Feedback: " + feedback.counts.entries.joinToString(" • ") { "${it.key}: ${it.value}" },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            message.createdAt?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            OutlinedButton(onClick = { onOpenDetails(message.id) }, modifier = Modifier.fillMaxWidth()) {
                Text("Ver entregas e destinatários")
            }
        }
    }
}

@Composable
private fun NativeDeliveryCard(delivery: NativeDelivery) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(delivery.name, style = MaterialTheme.typography.titleSmall)
            delivery.email?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (delivery.groupNames.isNotEmpty()) {
                Text("Grupos: ${delivery.groupNames.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
            }
            val status = when {
                delivery.status == "failed" -> "Falha no envio"
                delivery.isRead -> "Lida"
                delivery.status == "sent" || delivery.status == "delivered" -> "Enviada"
                else -> delivery.status
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            delivery.feedback?.let { Text("Feedback: $it", style = MaterialTheme.typography.bodySmall) }
            delivery.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            delivery.readAt?.let { Text("Lida em: $it", style = MaterialTheme.typography.labelSmall) }
                ?: delivery.deliveredAt?.let { Text("Enviada em: $it", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

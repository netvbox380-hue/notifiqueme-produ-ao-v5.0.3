@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Shield
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.auth.nativeScheduleDisplayDate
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
import work.notifique_me.nativeapp.auth.NativeManagementRow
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
import work.notifique_me.nativeapp.auth.NativeOwnerTenantsState
import work.notifique_me.nativeapp.auth.NativeOwnerTenantsViewModel
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState
import work.notifique_me.nativeapp.auth.NativeStickersViewModel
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
    private val pendingOpenDelivery = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Release builds keep FLAG_SECURE (screencap/screen recording blocked). Debug builds
        // omit it so the CI homologation pipeline can capture real device screenshots.
        if (!BuildConfig.DEBUG) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        NativeNotificationChannels.ensure(applicationContext)
        captureNotificationIntent(intent)
        enableEdgeToEdge()
        setContent {
            val openDeliveryId by pendingOpenDelivery.collectAsStateWithLifecycle()
            NotifiqueMeApp(
                openDeliveryId = openDeliveryId,
                onOpenDeliveryConsumed = { pendingOpenDelivery.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationIntent(intent)
    }

    private fun captureNotificationIntent(intent: Intent?) {
        val deliveryId = intent?.getLongExtra(NativeNotificationChannels.EXTRA_OPEN_DELIVERY_ID, -1L) ?: -1L
        if (deliveryId > 0L) {
            pendingOpenDelivery.value = deliveryId
        }
    }
}

@Composable
private fun NotifiqueMeApp(
    openDeliveryId: Long? = null,
    onOpenDeliveryConsumed: () -> Unit = {},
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
    referralsModel: work.notifique_me.nativeapp.auth.NativeReferralsViewModel = viewModel(),
    ownerTenantsModel: NativeOwnerTenantsViewModel = viewModel(),
    stickersModel: NativeStickersViewModel = viewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val shellInfo by model.shellState.collectAsStateWithLifecycle()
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
    val referralsState by referralsModel.state.collectAsStateWithLifecycle()
    val ownerTenantsState by ownerTenantsModel.state.collectAsStateWithLifecycle()
    val stickersState by stickersModel.state.collectAsStateWithLifecycle()
    val ownerTenants = (ownerTenantsState as? NativeOwnerTenantsState.Loaded)?.tenants.orEmpty()
    var ownerTenantId by rememberSaveable { mutableStateOf<Long?>(null) }
    var composePrefillUserId by rememberSaveable { mutableStateOf<Long?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    DisposableEffect(billingModel, model, context) {
        billingModel.onCheckoutUrl = { raw ->
            val uri = runCatching { Uri.parse(raw) }.getOrNull()
            if (uri != null && uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            }
        }
        billingModel.onBrandingUpdated = { model.refreshShell() }
        onDispose {
            billingModel.onCheckoutUrl = null
            billingModel.onBrandingUpdated = null
        }
    }

    val signedInUser = state as? AuthScreenState.SignedIn
    val signedInRole = signedInUser?.role
    val signedInIdentity = signedInUser?.let { "${it.userId}:${it.role}" }

    DisposableEffect(adminModel, messagesModel, signedInRole, ownerTenantId) {
        adminModel.onNotificationSent = {
            if (signedInRole == "owner") messagesModel.refresh(ownerTenantId)
            else messagesModel.refresh()
        }
        onDispose { adminModel.onNotificationSent = null }
    }

    // Inbox refresh depends on account identity/role, not transient installation-status
    // messages. This prevents unrelated auth UI updates from issuing duplicate API requests.
    val inboxIdentity = signedInUser?.copy(installationStatus = null)
    LaunchedEffect(signedInIdentity) {
        if (signedInUser != null && !signedInUser.installationRevoked) {
            model.ensureInstallationRegistered(forceTokenSync = true)
        }
    }
    LaunchedEffect(inboxIdentity) {
        if (inboxIdentity?.role == "user" || inboxIdentity?.role == "admin") {
            NativeInboxSyncScheduler.ensurePeriodic(context)
            inboxModel.refresh()
        } else {
            NativeInboxSyncScheduler.cancelPeriodic(context)
            inboxModel.clear()
        }
    }
    LaunchedEffect(signedInRole, openDeliveryId) {
        if ((signedInRole == "user" || signedInRole == "admin") && openDeliveryId != null) {
            inboxModel.refresh()
        }
    }
    // Live wake-up when an FCM hint arrives while the app is open in foreground.
    LaunchedEffect(signedInRole) {
        if (signedInRole != "user" && signedInRole != "admin") return@LaunchedEffect
        NativeInboxLiveEvents.events.collect {
            inboxModel.refresh(alertOnNew = true)
        }
    }
    // Lightweight foreground polling fallback (mirrors PWA's 15s active check).
    // Pauses while fullscreen video/audio/image media is actively open so playback is never interrupted.
    LaunchedEffect(signedInIdentity) {
        if (signedInRole != "user" && signedInRole != "admin") return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(20_000L)
            val currentInbox = inboxModel.state.value as? NativeInboxUiState.Loaded
            val mediaDialogOpen = currentInbox != null && (
                currentInbox.playbackDeliveryId != null ||
                    currentInbox.previewDeliveryId != null ||
                    currentInbox.attachmentsDeliveryId != null
                )
            if (!mediaDialogOpen && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                inboxModel.refresh(alertOnNew = true)
            }
        }
    }
    LaunchedEffect(signedInIdentity) {
        if (signedInRole in setOf("admin", "owner", "reseller")) model.refreshDashboard()
        else model.clearDashboard()
    }
    // Brand, plan strip and plan-gated navigation come from tenant.getSubscription,
    // exactly like DashboardLayout.tsx in the PWA.
    LaunchedEffect(signedInIdentity) {
        if (signedInRole != null && signedInRole != "user") model.refreshShell() else model.clearShell()
    }
    // PWA Notifications.tsx / Schedule.tsx: the owner picks a tenant (default: the first
    // one returned by superadmin.listTenants) and every procedure receives that tenantId.
    LaunchedEffect(signedInIdentity) {
        ownerTenantId = null
        composePrefillUserId = null
        if (signedInRole == "owner") ownerTenantsModel.refresh() else ownerTenantsModel.clear()
    }
    LaunchedEffect(ownerTenantsState, signedInRole) {
        if (signedInRole == "owner" && ownerTenantId == null) {
            ownerTenantId = ownerTenants.firstOrNull()?.id
        }
    }
    LaunchedEffect(signedInIdentity, ownerTenantId) {
        when {
            signedInRole == "admin" -> messagesModel.refresh()
            signedInRole == "owner" && ownerTenantId != null -> messagesModel.refresh(ownerTenantId)
            else -> messagesModel.clear()
        }
    }
    LaunchedEffect(signedInIdentity) {
        if (signedInRole == "owner" || signedInRole == "reseller") {
            managementModel.refresh(requireNotNull(signedInRole))
        } else {
            managementModel.clear()
        }
    }
    LaunchedEffect(signedInIdentity, ownerTenantId) {
        NativeAuthenticatedMediaCache.clear()
    }
    LaunchedEffect(signedInIdentity, ownerTenantId) {
        // The composer is reachable from Conversas for admin and owner; the owner variant sends
        // to the selected tenant's admins, so it needs the tenant id before loading destinations.
        when {
            signedInRole == "admin" -> {
                adminModel.refresh()
                stickersModel.refresh()
            }
            signedInRole == "owner" && ownerTenantId != null -> {
                adminModel.refresh(ownerTenantId)
                stickersModel.refresh(ownerTenantId)
            }
            else -> {
                adminModel.clear()
                stickersModel.clear()
            }
        }
    }
    LaunchedEffect(signedInIdentity, ownerTenantId) {
        when {
            signedInRole == "admin" -> schedulesModel.refresh()
            signedInRole == "owner" && ownerTenantId != null -> schedulesModel.refresh(ownerTenantId)
            else -> schedulesModel.clear()
        }
    }
    LaunchedEffect(signedInIdentity) {
        if (signedInRole == "admin") logsModel.refresh() else logsModel.clear()
    }
    LaunchedEffect(signedInIdentity) {
        // Security is available to every protected admin profile (admin, owner, reseller).
        if (signedInRole in setOf("admin", "owner", "reseller")) securityModel.refresh() else securityModel.clear()
    }
    LaunchedEffect(signedInIdentity, ownerTenantId) {
        // marketing.list supports owner (global templates) and admin; reseller has its own area.
        if (signedInRole == "admin" || signedInRole == "owner") {
            marketingModel.refresh(signedInRole, if (signedInRole == "owner") ownerTenantId else null)
        } else marketingModel.clear()
    }
    LaunchedEffect(signedInIdentity) {
        // tenant.getSubscription returns the super-admin shell for owner; billing.* stays admin-only.
        if (signedInRole == "admin" || signedInRole == "owner") billingModel.refresh() else billingModel.clear()
    }
    LaunchedEffect(signedInIdentity) {
        if (signedInRole == "admin") referralsModel.refresh() else referralsModel.clear()
    }
    LaunchedEffect(inboxState) {
        if (inboxState is NativeInboxUiState.SessionExpired) model.restore()
    }

    DisposableEffect(lifecycleOwner, model, inboxModel, messagesModel, managementModel, adminModel, schedulesModel, logsModel, securityModel, marketingModel, billingModel, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    // Revalidate silently in the background so returning from system file/image
                    // pickers never unmounts the signed-in UI or wipes unsaved composer attachments.
                    model.revalidateIfSignedIn()
                    // Re-check installation/FCM binding on resume so devices signed in before FCM
                    // was enabled on the backend bind their push token automatically without re-login.
                    model.ensureInstallationRegistered(forceTokenSync = false)
                    when ((model.state.value as? AuthScreenState.SignedIn)?.role) {
                        "user" -> inboxModel.refresh(alertOnNew = true)
                        "admin" -> {
                            inboxModel.refresh(alertOnNew = true)
                            messagesModel.refresh()
                        }
                        "owner" -> ownerTenantId?.let { messagesModel.refresh(it) }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    // The visible Inbox has had the foreground opportunity to load first.
                    // Background reconciliation now owns notification watermark advancement.
                    val activeRole = (model.state.value as? AuthScreenState.SignedIn)?.role
                    if (activeRole == "user" || activeRole == "admin") {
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
                        if (active.get() && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            when (val current = model.state.value) {
                                is AuthScreenState.Blocked -> model.restore()
                                is AuthScreenState.SignedIn -> if (current.isOfflineCached) model.revalidateIfSignedIn()
                                else -> Unit
                            }
                        }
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
        onLogout = {
            ownerTenantId = null
            composePrefillUserId = null
            onOpenDeliveryConsumed()
            ownerTenantsModel.clear()
            model.clearDashboard()
            inboxModel.clear()
            messagesModel.clear()
            managementModel.clear()
            adminModel.clear()
            schedulesModel.clear()
            logsModel.clear()
            securityModel.clear()
            marketingModel.clear()
            billingModel.clear()
            referralsModel.clear()
            stickersModel.clear()
            NativeAuthenticatedMediaCache.clear()
            model.clearShell()
            model.logout()
        },
        notificationSettings = { canRegister, isRegistered ->
            NativeNotificationSettings(
                canRegister = canRegister,
                isRegistered = isRegistered,
                onPermissionGranted = { model.ensureInstallationRegistered(forceTokenSync = true) },
            )
        },
        inboxState = inboxState,
        dashboardState = dashboardState,
        messagesState = messagesState,
        managementState = managementState,
        adminState = adminState,
        onMessagesRefresh = {
            when (signedInRole) {
                "owner" -> messagesModel.refresh(ownerTenantId)
                else -> messagesModel.refresh()
            }
        },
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
        onManagementCreateAdmin = { name, tenantId, login, password, email, targetRole -> signedInRole?.let { managementModel.createAdmin(it, name, tenantId, login, password, email, targetRole) } },
        onManagementUpdateAdmin = { id, name, email, tenantId, targetRole -> signedInRole?.let { managementModel.updateAdmin(it, id, name, email, tenantId, targetRole) } },
        onManagementDeleteAdmin = { id -> signedInRole?.let { managementModel.deleteAdmin(it, id) } },
        onManagementResetAdminPassword = { id, password -> signedInRole?.let { managementModel.resetAdminPassword(it, id, password) } },
        onManagementError = managementModel::reportError,
        onAdminRefresh = {
            if (signedInRole == "owner") adminModel.refresh(ownerTenantId)
            else adminModel.refresh()
        },
        onAdminCreateUser = adminModel::createUser,
        onAdminUpdateUser = adminModel::updateUser,
        onAdminResetUserPassword = adminModel::resetUserPassword,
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
        onAdminUploadAttachmentWithMeta = adminModel::uploadAttachmentWithMeta,
        onAdminUploadUri = adminModel::uploadUriAttachment,
        onAdminUploadImage = adminModel::uploadImageAttachment,
        onAdminRestoreOriginalAttachment = adminModel::restoreOriginalAttachment,
        onAdminRemoveAttachment = adminModel::removeAttachment,
        onAdminUploadError = adminModel::reportUploadError,
        stickersState = stickersState,
        onStickersRefresh = {
            if (signedInRole == "owner") stickersModel.refresh(ownerTenantId)
            else stickersModel.refresh()
        },
        onStickersLoadBytes = stickersModel::ensureStickerBytes,
        onStickersCreate = { name, category, mimeType, bytes, hasTransparency, onDone ->
            stickersModel.createSticker(
                name = name,
                category = category,
                mimeType = mimeType,
                bytes = bytes,
                hasTransparency = hasTransparency,
                tenantId = if (signedInRole == "owner") ownerTenantId else null,
                onComplete = onDone,
            )
        },
        onStickersRename = { id, newName -> stickersModel.renameSticker(id, newName) },
        onStickersDelete = stickersModel::deleteSticker,
        onStickersPrepareAttachment = { sticker, onReady ->
            stickersModel.prepareAttachment(
                sticker = sticker,
                tenantId = if (signedInRole == "owner") ownerTenantId else null,
            ) { result ->
                result.onSuccess { attachment -> adminModel.attachPreparedSticker(attachment) }
                onReady(result)
            }
        },
        schedulesState = schedulesState,
        onSchedulesRefresh = {
            when (signedInRole) {
                "owner" -> schedulesModel.refresh(ownerTenantId)
                else -> schedulesModel.refresh()
            }
        },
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
        onMarketingRefresh = {
            if (signedInRole == "admin" || signedInRole == "owner") {
                marketingModel.refresh(signedInRole, if (signedInRole == "owner") ownerTenantId else null)
            }
        },
        onMarketingSelectSegment = marketingModel::selectFeedbackSegment,
        onMarketingCreateTemplate = marketingModel::createTemplate,
        onMarketingDuplicateTemplate = marketingModel::duplicateTemplate,
        onMarketingRemoveTemplate = marketingModel::removeTemplate,
        onMarketingSaveFeedback = marketingModel::saveFeedback,
        onMarketingSelectAdmin = marketingModel::selectAdmin,
        onMarketingSaveAdminSegments = marketingModel::saveAdminSegments,
        onMarketingInstallDefaultFeedbackPresets = marketingModel::installDefaultFeedbackPresets,
        billingState = billingState,
        onBillingRefresh = billingModel::refresh,
        onBillingPlanCheckout = billingModel::createPlanCheckout,
        onBillingCreditCheckout = billingModel::createCreditCheckout,
        onBillingUpdateBranding = billingModel::updateBranding,
        onBillingUploadLogo = billingModel::uploadLogo,
        onBillingBrandingError = billingModel::reportError,
        shellInfo = shellInfo,
        referralsState = referralsState,
        onReferralsRefresh = referralsModel::refresh,
        onReferralsConfirmManual = referralsModel::confirmManual,
        onReferralsCancelManual = referralsModel::cancelManual,
        onReferralsSetRewardStatus = referralsModel::setRewardStatus,
        prefillUserId = composePrefillUserId,
        onSetPrefillUserId = { composePrefillUserId = it },
        ownerTenants = ownerTenants,
        selectedTenantId = ownerTenantId,
        onSelectTenant = { ownerTenantId = it },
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
        focusDeliveryId = openDeliveryId,
        onFocusDeliveryConsumed = onOpenDeliveryConsumed,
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
    onManagementCreateAdmin: (String, Long?, String, String, String?, String) -> Unit = { _, _, _, _, _, _ -> },
    onManagementUpdateAdmin: (Long, String?, String?, Long?, String?) -> Unit = { _, _, _, _, _ -> },
    onManagementDeleteAdmin: (Long) -> Unit = {},
    onManagementResetAdminPassword: (Long, String) -> Unit = { _, _ -> },
    onManagementError: (String) -> Unit = {},
    onAdminRefresh: () -> Unit = {},
    onAdminCreateUser: (String, String, String, String?, Long?) -> Unit = { _, _, _, _, _ -> },
    onAdminUpdateUser: (Long, String, String?, Boolean?, String?) -> Unit = { _, _, _, _, _ -> },
    onAdminResetUserPassword: (Long, String) -> Unit = { _, _ -> },
    onAdminDeleteUser: (Long) -> Unit = {},
    onAdminCreateGroup: (String, String?) -> Unit = { _, _ -> },
    onAdminUpdateGroup: (Long, String, String?) -> Unit = { _, _, _ -> },
    onAdminDeleteGroup: (Long) -> Unit = {},
    onAdminLoadMembers: (Long) -> Unit = {},
    onAdminSaveMembers: (Long, Set<Long>) -> Unit = { _, _ -> },
    onAdminLoadUserGroups: (Long) -> Unit = {},
    onAdminSaveUserGroups: (Long, Set<Long>) -> Unit = { _, _ -> },
    onAdminClearMembers: () -> Unit = {},
    onAdminSendNotification: (String, String, String, Set<Long>, String, List<work.notifique_me.nativeapp.auth.NativeAdminAttachment>, String) -> Unit = { _, _, _, _, _, _, _ -> },
    onAdminUploadAttachment: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    onAdminUploadAttachmentWithMeta: (String, String, ByteArray, ByteArray?, Long?, String?) -> Unit = { name, mime, bytes, _, _, _ -> onAdminUploadAttachment(name, mime, bytes) },
    onAdminUploadUri: (Uri, String, String, Long, ByteArray?, Long?) -> Unit = { _, _, _, _, _, _ -> },
    onAdminUploadImage: (String, String, ByteArray, Long?, Boolean) -> Unit = { _, _, _, _, _ -> },
    onAdminRestoreOriginalAttachment: (Long) -> Unit = {},
    onAdminRemoveAttachment: (Long) -> Unit = {},
    onAdminUploadError: (String) -> Unit = {},
    stickersState: NativeStickersUiState = NativeStickersUiState(),
    onStickersRefresh: () -> Unit = {},
    onStickersLoadBytes: (String) -> Unit = {},
    onStickersCreate: (String, String, String, ByteArray, Boolean, (Result<NativePersonalSticker>) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    onStickersRename: (Long, String) -> Unit = { _, _ -> },
    onStickersDelete: (Long) -> Unit = {},
    onStickersPrepareAttachment: (NativePersonalSticker, (Result<work.notifique_me.nativeapp.auth.NativeAdminAttachment>) -> Unit) -> Unit = { _, _ -> },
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
    onMarketingSelectAdmin: (Long) -> Unit = {},
    onMarketingSaveAdminSegments: (Long, Set<String>) -> Unit = { _, _ -> },
    onMarketingInstallDefaultFeedbackPresets: () -> Unit = {},
    onBillingRefresh: () -> Unit = {},
    onBillingPlanCheckout: (String) -> Unit = {},
    onBillingCreditCheckout: (String) -> Unit = {},
    onBillingUpdateBranding: (String?, String?, String?, String?, String?) -> Unit = { _, _, _, _, _ -> },
    onBillingUploadLogo: (String, String, String) -> Unit = { _, _, _ -> },
    onBillingBrandingError: (String) -> Unit = {},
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
    shellInfo: NativeShellInfo? = null,
    referralsState: work.notifique_me.nativeapp.auth.NativeReferralsUiState = work.notifique_me.nativeapp.auth.NativeReferralsUiState.Hidden,
    onReferralsRefresh: () -> Unit = {},
    onReferralsConfirmManual: (Long, String, Int?, String?) -> Unit = { _, _, _, _ -> },
    onReferralsCancelManual: (Long, String?) -> Unit = { _, _ -> },
    onReferralsSetRewardStatus: (Long, String, String?) -> Unit = { _, _, _ -> },
    prefillUserId: Long? = null,
    onSetPrefillUserId: (Long?) -> Unit = {},
    ownerTenants: List<NativeOwnerTenant> = emptyList(),
    selectedTenantId: Long? = null,
    onSelectTenant: (Long) -> Unit = {},
    onNavigate: (NativePage) -> Unit = {},
    focusDeliveryId: Long? = null,
    onFocusDeliveryConsumed: () -> Unit = {},
) {
    NotifiqueMePwaTheme {
        Scaffold { insets ->
            val user = state as? AuthScreenState.SignedIn
            if (user != null && user.role == "user") {
                // /my-notifications is rendered without the dashboard shell in the PWA.
                Box(Modifier.fillMaxSize().background(Pwa.Background).padding(insets)) {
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
                        focusDeliveryId = focusDeliveryId,
                        onFocusDeliveryConsumed = onFocusDeliveryConsumed,
                        modifier = Modifier.fillMaxSize(),
                        footerContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                notificationSettings(!user.installationRevoked, user.installationRegistered)
                                user.installationStatus?.let { PwaText(it, style = Pwa.BodyXs, color = Pwa.MutedForeground) }
                            }
                        },
                    )
                }
                return@Scaffold
            }
            val landing = if (user != null) nativeLandingPage(user.role) else NativePage.Dashboard
            val adminUnreadCount = if (user?.role == "admin") {
                (inboxState as? NativeInboxUiState.Loaded)?.unreadCount ?: 0
            } else 0
            var currentPage by rememberSaveable(user?.userId, user?.role) { mutableStateOf(landing) }
            var adminInboxAutoRedirected by rememberSaveable(user?.userId) { mutableStateOf(false) }
            val navItems = nativeNavItems(user?.role ?: "", shellInfo, unreadInboxCount = adminUnreadCount)
            val navigateTo: (NativePage) -> Unit = { target ->
                currentPage = target
                onNavigate(target)
            }
            LaunchedEffect(user?.userId, user?.role, focusDeliveryId) {
                if (user?.role == "admin" && focusDeliveryId != null) {
                    adminInboxAutoRedirected = true
                    currentPage = NativePage.Inbox
                }
            }
            LaunchedEffect(user?.userId, user?.role, adminUnreadCount) {
                if (user?.role != "admin") return@LaunchedEffect
                if (adminUnreadCount == 0) {
                    adminInboxAutoRedirected = false
                } else if (!adminInboxAutoRedirected && currentPage == landing) {
                    adminInboxAutoRedirected = true
                    currentPage = NativePage.Inbox
                }
            }
            LaunchedEffect(user?.userId, user?.role, navItems) {
                if (user != null && navItems.none { it.page == currentPage }) {
                    currentPage = navItems.firstOrNull()?.page ?: landing
                }
            }
            BackHandler(enabled = user != null && currentPage != landing) { currentPage = landing }
            NativePwaFrame(
                user = user,
                navItems = navItems,
                selected = currentPage,
                info = shellInfo,
                onNavigate = navigateTo,
                onLogout = onLogout,
                fullscreen = currentPage == NativePage.Messages,
                unreadInboxCount = adminUnreadCount,
                onOpenInbox = if (user?.role == "admin") ({ navigateTo(NativePage.Inbox) }) else null,
            ) { window ->
                Box(Modifier.fillMaxSize().padding(insets)) {
                    if (user == null) {
                        NativeSignedOutContent(state, onLogin, onAuthorize, onCancel, onRetry, onLogout)
                    } else {
                        NativeSignedInContent(
                            page = currentPage,
                            user = user,
                            window = window,
                            dashboardState = dashboardState,
                            messagesState = messagesState,
                            managementState = managementState,
                            adminState = adminState,
                            schedulesState = schedulesState,
                            logsState = logsState,
                            securityState = securityState,
                            marketingState = marketingState,
                            billingState = billingState,
                            shellInfo = shellInfo,
                            referralsState = referralsState,
                            ownerTenants = ownerTenants,
                            selectedTenantId = selectedTenantId,
                            onSelectTenant = onSelectTenant,
                            stickersState = stickersState,
                            inboxState = inboxState,
                            notificationSettings = notificationSettings,
                            actions = NativeAppActions(
                                onMessagesRefresh = onMessagesRefresh,
                                onMessagesPreviousPage = onMessagesPreviousPage,
                                onMessagesNextPage = onMessagesNextPage,
                                onMessagesPurge = onMessagesPurge,
                                onMessagesSearch = onMessagesSearch,
                                onMessageDetails = onMessageDetails,
                                onCloseMessageDetails = onCloseMessageDetails,
                                onOpenAttachment = onOpenAttachment,
                                onCloseAttachmentPreview = onCloseAttachmentPreview,
                                onDashboardRefresh = onDashboardRefresh,
                                onManagementRefresh = onManagementRefresh,
                                onManagementCreateTenant = onManagementCreateTenant,
                                onManagementRenewTenant = onManagementRenewTenant,
                                onManagementDeleteTenant = onManagementDeleteTenant,
                                onManagementUpdateTenant = onManagementUpdateTenant,
                                onManagementUploadLogo = onManagementUploadLogo,
                                onManagementSetTenantExpiry = onManagementSetTenantExpiry,
                                onManagementCreateAdmin = onManagementCreateAdmin,
                                onManagementUpdateAdmin = onManagementUpdateAdmin,
                                onManagementDeleteAdmin = onManagementDeleteAdmin,
                                onManagementResetAdminPassword = onManagementResetAdminPassword,
                                onManagementError = onManagementError,
                                onAdminRefresh = onAdminRefresh,
                                onAdminCreateUser = onAdminCreateUser,
                                onAdminUpdateUser = onAdminUpdateUser,
                                onAdminResetUserPassword = onAdminResetUserPassword,
                                onAdminDeleteUser = onAdminDeleteUser,
                                onAdminCreateGroup = onAdminCreateGroup,
                                onAdminUpdateGroup = onAdminUpdateGroup,
                                onAdminDeleteGroup = onAdminDeleteGroup,
                                onAdminLoadMembers = onAdminLoadMembers,
                                onAdminSaveMembers = onAdminSaveMembers,
                                onAdminLoadUserGroups = onAdminLoadUserGroups,
                                onAdminSaveUserGroups = onAdminSaveUserGroups,
                                onAdminClearMembers = onAdminClearMembers,
                                onAdminSendNotification = onAdminSendNotification,
                                onAdminUploadAttachment = onAdminUploadAttachment,
                                onAdminUploadAttachmentWithMeta = onAdminUploadAttachmentWithMeta,
                                onAdminUploadUri = onAdminUploadUri,
                                onAdminUploadImage = onAdminUploadImage,
                                onAdminRestoreOriginalAttachment = onAdminRestoreOriginalAttachment,
                                onAdminRemoveAttachment = onAdminRemoveAttachment,
                                onAdminUploadError = onAdminUploadError,
                                onStickersRefresh = onStickersRefresh,
                                onStickersLoadBytes = onStickersLoadBytes,
                                onStickersCreate = onStickersCreate,
                                onStickersRename = onStickersRename,
                                onStickersDelete = onStickersDelete,
                                onStickersPrepareAttachment = onStickersPrepareAttachment,
                                onSchedulesRefresh = onSchedulesRefresh,
                                onSchedulesCreate = onSchedulesCreate,
                                onSchedulesUpdate = onSchedulesUpdate,
                                onSchedulesToggle = onSchedulesToggle,
                                onSchedulesDelete = onSchedulesDelete,
                                onSchedulesTimeline = onSchedulesTimeline,
                                onSchedulesCloseTimeline = onSchedulesCloseTimeline,
                                onLogsRefresh = onLogsRefresh,
                                onLogsPrevious = onLogsPrevious,
                                onLogsNext = onLogsNext,
                                onSecurityRefresh = onSecurityRefresh,
                                onSecurityRevokeDevice = onSecurityRevokeDevice,
                                onSecurityRevokeAll = onSecurityRevokeAll,
                                onSecurityRegenerateKey = onSecurityRegenerateKey,
                                onSecurityHideGeneratedKey = onSecurityHideGeneratedKey,
                                onMarketingRefresh = onMarketingRefresh,
                                onMarketingSelectSegment = onMarketingSelectSegment,
                                onMarketingCreateTemplate = onMarketingCreateTemplate,
                                onMarketingDuplicateTemplate = onMarketingDuplicateTemplate,
                                onMarketingRemoveTemplate = onMarketingRemoveTemplate,
                                onMarketingSaveFeedback = onMarketingSaveFeedback,
                                onMarketingSelectAdmin = onMarketingSelectAdmin,
                                onMarketingSaveAdminSegments = onMarketingSaveAdminSegments,
                                onMarketingInstallDefaultFeedbackPresets = onMarketingInstallDefaultFeedbackPresets,
                                onBillingRefresh = onBillingRefresh,
                                onBillingPlanCheckout = onBillingPlanCheckout,
                                onBillingCreditCheckout = onBillingCreditCheckout,
                                onBillingUpdateBranding = onBillingUpdateBranding,
                                onBillingUploadLogo = onBillingUploadLogo,
                                onBillingBrandingError = onBillingBrandingError,
                                onAdminSectionChanged = onAdminSectionChanged,
                                onReferralsRefresh = onReferralsRefresh,
                                onReferralsConfirmManual = onReferralsConfirmManual,
                                onReferralsCancelManual = onReferralsCancelManual,
                                onReferralsSetRewardStatus = onReferralsSetRewardStatus,
                                onComposeForUser = { uid ->
                                    onSetPrefillUserId(uid)
                                    navigateTo(NativePage.Messages)
                                },
                                prefillUserId = prefillUserId,
                                onPrefillConsumed = { onSetPrefillUserId(null) },
                                onNavigate = navigateTo,
                                onInboxRefresh = onInboxRefresh,
                                onInboxMarkRead = onInboxMarkRead,
                                onInboxLoadMore = onInboxLoadMore,
                                onInboxMarkAllRead = onInboxMarkAllRead,
                                onInboxClearAll = onInboxClearAll,
                                onInboxSetFeedback = onInboxSetFeedback,
                                onInboxLoadImagePreview = onInboxLoadImagePreview,
                                onInboxLoadAttachments = onInboxLoadAttachments,
                                onInboxCloseAttachments = onInboxCloseAttachments,
                                onInboxLoadAttachmentPreview = onInboxLoadAttachmentPreview,
                                onInboxCloseImagePreview = onInboxCloseImagePreview,
                                onInboxPlayMedia = onInboxPlayMedia,
                                onInboxRetryMedia = onInboxRetryMedia,
                                onInboxCloseMedia = onInboxCloseMedia,
                                onInboxLogout = onLogout,
                                focusDeliveryId = focusDeliveryId,
                                onFocusDeliveryConsumed = onFocusDeliveryConsumed,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** Brand block shown above the login card (PWA login card has no shell). */
@Composable
private fun NativeUserHeader(
    user: AuthScreenState.SignedIn,
    notificationSettings: @Composable (Boolean, Boolean) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.pwa_logo),
            contentDescription = null,
            modifier = Modifier.size(42.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            PwaText("NOTIFIQUE-ME", style = Pwa.H3, color = Pwa.Primary)
            PwaText("Olá, ${user.name.nativeDisplay("Usuário")}", style = Pwa.BodySm)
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
internal fun NativeManagementContent(
    managerRole: String,
    state: NativeManagementUiState,
    onlyAdmins: Boolean = false,
    onRefresh: () -> Unit,
    onCreateTenant: (String, String, String, Long) -> Unit,
    onRenewTenant: (Long, Long) -> Unit,
    onDeleteTenant: (Long) -> Unit,
    onUpdateTenant: (Long, String?, String?, String?, String?, String?, String?, String?, String?) -> Unit,
    onUploadLogo: (Long, String, String, String) -> Unit,
    onSetTenantExpiry: (Long, String?) -> Unit,
    onCreateAdmin: (String, Long?, String, String, String?, String) -> Unit,
    onUpdateAdmin: (Long, String?, String?, Long?, String?) -> Unit,
    onDeleteAdmin: (Long) -> Unit,
    onResetAdminPassword: (Long, String) -> Unit,
    onError: (String) -> Unit = {},
) {
    var search by remember { mutableStateOf("") }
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
    var dialogValidationError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val targetTenantId = logoTenantId
        logoTenantId = null
        if (uri == null || targetTenantId == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val mimeType = resolveLogoMime(context, uri) ?: error("Use uma imagem PNG, JPG ou WebP.")
                    require(mimeType in setOf("image/png", "image/jpeg", "image/webp")) { "Use PNG, JPG ou WebP." }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Não foi possível ler a imagem.")
                    require(bytes.isNotEmpty() && bytes.size <= 2 * 1024 * 1024) { "A logo deve ter no máximo 2 MB." }
                    val filename = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "logo.png"
                    Triple(filename, mimeType, Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
            }
            result.onSuccess { (filename, mimeType, b64) -> onUploadLogo(targetTenantId, filename, mimeType, b64) }
                .onFailure { err -> onError(err.message ?: "Falha ao carregar logo.") }
        }
    }
    var expiryTenantId by remember { mutableStateOf<Long?>(null) }
    var expiryDate by remember { mutableStateOf("") }
    var createAdminOpen by remember { mutableStateOf(false) }
    var adminName by remember { mutableStateOf("") }
    var adminTenantId by remember { mutableStateOf("") }
    var adminLogin by remember { mutableStateOf("") }
    var adminPassword by remember { mutableStateOf("") }
    var adminEmail by remember { mutableStateOf("") }
    var adminRole by remember { mutableStateOf("admin") }
    var resetAdminId by remember { mutableStateOf<Long?>(null) }
    var resetPassword by remember { mutableStateOf("") }
    var deleteAdminId by remember { mutableStateOf<Long?>(null) }
    var editAdminId by remember { mutableStateOf<Long?>(null) }
    var editAdminName by remember { mutableStateOf("") }
    var editAdminEmail by remember { mutableStateOf("") }
    var editAdminTenantId by remember { mutableStateOf("") }
    var editAdminRole by remember { mutableStateOf("admin") }
    val loadedTenants = (state as? NativeManagementUiState.Loaded)?.sections
        ?.firstOrNull { it.title.startsWith("Clientes") }?.rows.orEmpty()
    if (createOpen) AlertDialog(
        onDismissRequest = { createOpen = false; dialogValidationError = null },
        title = { Text("Novo cliente") },
        text = { Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(createName, { createName = it; dialogValidationError = null }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(createSlug, { createSlug = it; dialogValidationError = null }, label = { Text("Slug") }, singleLine = true)
            Text("Plano", style = MaterialTheme.typography.labelMedium)
            PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                listOf("basic" to "Starter", "pro" to "Pro", "enterprise" to "Business").forEach { (id, label) ->
                    if (createPlan == id) PwaPrimaryButton(label, onClick = { createPlan = id })
                    else PwaOutlineButton(label, onClick = { createPlan = id })
                }
            }
            OutlinedTextField(createMonths, { createMonths = it.filter(Char::isDigit); dialogValidationError = null }, label = { Text("Meses") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            dialogValidationError?.let { Text(it, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { Button(onClick = {
            val months = createMonths.toLongOrNull() ?: 0L
            when {
                createName.isBlank() -> dialogValidationError = "Informe o nome do cliente."
                createSlug.isBlank() -> dialogValidationError = "Informe o slug."
                months <= 0 -> dialogValidationError = "Informe pelo menos 1 mês."
                else -> {
                    onCreateTenant(createName.trim(), createSlug.trim(), createPlan, months)
                    createOpen = false
                    dialogValidationError = null
                }
            }
        }) { Text("Criar") } },
        dismissButton = { OutlinedButton(onClick = { createOpen = false; dialogValidationError = null }) { Text("Cancelar") } },
    )
    renewTenantId?.let { id -> AlertDialog(
        onDismissRequest = { renewTenantId = null }, title = { Text("Renovar cliente") },
        text = { OutlinedTextField(renewMonths, { renewMonths = it.filter(Char::isDigit) }, label = { Text("Meses") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
        confirmButton = { Button(onClick = { renewMonths.toLongOrNull()?.takeIf { it > 0 }?.let { onRenewTenant(id, it); renewTenantId = null } }) { Text("Renovar") } },
        dismissButton = { OutlinedButton(onClick = { renewTenantId = null }) { Text("Cancelar") } },
    ) }
    deleteTenantId?.let { id -> AlertDialog(
        onDismissRequest = { deleteTenantId = null }, title = { Text("Remover cliente?") },
        text = { Text("A remoção rebaixa usuários vinculados, revoga sessões ativas e não pode ser desfeita pelo aplicativo.") },
        confirmButton = { Button(onClick = { onDeleteTenant(id); deleteTenantId = null }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remover") } },
        dismissButton = { OutlinedButton(onClick = { deleteTenantId = null }) { Text("Cancelar") } },
    ) }
    editTenantId?.let { id -> AlertDialog(
        onDismissRequest = { editTenantId = null }, title = { Text("Editar cliente") },
        text = { Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(editName, { editName = it }, label = { Text("Nome") }, singleLine = true)
            Text("Plano", style = MaterialTheme.typography.labelMedium)
            PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                listOf("basic" to "Starter", "pro" to "Pro", "enterprise" to "Business").forEach { (pId, label) ->
                    if (editPlan == pId) PwaPrimaryButton(label, onClick = { editPlan = pId })
                    else PwaOutlineButton(label, onClick = { editPlan = pId })
                }
            }
            Text("Status", style = MaterialTheme.typography.labelMedium)
            PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                listOf("active" to "Ativo", "suspended" to "Suspenso", "expired" to "Expirado").forEach { (sId, label) ->
                    if (editStatus == sId) PwaPrimaryButton(label, onClick = { editStatus = sId })
                    else PwaOutlineButton(label, onClick = { editStatus = sId })
                }
            }
            OutlinedTextField(brandName, { brandName = it }, label = { Text("Nome da marca") }, singleLine = true)
            OutlinedTextField(brandColor, { brandColor = it }, label = { Text("Cor primária (ex.: #FF0000)") }, singleLine = true)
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
        onDismissRequest = { createAdminOpen = false; dialogValidationError = null }, title = { Text("Novo administrador") },
        text = { Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(adminName, { adminName = it; dialogValidationError = null }, label = { Text("Nome") }, singleLine = true)
            if (managerRole == "owner") {
                Text("Perfil", style = MaterialTheme.typography.labelMedium)
                PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                    if (adminRole == "admin") PwaPrimaryButton("Admin", onClick = { adminRole = "admin" }) else PwaOutlineButton("Admin", onClick = { adminRole = "admin" })
                    if (adminRole == "reseller") PwaPrimaryButton("Revenda", onClick = { adminRole = "reseller" }) else PwaOutlineButton("Revenda", onClick = { adminRole = "reseller" })
                }
            }
            if (adminRole != "reseller") {
                if (loadedTenants.isNotEmpty()) {
                    Text("Selecionar cliente:", style = MaterialTheme.typography.labelMedium)
                    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                        loadedTenants.forEach { t ->
                            val selected = adminTenantId == t.id.toString()
                            if (selected) PwaPrimaryButton("${t.title} (#${t.id})", onClick = { adminTenantId = t.id.toString() })
                            else PwaOutlineButton("${t.title} (#${t.id})", onClick = { adminTenantId = t.id.toString() })
                        }
                    }
                }
                OutlinedTextField(adminTenantId, { adminTenantId = it.filter(Char::isDigit); dialogValidationError = null }, label = { Text("ID do tenant") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(adminLogin, { adminLogin = it; dialogValidationError = null }, label = { Text("Login") }, singleLine = true)
            OutlinedTextField(adminPassword, { adminPassword = it; dialogValidationError = null }, label = { Text("Senha (mín. 4 caracteres)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(adminEmail, { adminEmail = it }, label = { Text("E-mail opcional") }, singleLine = true)
            dialogValidationError?.let { Text(it, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { Button(onClick = {
            val tenantId = adminTenantId.toLongOrNull()
            when {
                adminName.isBlank() -> dialogValidationError = "Informe o nome."
                adminRole != "reseller" && tenantId == null -> dialogValidationError = "Selecione ou informe o ID do tenant."
                adminLogin.trim().length < 3 -> dialogValidationError = "O login deve ter pelo menos 3 caracteres."
                adminPassword.length < 4 -> dialogValidationError = "A senha deve ter pelo menos 4 caracteres."
                else -> {
                    onCreateAdmin(adminName.trim(), if (adminRole == "reseller") null else tenantId, adminLogin.trim(), adminPassword, adminEmail.trim().ifBlank { null }, adminRole)
                    createAdminOpen = false
                    dialogValidationError = null
                }
            }
        }) { Text("Criar") } },
        dismissButton = { OutlinedButton(onClick = { createAdminOpen = false; dialogValidationError = null }) { Text("Cancelar") } },
    )
    editAdminId?.let { id -> AlertDialog(
        onDismissRequest = { editAdminId = null; dialogValidationError = null }, title = { Text("Editar administrador") },
        text = { Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(editAdminName, { editAdminName = it; dialogValidationError = null }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(editAdminEmail, { editAdminEmail = it }, label = { Text("E-mail opcional") }, singleLine = true)
            if (managerRole == "owner") {
                Text("Perfil", style = MaterialTheme.typography.labelMedium)
                PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                    if (editAdminRole == "admin") PwaPrimaryButton("Admin", onClick = { editAdminRole = "admin" }) else PwaOutlineButton("Admin", onClick = { editAdminRole = "admin" })
                    if (editAdminRole == "reseller") PwaPrimaryButton("Revenda", onClick = { editAdminRole = "reseller" }) else PwaOutlineButton("Revenda", onClick = { editAdminRole = "reseller" })
                }
            }
            if (editAdminRole != "reseller") {
                if (loadedTenants.isNotEmpty()) {
                    Text("Selecionar cliente:", style = MaterialTheme.typography.labelMedium)
                    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                        loadedTenants.forEach { t ->
                            val selected = editAdminTenantId == t.id.toString()
                            if (selected) PwaPrimaryButton("${t.title} (#${t.id})", onClick = { editAdminTenantId = t.id.toString() })
                            else PwaOutlineButton("${t.title} (#${t.id})", onClick = { editAdminTenantId = t.id.toString() })
                        }
                    }
                }
                OutlinedTextField(editAdminTenantId, { editAdminTenantId = it.filter(Char::isDigit); dialogValidationError = null }, label = { Text("ID do tenant") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            dialogValidationError?.let { Text(it, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { Button(onClick = {
            val targetRole = editAdminRole.takeIf { managerRole == "owner" && it in setOf("admin", "reseller") }
                ?: if (managerRole == "reseller") "admin" else null
            val tenantId = editAdminTenantId.toLongOrNull().takeIf { editAdminRole != "reseller" }
            when {
                editAdminName.isBlank() -> dialogValidationError = "Informe o nome."
                editAdminRole != "reseller" && tenantId == null -> dialogValidationError = "Informe o ID do tenant."
                targetRole != null -> {
                    onUpdateAdmin(id, editAdminName.trim(), editAdminEmail.trim().ifBlank { null }, tenantId, targetRole)
                    editAdminId = null
                    dialogValidationError = null
                }
            }
        }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { editAdminId = null; dialogValidationError = null }) { Text("Cancelar") } },
    ) }
    resetAdminId?.let { id -> AlertDialog(
        onDismissRequest = { resetAdminId = null }, title = { Text("Redefinir senha") },
        text = { OutlinedTextField(resetPassword, { resetPassword = it }, label = { Text("Nova senha (mín. 4 caracteres)") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
        confirmButton = { Button(onClick = { if (resetPassword.length >= 4) { onResetAdminPassword(id, resetPassword); resetAdminId = null } }) { Text("Salvar") } },
        dismissButton = { OutlinedButton(onClick = { resetAdminId = null }) { Text("Cancelar") } },
    ) }
    deleteAdminId?.let { id -> AlertDialog(
        onDismissRequest = { deleteAdminId = null }, title = { Text("Remover administrador?") },
        text = { Text("O administrador será rebaixado para usuário e todas as sessões e dispositivos confiáveis serão revogados.") },
        confirmButton = { Button(onClick = { onDeleteAdmin(id); deleteAdminId = null }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remover") } },
        dismissButton = { OutlinedButton(onClick = { deleteAdminId = null }) { Text("Cancelar") } },
    ) }

    // PwaPage already provides the page scroll. The old fixed 520dp inner scroller clipped the
    // Super Admin content and made the screen look disorganized next to the PWA.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // PWA SuperAdmin.tsx: primary actions live at the top-right, above the stat cards.
        PwaFlowRow(modifier = Modifier.fillMaxWidth(), content = {
            if (!onlyAdmins) {
                Button(onClick = {
                    createName = ""; createSlug = ""; createPlan = "basic"; createMonths = "1"; dialogValidationError = null
                    createOpen = true
                }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Novo cliente") }
            }
            OutlinedButton(onClick = {
                adminName = ""; adminTenantId = loadedTenants.firstOrNull()?.id?.toString().orEmpty()
                adminLogin = ""; adminPassword = ""; adminEmail = ""; adminRole = "admin"; dialogValidationError = null
                createAdminOpen = true
            }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Novo admin") }
        })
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
                if (!onlyAdmins) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NativeManagementStat("Total de clientes", state.stats.totalTenants, Icons.Outlined.Business, Modifier.weight(1f))
                        NativeManagementStat("Usuários totais", state.stats.totalUsers, Icons.Outlined.People, Modifier.weight(1f))
                        NativeManagementStat("Notificações enviadas", state.stats.totalNotifications, Icons.Outlined.Notifications, Modifier.weight(1f))
                    }
                }
                PwaTextField(search, { search = it }, label = "Buscar cliente, admin ou usuário", modifier = Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val q = search.trim().lowercase()
                state.sections.filter { !onlyAdmins || it.title.startsWith("Administradores") }.forEach { section ->
                    val filteredRows = section.rows.filter { row ->
                        q.isBlank() || listOf(row.title, row.detail, row.meta.orEmpty(), row.slug.orEmpty(), row.login.orEmpty())
                            .joinToString(" ").lowercase().contains(q)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (section.title.startsWith("Clientes")) {
                            Icon(Icons.Outlined.Shield, contentDescription = null, tint = Pwa.Primary, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            if (section.title.startsWith("Clientes")) "GERENCIAMENTO DE LICENÇAS" else section.title.uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        )
                    }
                    if (filteredRows.isEmpty()) {
                        Text("Nenhum registro disponível.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        filteredRows.forEach { row ->
                            when {
                                section.title.startsWith("Clientes") -> {
                                    NativeTenantCard(
                                        row = row,
                                        onEdit = {
                                            editName = row.title
                                            editPlan = row.plan.orEmpty()
                                            editStatus = row.status.orEmpty()
                                            brandName = row.brandName.orEmpty()
                                            brandColor = row.brandPrimaryColor.orEmpty()
                                            supportPhone = row.supportPhone.orEmpty()
                                            pixKey = row.pixKey.orEmpty()
                                            mercadoPagoLink = row.mercadoPagoLink.orEmpty()
                                            editTenantId = row.id
                                        },
                                        onExpiry = { expiryDate = row.expiresAt?.take(10).orEmpty(); expiryTenantId = row.id },
                                        onRenew = { renewMonths = "1"; renewTenantId = row.id },
                                        onDelete = { deleteTenantId = row.id },
                                    )
                                }
                                section.title.startsWith("Administradores") -> {
                                    NativeAdminCard(
                                        row = row,
                                        onEdit = {
                                            editAdminName = row.title
                                            editAdminEmail = row.email.orEmpty()
                                            editAdminTenantId = row.tenantId?.toString() ?: ""
                                            editAdminRole = row.kind.takeIf { it in setOf("admin", "reseller") } ?: "admin"
                                            dialogValidationError = null
                                            editAdminId = row.id
                                        },
                                        onReset = { resetPassword = ""; resetAdminId = row.id },
                                        onDelete = { deleteAdminId = row.id },
                                    )
                                }
                                else -> {
                                    NativeUserReadOnlyCard(row = row)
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
private fun NativeManagementStat(
    label: String,
    value: Long,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        border = BorderStroke(1.dp, Pwa.Border),
        colors = CardDefaults.cardColors(containerColor = Pwa.Sidebar),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                Icon(icon, contentDescription = null, tint = Pwa.Primary, modifier = Modifier.size(16.dp))
            }
            Text(
                value.toString(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                fontFamily = Pwa.Mono,
            )
        }
    }
}

/** PWA SuperAdmin tenant card: icon block, name/slug/badges, expiry and the license actions. */
@Composable
private fun NativeTenantCard(
    row: NativeManagementRow,
    onEdit: () -> Unit,
    onExpiry: () -> Unit,
    onRenew: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, Pwa.Border),
        colors = CardDefaults.cardColors(containerColor = Pwa.Sidebar),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(Pwa.Secondary)
                        .border(1.dp, Pwa.Border),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Business, contentDescription = null, tint = Pwa.Foreground, modifier = Modifier.size(28.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        row.title.uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
                    Text(row.detail.lowercase(), style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground, fontFamily = Pwa.Mono)
                    PwaFlowRow(horizontalGap = 8.dp, verticalGap = 6.dp) {
                        PwaBadge(
                            text = row.plan?.uppercase() ?: "—",
                            background = when (row.plan) {
                                "enterprise" -> Color(0xFF8B5CF6)
                                "pro" -> Color(0xFF3B82F6)
                                else -> Pwa.Secondary
                            },
                            foreground = Color.White,
                        )
                        PwaBadge(
                            text = row.status?.uppercase() ?: "—",
                            background = if (row.status == "active") Pwa.Primary else Pwa.Background,
                            foreground = if (row.status == "active") Color.White else Pwa.Primary,
                        )
                        nativeExpiryLabel(row.expiresAt)?.let { expiry ->
                            Text("Expira em: $expiry", style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                        }
                    }
                }
            }
            PwaFlowRow {
                OutlinedButton(onClick = onRenew, modifier = Modifier.heightIn(min = 44.dp)) { Text("Renovar") }
                OutlinedButton(onClick = onExpiry, modifier = Modifier.heightIn(min = 44.dp)) { Text("Vencimento") }
                OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = 44.dp)) { Text("Editar") }
                OutlinedButton(onClick = onDelete, modifier = Modifier.heightIn(min = 44.dp)) { Text("Remover") }
            }
        }
    }
}

/** PWA SuperAdmin admin row: name, e-mail, role/tenant and the admin actions. */
@Composable
private fun NativeAdminCard(
    row: NativeManagementRow,
    onEdit: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, Pwa.Border),
        colors = CardDefaults.cardColors(containerColor = Pwa.Sidebar),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                PwaBadge(text = row.kind.uppercase())
            }
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
            row.meta?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground) }
            PwaFlowRow {
                OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = 44.dp).testTag("owner-edit-admin")) { Text("Editar admin") }
                OutlinedButton(onClick = onReset, modifier = Modifier.heightIn(min = 44.dp)) { Text("Resetar senha") }
                OutlinedButton(onClick = onDelete, modifier = Modifier.heightIn(min = 44.dp)) { Text("Remover admin") }
            }
        }
    }
}

/** Read-only global user card shown under Owner "Usuários" (avoids calling admin-only reset/delete on regular users). */
@Composable
private fun NativeUserReadOnlyCard(row: NativeManagementRow) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, Pwa.Border),
        colors = CardDefaults.cardColors(containerColor = Pwa.Sidebar),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                PwaBadge(text = row.kind.uppercase())
            }
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
            row.meta?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground) }
        }
    }
}

/** ISO timestamp from the API rendered as dd/MM/yyyy, like the PWA date-fns call. */
private fun nativeExpiryLabel(raw: String?): String? {
    val date = raw?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return null
    val parts = date.split("-")
    return "${parts[2]}/${parts[1]}/${parts[0]}"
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
internal fun NativeMessagesContent(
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
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${state.total} mensagem(ns)")
                    PwaFlowRow {
                        PwaOutlineButton("Atualizar", onRefresh, enabled = !state.pageLoading && !state.purgeLoading)
                        PwaOutlineButton("Limpar enviadas", onClick = {
                            purgeValidationError = null
                            purgeConfirmation = ""
                            purgeOpen = true
                        }, enabled = !state.pageLoading && !state.purgeLoading)
                    }
                }
                val pageCount = if (state.total == 0) 1 else (state.total + state.pageSize - 1) / state.pageSize
                val currentPage = if (state.total == 0) 1 else state.offset / state.pageSize + 1
                PwaFlowRow {
                    PwaOutlineButton(
                        text = "Anterior",
                        onClick = onPreviousPage,
                        enabled = !state.pageLoading && state.offset > 0,
                    )
                    Text("Página $currentPage de $pageCount")
                    PwaOutlineButton(
                        text = "Próxima",
                        onClick = onNextPage,
                        enabled = !state.pageLoading && state.offset + state.pageSize < state.total,
                    )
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
                                            val fileKey = work.notifique_me.nativeapp.api.NativeMediaClient.fileKeyFromImageUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            )
                                            val isVideo = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyVideoUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            )
                                            val isAudio = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyAudioUrl(
                                                attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN,
                                            ) && !isVideo
                                            val isImage = fileKey != null && !isVideo && !isAudio
                                            if (isImage && fileKey != null) {
                                                NativeInlineProtectedImagePreview(
                                                    fileKey = fileKey,
                                                    contentDescription = attachment.filename,
                                                    onClick = { onOpenAttachment(attachment) },
                                                )
                                            } else if (isVideo && fileKey != null) {
                                                NativeInlineProtectedVideoPreview(
                                                    fileKey = fileKey,
                                                    contentDescription = attachment.filename,
                                                    onClick = { onOpenAttachment(attachment) },
                                                )
                                            }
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
                    PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                        listOf("all" to "Todas", "range" to "Período", "older_than_days" to "Antigas").forEach { (value, label) ->
                            if (purgeMode == value) PwaPrimaryButton(label, onClick = { purgeMode = value })
                            else PwaOutlineButton(label, onClick = { purgeMode = value })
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
        if (previewState.attachmentPlayback != null) {
            NativeFullscreenMediaDialog(
                title = previewState.attachmentPlaybackTitle ?: previewState.attachmentPreviewTitle ?: "Mídia",
                playback = previewState.attachmentPlayback,
                isAudio = previewState.attachmentPlaybackIsAudio,
                onDismiss = onCloseAttachmentPreview,
            )
        } else {
            NativeFullscreenImageDialog(
                title = previewState.attachmentPreviewTitle ?: "Anexo",
                imageModel = previewState.attachmentPreviewBytes,
                isLoading = previewState.attachmentPreviewLoading,
                error = previewState.attachmentPreviewError,
                onDismiss = onCloseAttachmentPreview,
                imageTestTag = "native-image-preview",
                loadingTestTag = "admin-history-attachment-loading",
                errorTestTag = "admin-history-attachment-error",
            )
        }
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
            message.createdAt?.let { Text(nativeScheduleDisplayDate(it), style = MaterialTheme.typography.labelSmall) }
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
            delivery.readAt?.let { Text("Lida em: ${nativeScheduleDisplayDate(it)}", style = MaterialTheme.typography.labelSmall) }
                ?: delivery.deliveredAt?.let { Text("Enviada em: ${nativeScheduleDisplayDate(it)}", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

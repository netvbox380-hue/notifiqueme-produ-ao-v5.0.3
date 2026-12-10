package work.notifique_me.nativeapp

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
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
import java.util.concurrent.atomic.AtomicBoolean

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
) {
    val state by model.state.collectAsStateWithLifecycle()
    val inboxState by inboxModel.state.collectAsStateWithLifecycle()
    val dashboardState by model.dashboardState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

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
    LaunchedEffect(inboxState) {
        if (inboxState is NativeInboxUiState.SessionExpired) model.restore()
    }

    DisposableEffect(lifecycleOwner, model, inboxModel, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (model.state.value is AuthScreenState.SignedIn || model.state.value is AuthScreenState.Blocked) {
                        model.restore()
                    }
                    if ((model.state.value as? AuthScreenState.SignedIn)?.role == "user") inboxModel.refresh()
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
        onLogout = { inboxModel.clear(); model.logout() },
        notificationSettings = { canRegister, isRegistered -> NativeNotificationSettings(model::registerInstallation, model::revokeInstallation, canRegister, isRegistered) },
        inboxState = inboxState,
        dashboardState = dashboardState,
        onDashboardRefresh = model::refreshDashboard,
        onInboxRefresh = inboxModel::refresh,
        onInboxMarkRead = inboxModel::markRead,
        onInboxLoadMore = inboxModel::loadMore,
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
    onDashboardRefresh: () -> Unit = {},
    onInboxRefresh: () -> Unit = {},
    onInboxMarkRead: (Long) -> Unit = {},
    onInboxLoadMore: () -> Unit = {},
) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF7DD3FC), background = Color(0xFF0B1220), surface = Color(0xFF0B1220),
    )) {
        Scaffold { insets ->
            Box(modifier = Modifier.fillMaxSize().padding(insets).imePadding()) {
                Column(
                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                Text("Notifique-me", style = MaterialTheme.typography.headlineLarge)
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
                        if (screen.role == "user") {
                            NativeInboxContent(inboxState, onInboxRefresh, onInboxMarkRead, onInboxLoadMore)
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

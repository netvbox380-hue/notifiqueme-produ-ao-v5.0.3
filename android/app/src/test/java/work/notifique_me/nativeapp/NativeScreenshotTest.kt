package work.notifique_me.nativeapp

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeDashboardMetric
import work.notifique_me.nativeapp.auth.NativeDashboardUiState
import work.notifique_me.nativeapp.auth.NativeDeliverySummary
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeSentMessage
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the real composables on the JVM (Robolectric native graphics) at the widths
 * required by the responsive audit and stores PNG evidence. These are renders of the
 * production Compose tree, not device screenshots: the sandbox has no KVM/emulator.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeScreenshotTest {

    @get:Rule
    val compose = createComposeRule()


    private val outputDir = File("build/screenshots").apply { mkdirs() }

    private val admin = AuthScreenState.SignedIn(
        name = "Fábio Aquino",
        role = "admin",
        installationRegistered = true,
        email = "admin@cliente.com",
    )

    private val dashboard = NativeDashboardUiState.Loaded(
        metrics = listOf(
            NativeDashboardMetric("Usuários", "128"),
            NativeDashboardMetric("Notificações", "1.402"),
            NativeDashboardMetric("Grupos", "12"),
            NativeDashboardMetric("Agendamentos ativos", "4"),
            NativeDashboardMetric("Entregas", "9.311"),
            NativeDashboardMetric("Taxa de leitura", "87%"),
            NativeDashboardMetric("Usuários sem grupo", "9"),
            NativeDashboardMetric("Usuários sem leitura", "23"),
        ),
        users = 128,
        notifications = 1402,
        pendingSchedules = 4,
        readRate = 87,
    )

    private val shell = NativeShellInfo(
        brandName = "Cliente Exemplo",
        plan = "pro",
        status = "active",
        daysRemaining = 42,
        scheduling = true,
        deliveryReports = true,
    )

    private fun messages(): NativeMessagesUiState.Loaded = NativeMessagesUiState.Loaded(
        messages = listOf(
            NativeSentMessage(
                id = 91,
                title = "Manutenção programada",
                content = "O sistema ficará indisponível no domingo entre 2h e 4h.",
                createdAt = "2026-12-13T12:30:00.000Z",
                recipientLabel = "Todos os usuários",
                delivered = 120,
                read = 87,
                failed = 2,
                attachmentCount = 1,
                images = 1,
                targetType = "all",
            ),
            NativeSentMessage(
                id = 92,
                title = "Nova versão disponível",
                content = "Atualize o aplicativo para receber as melhorias.",
                createdAt = "2026-12-12T09:15:00.000Z",
                recipientLabel = "Grupo Vendas",
                delivered = 18,
                read = 14,
                failed = 0,
                attachmentCount = 0,
                groupNames = listOf("Vendas"),
                targetIds = listOf(7),
            ),
            NativeSentMessage(
                id = 93,
                title = "Bom dia, Ana",
                content = "Sua solicitação foi concluída.",
                createdAt = "2026-12-11T08:00:00.000Z",
                recipientLabel = "Ana Silva",
                delivered = 1,
                read = 1,
                failed = 0,
                attachmentCount = 0,
                singleRecipientId = 42,
                singleRecipientName = "Ana Silva",
            ),
        ),
        total = 3,
        selectedId = 91,
        summary = NativeDeliverySummary(total = 120, sent = 120, read = 87, failed = 2, pending = 31),
    )

    private fun render(name: String, widthDp: Int, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+w${widthDp}dp-h900dp")
        // Production screens contain indeterminate progress indicators; with the default
        // auto-advancing clock the composition never idles and waitForIdle times out.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NotifiqueMePwaTheme {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(outputDir, "$name-${widthDp}.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun dashboardAt(width: Int) = render("android-dashboard", width) {
        NativeDashboardPage(
            state = dashboard,
            user = admin,
            info = shell,
            window = PwaWindowInfo(Dp(width.toFloat())),
            actions = NativeAppActions(),
        )
    }

    private fun conversationsAt(width: Int) = render("android-conversations", width) {
        NativeConversationsContent(
            state = messages(),
            window = PwaWindowInfo(Dp(width.toFloat())),
            ownerTenants = emptyList(),
            selectedTenantId = null,
            onSelectTenant = {},
            onRefresh = {},
            onPreviousPage = {},
            onNextPage = {},
            onPurge = { _, _, _, _ -> },
            onOpenDetails = {},
            onCloseDetails = {},
            onOpenAttachment = {},
            onCloseAttachmentPreview = {},
            onSearch = {},
            onCompose = {},
        )
    }


    @Test
    fun loginAt320() = render("android-login", 320) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt360() = render("android-login", 360) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt390() = render("android-login", 390) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt412() = render("android-login", 412) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt480() = render("android-login", 480) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt600() = render("android-login", 600) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt768() = render("android-login", 768) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt1024() = render("android-login", 1024) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt1280() = render("android-login", 1280) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt1440() = render("android-login", 1440) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun loginAt1920() = render("android-login", 1920) {
        NativeSignedOutContent(AuthScreenState.Login(), { _, _ -> }, {}, {}, {}, {})
    }

    @Test
    fun dashboardAt320() = dashboardAt(320)

    @Test
    fun dashboardAt360() = dashboardAt(360)

    @Test
    fun dashboardAt390() = dashboardAt(390)

    @Test
    fun dashboardAt412() = dashboardAt(412)

    @Test
    fun dashboardAt480() = dashboardAt(480)

    @Test
    fun dashboardAt600() = dashboardAt(600)

    @Test
    fun dashboardAt768() = dashboardAt(768)

    @Test
    fun dashboardAt1024() = dashboardAt(1024)

    @Test
    fun dashboardAt1280() = dashboardAt(1280)

    @Test
    fun dashboardAt1440() = dashboardAt(1440)

    @Test
    fun dashboardAt1920() = dashboardAt(1920)

    @Test
    fun conversationsAt320() = conversationsAt(320)

    @Test
    fun conversationsAt360() = conversationsAt(360)

    @Test
    fun conversationsAt390() = conversationsAt(390)

    @Test
    fun conversationsAt412() = conversationsAt(412)

    @Test
    fun conversationsAt480() = conversationsAt(480)

    @Test
    fun conversationsAt600() = conversationsAt(600)

    @Test
    fun conversationsAt768() = conversationsAt(768)

    @Test
    fun conversationsAt1024() = conversationsAt(1024)

    @Test
    fun conversationsAt1280() = conversationsAt(1280)

    @Test
    fun conversationsAt1440() = conversationsAt(1440)

    @Test
    fun conversationsAt1920() = conversationsAt(1920)
}

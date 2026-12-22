package work.notifique_me.nativeapp

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminGroup
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUser
import work.notifique_me.nativeapp.auth.NativeDashboardUiState
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeBillingData
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.NativeDelivery
import work.notifique_me.nativeapp.auth.NativeDeliverySummary
import work.notifique_me.nativeapp.auth.NativeFeedbackPreset
import work.notifique_me.nativeapp.auth.NativeLog
import work.notifique_me.nativeapp.auth.NativeLogsData
import work.notifique_me.nativeapp.auth.NativeLogsUiState
import work.notifique_me.nativeapp.auth.NativeManagementRow
import work.notifique_me.nativeapp.auth.NativeManagementSection
import work.notifique_me.nativeapp.auth.NativeManagementStats
import work.notifique_me.nativeapp.auth.NativeManagementUiState
import work.notifique_me.nativeapp.auth.NativeMarketingAdmin
import work.notifique_me.nativeapp.auth.NativeMarketingData
import work.notifique_me.nativeapp.auth.NativeMarketingTemplate
import work.notifique_me.nativeapp.auth.NativeMarketingUiState
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeReferral
import work.notifique_me.nativeapp.auth.NativeReferralsUiState
import work.notifique_me.nativeapp.auth.NativeSchedule
import work.notifique_me.nativeapp.auth.NativeSchedulesData
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState
import work.notifique_me.nativeapp.auth.NativeSecurityData
import work.notifique_me.nativeapp.auth.NativeSecurityDevice
import work.notifique_me.nativeapp.auth.NativeSecurityEvent
import work.notifique_me.nativeapp.auth.NativeSecurityUiState
import work.notifique_me.nativeapp.auth.NativeSentMessage

/**
 * Navigation audit: every page a profile can reach is composed through the real router
 * (`NativeSignedInContent`) at compact and expanded widths, with Loaded states. A layout
 * crash (e.g. nested vertical scroll measured with infinite height, which killed the app
 * on Seguranca and Central de Marketing) fails the corresponding test.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NativePageLayoutSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    private val security = NativeSecurityUiState.Loaded(
        NativeSecurityData(
            devices = listOf(NativeSecurityDevice(1, "Celular", "Android 16", "2026-12-13 10:00")),
            events = listOf(NativeSecurityEvent(1, "login", "2026-12-13 10:00")),
            generatedKey = "ABCD-1234",
        ),
    )

    private val marketing = NativeMarketingUiState.Loaded(
        NativeMarketingData(
            templates = listOf(NativeMarketingTemplate(7, "Aviso", "Conteudo", "personal", "generic", null)),
            segments = listOf("generic", "inactive"),
            feedback = listOf(NativeFeedbackPreset("ok", "Ok", "OK")),
            admins = listOf(NativeMarketingAdmin(2, "Admin Teste", "admin1", 1L)),
            selectedAdminId = 2L,
            selectedAdminSegments = setOf("generic"),
        ),
    )

    private val populatedMessages = NativeMessagesUiState.Loaded(
        messages = listOf(
            NativeSentMessage(
                id = 101L,
                title = "Aviso importante",
                content = "Conteúdo da conversa para teste de layout.",
                createdAt = "2026-12-14T12:00:00Z",
                recipientLabel = "Cliente Um",
                delivered = 1,
                read = 1,
                failed = 0,
                attachmentCount = 0,
                singleRecipientId = 10L,
                singleRecipientName = "Cliente Um",
                targetType = "users",
            ),
        ),
        total = 1,
        selectedId = 101L,
        summary = NativeDeliverySummary(total = 1, sent = 1, read = 1, failed = 0, pending = 0),
        deliveries = listOf(
            NativeDelivery(1L, 10L, "Cliente Um", "c1@example.com", "read", true, "2026-12-14T12:00:00Z", "2026-12-14T12:05:00Z", null, "liked", listOf("VIP")),
        ),
    )

    private val populatedLogs = NativeLogsUiState.Loaded(
        NativeLogsData(
            logs = listOf(NativeLog(1L, 1L, 2L, 10L, "notification.send", "notification", 101L, "{\"ok\":true}", "2026-12-14T12:00:00Z")),
            total = 1,
        ),
    )

    private val populatedManagement = NativeManagementUiState.Loaded(
        sections = listOf(
            NativeManagementSection("Clientes (tenants)", listOf(NativeManagementRow(1L, "Empresa A", "Slug: empresa-a", "Plano: pro", "tenant", plan = "pro", status = "active", expiresAt = "2027-01-01T00:00:00Z", slug = "empresa-a"))),
            NativeManagementSection("Administradores", listOf(NativeManagementRow(2L, "Admin A", "admin@a.com", "Perfil: admin", "admin", tenantId = 1L, email = "admin@a.com"))),
            NativeManagementSection("Usuários", listOf(NativeManagementRow(3L, "Usuário Final", "user@a.com", "Perfil: user", "user", tenantId = 1L))),
        ),
        stats = NativeManagementStats(totalTenants = 1, totalUsers = 2, totalNotifications = 5),
    )

    private val populatedReferrals = NativeReferralsUiState.Loaded(
        invites = listOf(
            NativeReferral(
                id = 55L,
                status = "accepted",
                recipientName = "Indicado",
                recipientEmail = "ind@example.com",
                invitedName = "Indicado Silva",
                createdAt = "2026-12-14T10:00:00Z",
                acceptedAt = "2026-12-14T11:00:00Z",
                expiresAt = "2026-12-21T10:00:00Z",
                subscriptionConfirmed = false,
                inviterName = "Cliente Um",
                invitedUserId = 10L,
            ),
        ),
    )

    private val populatedAdmin = NativeAdminUiState.Loaded(
        NativeAdminUiData(
            users = listOf(NativeAdminUser(10L, "Cliente Um", "cliente1", "c1@example.com", null, listOf("VIP"), 100, 1, 1, 0, true, "Aviso fixo")),
            groups = listOf(NativeAdminGroup(5L, "VIP", "Clientes VIP", 1, 100)),
            totalGroups = 1,
            groupedUsers = 1,
            attachments = listOf(NativeAdminAttachment(1L, "uploads/1/2/foto.png", "foto.png", "image/png", 2048L)),
        ),
    )

    private val populatedSchedules = NativeSchedulesUiState.Loaded(
        NativeSchedulesData(
            schedules = listOf(NativeSchedule(1L, "Lembrete", "Mensagem programada", "normal", "all", emptyList(), "2026-12-20T15:00:00Z", "daily", true, null, null, null, null, null, null, "generic")),
            total = 1,
        ),
    )

    private fun render(role: String, page: NativePage, width: Int) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h800dp")
        val user = AuthScreenState.SignedIn(
            name = "Teste",
            role = role,
            installationRegistered = true,
            email = "teste@example.com",
            userId = 2L,
        )
        compose.setContent {
            NotifiqueMePwaTheme {
                NativeSignedInContent(
                    page = page,
                    user = user,
                    window = PwaWindowInfo(Dp(width.toFloat())),
                    dashboardState = NativeDashboardUiState.Loaded(),
                    messagesState = populatedMessages,
                    managementState = populatedManagement,
                    adminState = populatedAdmin,
                    schedulesState = populatedSchedules,
                    logsState = populatedLogs,
                    securityState = security,
                    marketingState = marketing,
                    billingState = NativeBillingUiState.Loaded(NativeBillingData(whiteLabel = true, planName = "Pro", plan = "pro", status = "active")),
                    referralsState = populatedReferrals,
                    shellInfo = NativeShellInfo(
                        brandName = "Teste",
                        plan = "pro",
                        status = "active",
                        daysRemaining = 10,
                    ),
                    ownerTenants = listOf(NativeOwnerTenant(1, "Cliente")),
                    selectedTenantId = 1,
                    actions = NativeAppActions(),
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun rendersDashboardForAdminAt320dp() = render("admin", NativePage.Dashboard, 320)

    @Test
    fun rendersDashboardForAdminAt1024dp() = render("admin", NativePage.Dashboard, 1024)

    @Test
    fun rendersUsersForAdminAt320dp() = render("admin", NativePage.Users, 320)

    @Test
    fun rendersUsersForAdminAt1024dp() = render("admin", NativePage.Users, 1024)

    @Test
    fun rendersGroupsForAdminAt320dp() = render("admin", NativePage.Groups, 320)

    @Test
    fun rendersGroupsForAdminAt1024dp() = render("admin", NativePage.Groups, 1024)

    @Test
    fun rendersMessagesForAdminAt320dp() = render("admin", NativePage.Messages, 320)

    @Test
    fun rendersMessagesForAdminAt1024dp() = render("admin", NativePage.Messages, 1024)

    @Test
    fun rendersConversationsForAdminAt320dp() = render("admin", NativePage.Conversations, 320)

    @Test
    fun rendersConversationsForAdminAt1024dp() = render("admin", NativePage.Conversations, 1024)

    @Test
    fun rendersMarketingForAdminAt320dp() = render("admin", NativePage.Marketing, 320)

    @Test
    fun rendersMarketingForAdminAt1024dp() = render("admin", NativePage.Marketing, 1024)

    @Test
    fun rendersReferralsForAdminAt320dp() = render("admin", NativePage.Referrals, 320)

    @Test
    fun rendersReferralsForAdminAt1024dp() = render("admin", NativePage.Referrals, 1024)

    @Test
    fun rendersScheduleForAdminAt320dp() = render("admin", NativePage.Schedule, 320)

    @Test
    fun rendersScheduleForAdminAt1024dp() = render("admin", NativePage.Schedule, 1024)

    @Test
    fun rendersHistoryForAdminAt320dp() = render("admin", NativePage.History, 320)

    @Test
    fun rendersHistoryForAdminAt1024dp() = render("admin", NativePage.History, 1024)

    @Test
    fun rendersLogsForAdminAt320dp() = render("admin", NativePage.Logs, 320)

    @Test
    fun rendersLogsForAdminAt1024dp() {
        render("admin", NativePage.Logs, 1024)
        compose.onNodeWithText("Mostrar detalhes").performClick()
        compose.waitForIdle()
    }

    @Test
    fun opensThreadDetailInConversationsAt320dpWithoutNestedScrollCrash() {
        render("admin", NativePage.Conversations, 320)
        compose.onNodeWithText("Cliente Um").performClick()
        compose.waitForIdle()
    }

    @Test
    fun rendersSubscriptionForAdminAt320dp() = render("admin", NativePage.Subscription, 320)

    @Test
    fun rendersSubscriptionForAdminAt1024dp() = render("admin", NativePage.Subscription, 1024)

    @Test
    fun rendersSecurityForAdminAt320dp() = render("admin", NativePage.Security, 320)

    @Test
    fun rendersSecurityForAdminAt1024dp() = render("admin", NativePage.Security, 1024)

    @Test
    fun rendersDashboardForOwnerAt320dp() = render("owner", NativePage.Dashboard, 320)

    @Test
    fun rendersDashboardForOwnerAt1024dp() = render("owner", NativePage.Dashboard, 1024)

    @Test
    fun rendersUsersForOwnerAt320dp() = render("owner", NativePage.Users, 320)

    @Test
    fun rendersUsersForOwnerAt1024dp() = render("owner", NativePage.Users, 1024)

    @Test
    fun rendersGroupsForOwnerAt320dp() = render("owner", NativePage.Groups, 320)

    @Test
    fun rendersGroupsForOwnerAt1024dp() = render("owner", NativePage.Groups, 1024)

    @Test
    fun rendersMessagesForOwnerAt320dp() = render("owner", NativePage.Messages, 320)

    @Test
    fun rendersMessagesForOwnerAt1024dp() = render("owner", NativePage.Messages, 1024)

    @Test
    fun rendersConversationsForOwnerAt320dp() = render("owner", NativePage.Conversations, 320)

    @Test
    fun rendersConversationsForOwnerAt1024dp() = render("owner", NativePage.Conversations, 1024)

    @Test
    fun rendersMarketingForOwnerAt320dp() = render("owner", NativePage.Marketing, 320)

    @Test
    fun rendersMarketingForOwnerAt1024dp() = render("owner", NativePage.Marketing, 1024)

    @Test
    fun rendersScheduleForOwnerAt320dp() = render("owner", NativePage.Schedule, 320)

    @Test
    fun rendersScheduleForOwnerAt1024dp() = render("owner", NativePage.Schedule, 1024)

    @Test
    fun rendersHistoryForOwnerAt320dp() = render("owner", NativePage.History, 320)

    @Test
    fun rendersHistoryForOwnerAt1024dp() = render("owner", NativePage.History, 1024)

    @Test
    fun rendersLogsForOwnerAt320dp() = render("owner", NativePage.Logs, 320)

    @Test
    fun rendersLogsForOwnerAt1024dp() = render("owner", NativePage.Logs, 1024)

    @Test
    fun rendersSubscriptionForOwnerAt320dp() = render("owner", NativePage.Subscription, 320)

    @Test
    fun rendersSubscriptionForOwnerAt1024dp() = render("owner", NativePage.Subscription, 1024)

    @Test
    fun rendersSecurityForOwnerAt320dp() = render("owner", NativePage.Security, 320)

    @Test
    fun rendersSecurityForOwnerAt1024dp() = render("owner", NativePage.Security, 1024)

    @Test
    fun rendersOwnerAreaForOwnerAt320dp() = render("owner", NativePage.OwnerArea, 320)

    @Test
    fun rendersOwnerAreaForOwnerAt1024dp() = render("owner", NativePage.OwnerArea, 1024)

    @Test
    fun rendersOwnerAreaForResellerAt320dp() = render("reseller", NativePage.OwnerArea, 320)

    @Test
    fun rendersOwnerAreaForResellerAt1024dp() = render("reseller", NativePage.OwnerArea, 1024)

    @Test
    fun rendersUsersForResellerAt320dp() = render("reseller", NativePage.Users, 320)

    @Test
    fun rendersUsersForResellerAt1024dp() = render("reseller", NativePage.Users, 1024)

    @Test
    fun rendersInboxForUserAt320dp() = render("user", NativePage.Inbox, 320)

    @Test
    fun rendersInboxForUserAt1024dp() = render("user", NativePage.Inbox, 1024)

    @Test
    fun rendersInboxForAdminAt320dp() = render("admin", NativePage.Inbox, 320)

    @Test
    fun rendersInboxForAdminAt1024dp() = render("admin", NativePage.Inbox, 1024)

    @Test
    fun adminNavItemsIncludeInboxWithUnreadBadge() {
        val items = nativeNavItems("admin", info = null, unreadInboxCount = 4)
        val inboxItem = items.firstOrNull { it.page == NativePage.Inbox }
        org.junit.Assert.assertNotNull(inboxItem)
        org.junit.Assert.assertEquals("Avisos", inboxItem!!.label)
        org.junit.Assert.assertEquals(4, inboxItem.badgeCount)
    }
}

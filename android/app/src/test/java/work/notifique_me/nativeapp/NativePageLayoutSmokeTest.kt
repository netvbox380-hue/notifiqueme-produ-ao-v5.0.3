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
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeDashboardUiState
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeBillingData
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.NativeFeedbackPreset
import work.notifique_me.nativeapp.auth.NativeLogsData
import work.notifique_me.nativeapp.auth.NativeLogsUiState
import work.notifique_me.nativeapp.auth.NativeManagementStats
import work.notifique_me.nativeapp.auth.NativeManagementUiState
import work.notifique_me.nativeapp.auth.NativeMarketingData
import work.notifique_me.nativeapp.auth.NativeMarketingTemplate
import work.notifique_me.nativeapp.auth.NativeMarketingUiState
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeReferralsUiState
import work.notifique_me.nativeapp.auth.NativeSchedulesData
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState
import work.notifique_me.nativeapp.auth.NativeSecurityData
import work.notifique_me.nativeapp.auth.NativeSecurityDevice
import work.notifique_me.nativeapp.auth.NativeSecurityEvent
import work.notifique_me.nativeapp.auth.NativeSecurityUiState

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
        ),
    )

    private fun render(role: String, page: NativePage, width: Int) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h800dp")
        val user = AuthScreenState.SignedIn(
            name = "Teste",
            role = role,
            installationRegistered = true,
            email = "teste@example.com",
        )
        compose.setContent {
            NotifiqueMePwaTheme {
                NativeSignedInContent(
                    page = page,
                    user = user,
                    window = PwaWindowInfo(Dp(width.toFloat())),
                    dashboardState = NativeDashboardUiState.Loaded(),
                    messagesState = NativeMessagesUiState.Loaded(emptyList(), 0),
                    managementState = NativeManagementUiState.Loaded(
                        emptyList(),
                        NativeManagementStats(totalTenants = 0, totalUsers = 0, totalNotifications = 0),
                    ),
                    adminState = NativeAdminUiState.Loaded(NativeAdminUiData()),
                    schedulesState = NativeSchedulesUiState.Loaded(NativeSchedulesData()),
                    logsState = NativeLogsUiState.Loaded(NativeLogsData()),
                    securityState = security,
                    marketingState = marketing,
                    billingState = NativeBillingUiState.Loaded(NativeBillingData()),
                    referralsState = NativeReferralsUiState.Loaded(emptyList()),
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
    fun rendersLogsForAdminAt1024dp() = render("admin", NativePage.Logs, 1024)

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
}

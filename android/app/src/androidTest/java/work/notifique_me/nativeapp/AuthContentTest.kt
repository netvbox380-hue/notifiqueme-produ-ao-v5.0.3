package work.notifique_me.nativeapp

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeLoginResult
import work.notifique_me.nativeapp.auth.NativeAdminGroup
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminTemplate
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeSentMessage
import work.notifique_me.nativeapp.auth.NativeInboxAttachment
import work.notifique_me.nativeapp.auth.NativeDeliverySummary
import work.notifique_me.nativeapp.auth.NativeSchedulesData
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState
import work.notifique_me.nativeapp.auth.NativeLog
import work.notifique_me.nativeapp.auth.NativeLogsData
import work.notifique_me.nativeapp.auth.NativeLogsUiState
import work.notifique_me.nativeapp.auth.NativeSecurityData
import work.notifique_me.nativeapp.auth.NativeSecurityDevice
import work.notifique_me.nativeapp.auth.NativeSecurityEvent
import work.notifique_me.nativeapp.auth.NativeSecurityUiState
import work.notifique_me.nativeapp.auth.NativeMarketingData
import work.notifique_me.nativeapp.auth.NativeMarketingTemplate
import work.notifique_me.nativeapp.auth.NativeMarketingUiState
import work.notifique_me.nativeapp.auth.NativeBillingData
import work.notifique_me.nativeapp.auth.NativeBillingPack
import work.notifique_me.nativeapp.auth.NativeBillingPayment
import work.notifique_me.nativeapp.auth.NativeBillingPlan
import work.notifique_me.nativeapp.auth.NativeBillingUiState
import work.notifique_me.nativeapp.auth.NativeManagementRow
import work.notifique_me.nativeapp.auth.NativeManagementSection
import work.notifique_me.nativeapp.auth.NativeManagementStats
import work.notifique_me.nativeapp.auth.NativeManagementUiState

class AuthContentTest {
    @get:Rule val compose = createComposeRule()

    /** Opens the mobile drawer when the shell is compact, then clicks a nav item by route tag. */
    private fun navigateTo(route: String) {
        if (compose.onAllNodesWithContentDescription("Abrir menu").fetchSemanticsNodes().isNotEmpty()) {
            compose.onAllNodesWithContentDescription("Abrir menu").onFirst().performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithTag("nav-$route").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun commonUserNotificationSettingsDoNotExposeRegistrationOrRevocationActions() {
        compose.setContent {
            NativeNotificationSettings(
                canRegister = true,
                isRegistered = true,
                onPermissionGranted = {},
            )
        }
        compose.onNodeWithText("Atualizar registro").assertDoesNotExist()
        compose.onNodeWithText("Registrar instalação").assertDoesNotExist()
        compose.onNodeWithText("Revogar registro").assertDoesNotExist()
    }

    @Test fun loginSubmitsEmptyFieldsLikeThePwaAndClearsPassword() {
        var received: Pair<String, String>? = null
        compose.setContent { AuthContent(AuthScreenState.Login(), { id, password -> received = id to password },
            {}, {}, {}, {}) }
        // Login.tsx keeps the button enabled and lets the server reject empty input.
        compose.onNodeWithTag("login-submit").assertIsEnabled()
        compose.onNodeWithTag("login-id").performTextInput("ci-user")
        compose.onNodeWithTag("login-password").performTextInput("test-password")
        compose.onNodeWithTag("login-submit").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("ci-user" to "test-password", received) }
        compose.onNodeWithTag("login-submit").performClick()
        compose.runOnIdle { assertEquals("ci-user" to "", received) }
    }

    @Test fun rendersAllFourServerRolesAndLogout() {
        val state = mutableStateOf<AuthScreenState>(AuthScreenState.SignedIn("CI", "user"))
        var logout = false
        compose.setContent { AuthContent(state.value, { _, _ -> }, {}, {}, {}, { logout = true }) }
        // Panel labels are the same strings as DashboardLayout.tsx; the plain USER
        // role has no admin shell, exactly like the PWA /my-notifications page.
        for ((role, label) in listOf("user" to "NOTIFIQUE-ME", "admin" to "Admin Panel",
            "reseller" to "Reseller Panel", "owner" to "Super Admin Panel")) {
            compose.runOnIdle { state.value = AuthScreenState.SignedIn("CI", role) }
            compose.waitForIdle()
            if (role != "user" && compose.onAllNodesWithContentDescription("Abrir menu").fetchSemanticsNodes().isNotEmpty()) {
                compose.onAllNodesWithContentDescription("Abrir menu").onFirst().performClick()
                compose.waitForIdle()
            }
            compose.onAllNodesWithText(label).onFirst().assertIsDisplayed()
        }
        compose.runOnIdle { state.value = AuthScreenState.SignedIn("CI", "admin") }
        compose.waitForIdle()
        if (compose.onAllNodesWithContentDescription("Abrir menu").fetchSemanticsNodes().isNotEmpty()) {
            compose.onAllNodesWithContentDescription("Abrir menu").onFirst().performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithTag("sidebar-logout").performClick()
        compose.runOnIdle { assertTrue(logout) }
    }

    @Test fun adminCanOpenMarketingAndConfirmTemplateRemoval() {
        val template = NativeMarketingTemplate(7L, "Aviso", "Conteúdo", "personal", "generic", null)
        var removed: Long? = null
        compose.setContent {
            NativeMarketingContent(
                state = NativeMarketingUiState.Loaded(
                    NativeMarketingData(templates = listOf(template), segments = listOf("generic"))
                ),
                onRefresh = {},
                onSelectSegment = {},
                onCreateTemplate = { _, _, _, _, _ -> },
                onDuplicateTemplate = {},
                onRemoveTemplate = { removed = it },
                onSaveFeedback = {},
            )
        }
        compose.onNodeWithText("Aviso").assertIsDisplayed()
        compose.onNodeWithText("Remover").performClick()
        compose.onNodeWithText("Remover modelo?").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertEquals(null, removed) }
    }

    @Test fun adminBillingRendersStatusCatalogAndHistory() {
        var selectedPlan: String? = null
        var selectedPack: String? = null
        compose.setContent {
            NativeBillingContent(
                state = NativeBillingUiState.Loaded(NativeBillingData(
                    planName = "Pro", planPrice = "49.90", status = "active", daysRemaining = 20,
                    dailyCredits = 100, maxRecipients = 500, maxUsers = 50, usage = 4, usageLimit = 100,
                    usageRemaining = 96, walletBalance = 30, configured = true,
                    plans = listOf(NativeBillingPlan("pro", "Pro", "49.90", 100, 50, 500)),
                    packs = listOf(NativeBillingPack("extra-1000", 1000, "10.00")),
                    history = listOf(NativeBillingPayment(9, "subscription", 4990, "pending", "2026-12-12")),
                )),
                onRefresh = {}, onPlanCheckout = { selectedPlan = it }, onCreditCheckout = { selectedPack = it },
            )
        }
        compose.onNodeWithText("Plano e cobrança").assertIsDisplayed()
        compose.onNodeWithText("Pro — R$ 49.90/mês").assertIsDisplayed()
        compose.onNodeWithText("Uso hoje: 4 / 100 — restantes: 96").assertIsDisplayed()
        compose.onNodeWithText("Assinar").performClick()
        compose.onNodeWithText("Comprar").performClick()
        compose.runOnIdle { assertEquals("pro", selectedPlan); assertEquals("extra-1000", selectedPack) }
        compose.onNodeWithText("SUBSCRIPTION — R$ 49,90 — pending").assertIsDisplayed()
    }

    @Test fun administrativeChallengeRequiresExplicitKeyAndSupportsCancel() {
        val state = AuthScreenState.Challenge(NativeLoginResult.DeviceAuthorizationRequired(
            "ci-challenge", true, "ABCD-EFGH-IJKL-MNOP", ""))
        var authorized: String? = null
        var cancelled = false
        compose.setContent { AuthContent(state, { _, _ -> }, { authorized = it }, { cancelled = true }, {}, {}) }
        compose.onNodeWithText("ABCD-EFGH-IJKL-MNOP").assertExists()
        compose.onNodeWithText("Autorizar").assertIsNotEnabled()
        compose.onNodeWithTag("device-key").performTextInput("ABCD-EFGH-IJKL-MNOP")
        // The Done action dismisses the IME so the primary action is not obscured.
        compose.onNodeWithTag("device-key").performImeAction()
        // Text input and IME layout may settle on different frames. Check the
        // enabled state after input and again after scrolling before dispatch.
        compose.waitForIdle()
        compose.onNodeWithText("Autorizar").assertIsEnabled()
        compose.waitForIdle()
        // Invoke the actual button semantics; this test verifies the callback
        // contract independently of emulator keyboard/touch geometry.
        compose.onNodeWithText("Autorizar").assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { action ->
                assertTrue(action())
            }
        compose.runOnIdle { assertEquals("ABCD-EFGH-IJKL-MNOP", authorized) }
        compose.onNodeWithText("Autorizar").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertTrue(cancelled) }
    }

    @Test fun pendingLogoutHidesLoginAndOffersRetryOnly() {
        val state = mutableStateOf<AuthScreenState>(AuthScreenState.Blocked("Saída pendente", true))
        var retry = false
        compose.setContent { AuthContent(state.value, { _, _ -> }, {}, {}, { retry = true }, {}) }
        compose.onNodeWithText("Saída pendente").assertIsDisplayed()
        compose.onNodeWithTag("login-submit").assertDoesNotExist()
        compose.onNodeWithText("Sair").assertDoesNotExist()
        compose.onNodeWithText("Tentar novamente").performClick()
        compose.runOnIdle { assertTrue(retry); state.value = AuthScreenState.Blocked("Acesso não autorizado", false) }
        compose.onNodeWithText("Acesso não autorizado").assertIsDisplayed()
        compose.onNodeWithText("Sair").assertExists()
        compose.onNodeWithTag("login-submit").assertDoesNotExist()
    }

    @Test fun passesPersistentInstallationRegistrationStateToNotificationSettings() {
        var received: Pair<Boolean, Boolean>? = null
        compose.setContent {
            AuthContent(
                AuthScreenState.SignedIn("CI", "user", installationRevoked = false, installationRegistered = true),
                { _, _ -> }, {}, {}, {}, {},
                notificationSettings = { canRegister, isRegistered -> received = canRegister to isRegistered },
            )
        }
        compose.runOnIdle { assertEquals(true to true, received) }
    }

    @Test fun revokedInstallationIsNotReportedAsRegistered() {
        var received: Pair<Boolean, Boolean>? = null
        compose.setContent {
            AuthContent(
                AuthScreenState.SignedIn("CI", "user", installationRevoked = true, installationRegistered = false),
                { _, _ -> }, {}, {}, {}, {},
                notificationSettings = { canRegister, isRegistered -> received = canRegister to isRegistered },
            )
        }
        compose.runOnIdle { assertEquals(false to false, received) }
    }

    @Test fun adminNavigationRendersRealUsersAndGroupsSection() {
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                adminState = NativeAdminUiState.Loaded(
                    NativeAdminUiData(
                        users = listOf(NativeAdminUser(7, "Usuário CI", "ci-user", "ci@example.com", null, listOf("Equipe"), 80, 5, 4, 0)),
                        groups = listOf(NativeAdminGroup(3, "Equipe", "Grupo de teste", 1, 80)),
                        totalGroups = 1,
                        groupedUsers = 1,
                    )
                ),
            )
        }

        navigateTo("users")
        compose.onNodeWithText("Usuário CI").performScrollTo().assertIsDisplayed()
        navigateTo("groups")
        compose.onNodeWithText("Equipe").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Membros").performScrollTo().assertIsDisplayed()
        navigateTo("messages")
        compose.onNodeWithText("Nova mensagem").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Enviar mensagem").assertIsNotEnabled()
    }

    @Test fun composerLoadsTemplateAndPassesSelectedFeedbackSegment() {
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                adminState = NativeAdminUiState.Loaded(
                    NativeAdminUiData(
                        templates = listOf(NativeAdminTemplate(11, "Renovação", "Sua renovação vence hoje.", "streaming", "Avisos", "global")),
                        feedbackSegments = listOf("generic", "streaming"),
                    )
                ),
            )
        }

        navigateTo("messages")
        compose.onNodeWithText("Usar modelo").performScrollTo().performClick()
        compose.onNodeWithText("Renovação").performScrollTo().performClick()
        compose.onNodeWithText("streaming").performScrollTo().assertExists()
        compose.onNodeWithText("Enviar mensagem").performScrollTo().assertIsEnabled()
    }

    @Test fun composerShowsUploadedAttachmentAndBlocksSendWhileAnotherUploadIsPending() {
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                adminState = NativeAdminUiState.Loaded(
                    NativeAdminUiData(
                        attachments = listOf(NativeAdminAttachment(9, "uploads/1/9/a.png", "a.png", "image/png", 128)),
                        uploadPending = true,
                    )
                ),
            )
        }
        navigateTo("messages")
        compose.onNodeWithText("a.png").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Enviando anexo…").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Enviar mensagem").performScrollTo().assertIsNotEnabled()
    }

    @Test fun showsRegistrationResultWithoutClaimingRemoteDelivery() {
        compose.setContent {
            AuthContent(AuthScreenState.SignedIn("CI", "user",
                "Aparelho registrado. A entrega remota está indisponível no servidor."),
                { _, _ -> }, {}, {}, {}, {})
        }
        compose.onNodeWithText("Aparelho registrado. A entrega remota está indisponível no servidor.").assertExists()
    }

    @Test fun unconfiguredBuildCannotSubmitCredentials() {
        compose.setContent { AuthContent(AuthScreenState.Unconfigured, { _, _ -> }, {}, {}, {}, {}) }
        compose.onNodeWithText("Este APK de desenvolvimento não possui servidor configurado.").assertIsDisplayed()
        compose.onNodeWithTag("login-submit").assertDoesNotExist()
    }

    @Test fun adminHistoryPaginationShowsPageAndHonorsBoundaries() {
        var previousCalls = 0
        var nextCalls = 0
        val message = NativeSentMessage(21, "Aviso", "Conteúdo", null, "1 usuário", 1, 0, 0, 0)
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                messagesState = NativeMessagesUiState.Loaded(
                    messages = listOf(message), total = 101, offset = 0, pageSize = 100,
                ),
                onMessagesPreviousPage = { previousCalls++ },
                onMessagesNextPage = { nextCalls++ },
            )
        }

        navigateTo("history")
        compose.onNodeWithText("Página 1 de 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Anterior").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Próxima").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(0, previousCalls); assertEquals(1, nextCalls) }
    }

    @Test fun ownerManagementRendersStatsAndAdminEditAction() {
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Owner", "owner"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                managementState = NativeManagementUiState.Loaded(
                    sections = listOf(
                        NativeManagementSection("Administradores", listOf(
                            NativeManagementRow(7, "Admin CI", "ci@example.com", "Perfil: admin • Tenant: 3", "admin", 3),
                        )),
                    ),
                    stats = NativeManagementStats(4, 12, 99),
                ),
            )
        }

        navigateTo("superadmin")
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.onNodeWithText("99").assertIsDisplayed()
        compose.onNodeWithText("Editar admin").performScrollTo().performClick()
        compose.onNodeWithText("Editar administrador").assertIsDisplayed()
    }

    @Test fun adminHistoryPurgeRequiresExplicitConfirmationText() {
        var purgeCalls = 0
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                messagesState = NativeMessagesUiState.Loaded(messages = emptyList(), total = 0),
                onMessagesPurge = { _, _, _, _ -> purgeCalls++ },
            )
        }

        navigateTo("history")
        compose.onNodeWithText("Limpar enviadas").performScrollTo().performClick()
        compose.onNodeWithText("Digite APAGAR para confirmar").assertExists()
        compose.onNodeWithText("Apagar").performClick()
        compose.onNodeWithText("Digite APAGAR para confirmar.").assertExists()
        compose.runOnIdle { assertEquals(0, purgeCalls) }
    }

    @Test fun adminHistorySearchForwardsTermAndRendersServerResults() {
        val matching = NativeSentMessage(41, "Renovação", "Seu plano vence amanhã", null, "1 usuário", 1, 0, 0, 0)
        val other = NativeSentMessage(42, "Manutenção", "Janela neste domingo", null, "1 usuário", 1, 0, 0, 0)
        val state = mutableStateOf<NativeMessagesUiState>(
            NativeMessagesUiState.Loaded(messages = listOf(matching, other), total = 2),
        )
        val queries = mutableListOf<String>()
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                messagesState = state.value,
                onMessagesSearch = { queries += it },
            )
        }

        navigateTo("history")
        compose.onNodeWithText("Renovação").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Manutenção").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("admin-history-search").performTextInput("renovação")
        compose.waitUntil(5_000) { queries.contains("renovação") }

        compose.runOnIdle {
            state.value = NativeMessagesUiState.Loaded(
                messages = listOf(matching), total = 1, search = "renovação",
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Renovação").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Manutenção").assertDoesNotExist()

        compose.runOnIdle {
            state.value = NativeMessagesUiState.Loaded(messages = emptyList(), total = 0, search = "inexistente")
        }
        compose.waitForIdle()
        compose.onNodeWithText("Nenhuma mensagem corresponde à busca.").assertIsDisplayed()
    }

    @Test fun adminHistoryDetailRendersAttachmentsLoadedFromServerContract() {
        var openedAttachmentId = 0L
        val message = NativeSentMessage(31, "Aviso", "Conteúdo", null, "1 usuário", 1, 0, 0, 1)
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                messagesState = NativeMessagesUiState.Loaded(
                    messages = listOf(message), total = 1, selectedId = 31,
                    summary = NativeDeliverySummary(1, 1, 0, 0, 0),
                    attachments = listOf(NativeInboxAttachment(91, "relatorio.pdf", "uploads/1/91/relatorio.pdf")),
                ),
                onOpenAttachment = { openedAttachmentId = it.id },
            )
        }

        navigateTo("history")
        compose.onNodeWithText("relatorio.pdf").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("uploads/1/91/relatorio.pdf").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ver imagem").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(91L, openedAttachmentId) }
    }

    @Test fun adminNavigationRendersSchedulesEmptyState() {
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Admin", "admin"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                schedulesState = NativeSchedulesUiState.Loaded(NativeSchedulesData()),
            )
        }
        navigateTo("schedule")
        compose.onNodeWithText("Nenhum agendamento criado.").assertIsDisplayed()
        compose.onNodeWithText("Novo").assertIsDisplayed()
    }

    @Test fun adminLogsFiltersExpandsDetailsAndPaginates() {
        var previousCalls = 0
        var nextCalls = 0
        compose.setContent {
            NativeLogsContent(
                state = NativeLogsUiState.Loaded(
                    NativeLogsData(
                        logs = listOf(
                            NativeLog(1, 9, 3, null, "user.updated", "user", 7, "{\"email\":\"redacted\"}", "2026-12-12"),
                            NativeLog(2, 9, 3, null, "group.created", "group", 8, null, "2026-12-11"),
                        ),
                        total = 101,
                        offset = 50,
                    ),
                ),
                onRefresh = {},
                onPrevious = { previousCalls++ },
                onNext = { nextCalls++ },
            )
        }
        compose.onNodeWithText("user.updated").assertIsDisplayed()
        compose.onNodeWithText("Mostrar detalhes").performClick()
        compose.onNodeWithText("{\"email\":\"redacted\"}").assertIsDisplayed()
        compose.onNodeWithText("Buscar nos logs").performTextInput("group.created")
        compose.onNodeWithText("user.updated").assertDoesNotExist()
        // The filter field and the matching card both expose the query as text.
        compose.onAllNodesWithText("group.created").assertCountEquals(2)
        compose.onNodeWithText("Entidade: group #8").assertIsDisplayed()
        compose.onNodeWithText("Anterior").performClick()
        compose.onNodeWithText("Próxima").performClick()
        compose.runOnIdle { assertEquals(1, previousCalls); assertEquals(1, nextCalls) }
    }

    @Test fun adminSecurityShowsEphemeralKeyAndConfirmsRevocation() {
        var revokeAllCalls = 0
        compose.setContent {
            // Security no longer scrolls on its own: production puts it inside the scrollable
            // PwaPage, so the test composes it the same way to keep performScrollTo valid.
            PwaPage(PwaWindowInfo(androidx.compose.ui.unit.Dp(360f))) {
                NativeSecurityContent(
                    state = NativeSecurityUiState.Loaded(
                        NativeSecurityData(
                            devices = listOf(NativeSecurityDevice(4, "Pixel CI", "Android", "agora")),
                            events = listOf(NativeSecurityEvent(8, "device_revoked", "agora")),
                            generatedKey = "KEY-ONLY-IN-MEMORY",
                        ),
                    ),
                    onRefresh = {},
                    onRevokeDevice = {},
                    onRevokeAllDevices = { revokeAllCalls++ },
                    onRegenerateKey = {},
                    onHideGeneratedKey = {},
                )
            }
        }
        compose.onNodeWithText("KEY-ONLY-IN-MEMORY").assertIsDisplayed()
        compose.onNodeWithText("Pixel CI").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Revogar todos os aparelhos").performScrollTo().performClick()
        compose.onNodeWithText("Todos os aparelhos autorizados serão desconectados. Essa ação não pode ser desfeita.").assertIsDisplayed()
        compose.onNodeWithText("Revogar todos").performClick()
        compose.runOnIdle { assertEquals(1, revokeAllCalls) }
    }
}

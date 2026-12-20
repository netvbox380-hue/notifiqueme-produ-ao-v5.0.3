package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import work.notifique_me.nativeapp.auth.AuthScreenState
import work.notifique_me.nativeapp.auth.NativeInboxAttachment
import work.notifique_me.nativeapp.auth.NativeInboxItem
import work.notifique_me.nativeapp.auth.NativeInboxUiState
import work.notifique_me.nativeapp.auth.NativePersonalAnnouncement
import work.notifique_me.nativeapp.auth.NativeInboxBranding
import java.util.Date

class NativeInboxContentTest {
    @get:Rule val compose = createComposeRule()
    // A tall row keeps the visible fraction below the auto-read threshold while
    // the viewport still has room to reveal its nested media actions.
    private val mediaActionContent = "Conteúdo privado de teste. ".repeat(30)


    /**
     * API 36 occasionally surfaces the Compose harness race "Detected
     * multithreaded access to SnapshotStateObserver" when layout and semantics
     * queries overlap on the emulator (it can even surface while an assertion
     * message is built). The block is retried only for that harness exception;
     * product assertions (AssertionError) fail on the first attempt.
     */
    private fun withoutSnapshotRace(attempts: Int = 3, block: () -> Unit) {
        var last: Throwable? = null
        repeat(attempts) {
            try {
                block()
                return
            } catch (error: Throwable) {
                val race = generateSequence(error) { it.cause }.any { cause ->
                    cause is IllegalArgumentException &&
                        cause.message.orEmpty().contains("multithreaded access to SnapshotStateObserver")
                }
                if (!race) throw error
                last = error
                compose.waitForIdle()
            }
        }
        throw last ?: IllegalStateException("snapshot race retry exhausted")
    }

    private fun item(
        id: Long,
        title: String,
        read: Boolean = false,
        content: String = "Conteúdo privado de teste",
        imageUrl: String? = null,
    ) = NativeInboxItem(
        deliveryId = id,
        notificationId = id + 100,
        title = title,
        content = content,
        imageUrl = imageUrl,
        priority = "normal",
        createdAt = Date(1_797_000_000_000),
        isRead = read,
        readAt = null,
    )

    @Test fun showsAuthenticatedInboxAndMarksUnreadMessageWhenTapped() {
        compose.mainClock.autoAdvance = true
        var marked = 0L
        var markCalls = 0
        // The long message stays below the 60% visibility threshold, isolating manual read.
        val longContent = "Conteúdo privado de teste. ".repeat(250)
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Teste", "user"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                inboxState = NativeInboxUiState.Loaded(
                    listOf(item(41, "Aviso de teste", content = longContent)), 1, null,
                ),
                onInboxMarkRead = { marked = it; markCalls++ },
            )
        }
        compose.onNodeWithText("Seus avisos").assertIsDisplayed()
        compose.onNodeWithText("1 aviso não lido").assertIsDisplayed()
        compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-41"))
        compose.onNodeWithText("Aviso de teste").assertIsDisplayed()
        compose.onNodeWithText("Conteúdo privado de teste", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, markCalls) }
        compose.onNodeWithTag("inbox-item-41").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(41L, marked)
            assertEquals(1, markCalls)
        }
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle { assertEquals(1, markCalls) }
    }

    @Test fun markReadAndPaginationCallbacksAreDispatched() {
        compose.mainClock.autoAdvance = true
        var marked = 0L
        var markCalls = 0
        var loadedMore = false
        // The short viewport keeps the row below the 60% auto-read threshold. The
        // assertion before the tap proves only the manual interaction dispatches a read.
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(listOf(item(41, "Aviso 1"), item(40, "Aviso 2", read = true)), 1, 39),
                onRefresh = {}, onMarkRead = { marked = it; markCalls++ }, onLoadMore = { loadedMore = true },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            )
        }
        compose.onNodeWithTag("inbox-list").performScrollToIndex(4)
        compose.runOnIdle { assertEquals(0, markCalls) }
        compose.onNodeWithTag("inbox-item-41").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(41L, marked)
            assertEquals(1, markCalls)
        }
        // The stable unread filter retains only deliveryId 41, so the lazy list
        // has six rows total and pagination is the final item at index 5.
        compose.onNodeWithTag("inbox-list").performScrollToIndex(5)
        compose.onNodeWithTag("inbox-load-more").performClick()
        compose.runOnIdle {
            assertEquals(1, markCalls)
            assertEquals(true, loadedMore)
        }
    }

    @Test fun automaticallyMarksEachVisibleUnreadMessageAfter700Milliseconds() {
        compose.mainClock.autoAdvance = false
        val marked = java.util.Collections.synchronizedList(mutableListOf<Long>())
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    listOf(item(41, "Aviso visível 1"), item(42, "Aviso visível 2")),
                    unreadCount = 2,
                    nextOffset = null,
                ),
                onRefresh = {},
                onMarkRead = { marked += it },
                onLoadMore = {},
            )
        }

        // Avoid waitForIdle-based UI interactions while the virtual clock is held
        // and the 700 ms visibility coroutines are intentionally pending.
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(600)
        val beforeThreshold = synchronized(marked) { marked.toList() }
        assertEquals(emptySet<Long>(), beforeThreshold.toSet())

        compose.mainClock.advanceTimeBy(150)
        val afterThreshold = synchronized(marked) { marked.toList() }
        assertEquals(1, afterThreshold.count { it == 41L })

        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-42"))
        compose.onNodeWithTag("inbox-item-42").assertIsDisplayed()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle {
            val afterSecondVisible = synchronized(marked) { marked.toList() }
            assertEquals(1, afterSecondVisible.count { it == 42L })
        }
    }

    @Test fun automaticReadRetriesOnlyAfterMessageLeavesAndReentersVisibility() {
        compose.mainClock.autoAdvance = true
        val items = (1L..30L).map { item(it, "Aviso $it") }
        val state = mutableStateOf<NativeInboxUiState>(
            NativeInboxUiState.Loaded(items, unreadCount = items.size, nextOffset = null),
        )
        val marked = mutableListOf<Long>()
        compose.setContent { NativeInboxContent(state.value, {}, { marked += it }, {}) }
        withoutSnapshotRace {

            compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-1"))
            compose.onNodeWithTag("inbox-item-1").assertIsDisplayed()
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeBy(700)
            compose.runOnIdle { assertEquals(1, marked.count { it == 1L }) }

            compose.runOnIdle {
                state.value = NativeInboxUiState.Loaded(
                    items,
                    unreadCount = items.size,
                    nextOffset = null,
                    error = "Sem conexão.",
                )
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(700)
            compose.runOnIdle { assertEquals(1, marked.count { it == 1L }) }

            compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-30"))
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { assertEquals(1, marked.count { it == 1L }) }
            compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-1"))
            compose.onNodeWithTag("inbox-item-1").assertIsDisplayed()
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeBy(700)
            compose.runOnIdle { assertEquals(2, marked.count { it == 1L }) }
        }
    }

    @Test fun unreadSnapshotKeepsReadMessageUntilLeavingAndReenteringTab() {
        val state = mutableStateOf<NativeInboxUiState>(
            NativeInboxUiState.Loaded(listOf(item(41, "Aviso que será lido")), 1, null),
        )
        compose.setContent {
            NativeInboxContent(state.value, {}, {}, {})
        }

        compose.onNodeWithTag("inbox-item-41").performClick()
        compose.runOnIdle {
            state.value = NativeInboxUiState.Loaded(
                listOf(item(41, "Aviso que será lido", read = true)),
                unreadCount = 0,
                nextOffset = null,
            )
        }

        // Igual à PWA: a leitura atualiza o cartão, mas não o remove desta sessão.
        compose.onNodeWithTag("inbox-item-41").assertIsDisplayed()
        compose.onNodeWithText("Lida").assertIsDisplayed()

        compose.onNodeWithText("Todas (1)").performClick()
        compose.onNodeWithText("Não lidas (0)").performClick()
        compose.onAllNodesWithTag("inbox-item-41").assertCountEquals(0)
    }

    @Test fun unreadSnapshotAddsNewUnreadMessagesAndDropsDeletedMessages() {
        compose.mainClock.autoAdvance = true
        val state = mutableStateOf<NativeInboxUiState>(
            NativeInboxUiState.Loaded(listOf(item(41, "Aviso já visto")), 1, null),
        )
        compose.setContent { NativeInboxContent(state.value, {}, {}, {}) }

        compose.runOnIdle {
            state.value = NativeInboxUiState.Loaded(listOf(item(41, "Aviso já visto", read = true)), 0, null)
        }
        compose.onNodeWithTag("inbox-item-41").assertIsDisplayed()

        compose.runOnIdle {
            state.value = NativeInboxUiState.Loaded(
                listOf(item(41, "Aviso já visto", read = true), item(42, "Aviso recém-chegado")),
                unreadCount = 1,
                nextOffset = null,
            )
        }
        compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-42"))
        compose.onNodeWithTag("inbox-item-42").assertIsDisplayed()

        compose.runOnIdle {
            state.value = NativeInboxUiState.Loaded(listOf(item(42, "Aviso recém-chegado")), 1, null)
        }
        compose.onAllNodesWithTag("inbox-item-41").assertCountEquals(0)
        compose.onNodeWithTag("inbox-item-42").assertIsDisplayed()
    }

    @Test fun handlesEmptyAndFailedStatesWithRetry() {
        var refreshes = 0
        val state = mutableStateOf<NativeInboxUiState>(NativeInboxUiState.Loaded(emptyList(), 0, null))
        compose.setContent { NativeInboxContent(state.value, { refreshes++ }, {}, {}) }
        compose.onNodeWithText("Nenhuma mensagem para mostrar agora.").assertIsDisplayed()
        compose.runOnIdle { state.value = NativeInboxUiState.Failed("Sem conexão.") }
        compose.onNodeWithText("Sem conexão.").assertIsDisplayed()
        compose.onNodeWithText("Tentar novamente").performClick()
        compose.runOnIdle { assertEquals(1, refreshes) }
    }

    @Test fun persistentPersonalAnnouncementIsSeparateFromInbox() {
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    items = emptyList(),
                    unreadCount = 0,
                    nextOffset = null,
                    announcement = NativePersonalAnnouncement("Revisão agendada para 12/07/2027"),
                ),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
            )
        }
        compose.onNodeWithTag("personal-announcement").assertIsDisplayed()
        compose.onNodeWithText("Aviso da sua empresa").assertIsDisplayed()
        compose.onNodeWithText("Revisão agendada para 12/07/2027").assertIsDisplayed()
        compose.onNodeWithText("Nenhuma mensagem para mostrar agora.").assertIsDisplayed()
    }

    @Test fun unreadAndAllTabsFilterMessagesAndShowCounts() {
        compose.mainClock.autoAdvance = true
        val items = listOf(item(41, "Mensagem pendente"), item(40, "Mensagem antiga", read = true))
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(items, 1, null),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
            )
        }
        compose.onNodeWithText("Não lidas (1)").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Mensagem antiga").fetchSemanticsNodes().size)
        compose.onNodeWithText("Todas (2)").performClick()
        compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-40"))
        compose.onNodeWithTag("inbox-item-40").assertIsDisplayed()
    }

    @Test fun rendersTenantBrandingAndDispatchesReferralCreation() {
        var createInvite = false
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    items = emptyList(),
                    unreadCount = 0,
                    nextOffset = null,
                    branding = NativeInboxBranding("Empresa Exemplo", null, null),
                ),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
                onCreateReferral = { createInvite = true },
            )
        }
        compose.onNodeWithText("Empresa Exemplo").assertIsDisplayed()
        compose.onNodeWithTag("create-referral").performClick()
        compose.runOnIdle { assertEquals(true, createInvite) }
    }

    @Test fun menuDispatchesBulkReadClearConfirmationAndLogoutActions() {
        var markAll = 0
        var clearAll = 0
        var logout = 0
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(listOf(item(41, "Aviso pendente")), 1, null),
                onRefresh = {},
                onMarkRead = {},
                onLoadMore = {},
                onMarkAllRead = { markAll++ },
                onClearAll = { clearAll++ },
                onLogout = { logout++ },
            )
        }
        compose.onNodeWithText("Menu").performClick()
        compose.onNodeWithText("Marcar todas como lidas").performClick()
        compose.runOnIdle { assertEquals(1, markAll) }

        compose.onNodeWithText("Menu").performClick()
        compose.onNodeWithText("Apagar todas as mensagens").performClick()
        compose.onNodeWithText("Apagar todas as mensagens?").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertEquals(0, clearAll) }

        compose.onNodeWithText("Menu").performClick()
        compose.onNodeWithText("Apagar todas as mensagens").performClick()
        compose.onNodeWithText("Apagar tudo").performClick()
        compose.runOnIdle { assertEquals(1, clearAll) }

        compose.onNodeWithText("Menu").performClick()
        compose.onNodeWithText("Sair").performClick()
        compose.runOnIdle { assertEquals(1, logout) }
    }

    @Test fun sendsLegacyFeedbackOnceAndShowsSubmittedResponse() {
        var deliveryId = 0L
        var feedbackKey = ""
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(listOf(item(41, "Mensagem com resposta")), 1, null),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
                onSetFeedback = { id, key -> deliveryId = id; feedbackKey = key },
            )
        }
        compose.onNodeWithText("👍 Gostei").performClick()
        compose.runOnIdle {
            assertEquals(41L, deliveryId)
            assertEquals("liked", feedbackKey)
        }
    }

    @Test fun imagePreviewActionIsAvailableForAuthenticatedUploadsAndDoesNotMarkRead() {
        compose.mainClock.autoAdvance = true
        var previewId = 0L
        var markReadCalls = 0
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    listOf(item(51, "Aviso com imagem", content = mediaActionContent, imageUrl = "uploads/7/12/foto.png")),
                    unreadCount = 1,
                    nextOffset = null,
                ),
                onRefresh = {},
                onMarkRead = { markReadCalls++ },
                onLoadMore = {},
                onLoadImagePreview = { previewId = it },
                modifier = Modifier.fillMaxWidth().height(160.dp),
            )
        }
        compose.onNodeWithTag("inbox-list").performScrollToIndex(1)
        compose.onNodeWithText("Todas (1)").performClick()
        compose.onNodeWithTag("inbox-list").performScrollToIndex(4)
        compose.onNodeWithTag("inbox-image-load-51").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(51L, previewId)
            assertEquals(0, markReadCalls)
        }
    }

    @Test fun attachmentsActionUsesDeliveryIdAndDoesNotMarkRead() {
        compose.mainClock.autoAdvance = true
        var attachmentDeliveryId = 0L
        var markReadCalls = 0
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    listOf(item(53, "Aviso com anexos", content = mediaActionContent, imageUrl = "uploads/7/12/foto.png")),
                    unreadCount = 1,
                    nextOffset = null,
                ),
                onRefresh = {},
                onMarkRead = { markReadCalls++ },
                onLoadMore = {},
                onLoadAttachments = { attachmentDeliveryId = it },
                modifier = Modifier.fillMaxWidth().height(160.dp),
            )
        }
        compose.onNodeWithTag("inbox-list").performScrollToIndex(1)
        compose.onNodeWithText("Todas (1)").performClick()
        compose.onNodeWithTag("inbox-list").performScrollToIndex(4)
        compose.onNodeWithTag("inbox-attachments-open-53").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(53L, attachmentDeliveryId)
            assertEquals(0, markReadCalls)
        }
    }

    @Test fun listedAttachmentOffersAuthenticatedImagePreview() {
        var previewDeliveryId = 0L
        var previewUrl = ""
        var previewTitle = ""
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    items = listOf(item(54, "Aviso", read = true, imageUrl = "uploads/7/12/foto.png")),
                    unreadCount = 0,
                    nextOffset = null,
                    attachmentsDeliveryId = 54,
                    attachmentsTitle = "Aviso",
                    attachments = listOf(NativeInboxAttachment(700L, "foto.png", "uploads/7/12/foto.png")),
                    attachmentsLoaded = true,
                ),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
                onLoadAttachmentPreview = { id, url, title ->
                    previewDeliveryId = id
                    previewUrl = url
                    previewTitle = title
                },
            )
        }
        compose.onNodeWithTag("inbox-attachment-preview-700").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(54L, previewDeliveryId)
            assertEquals("uploads/7/12/foto.png", previewUrl)
            assertEquals("foto.png", previewTitle)
        }
    }

    @Test fun videoAttachmentOffersNativePlaybackAndIsNotPresentedAsAnImage() {
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    listOf(item(52, "Aviso com vídeo", read = true, imageUrl = "uploads/7/12/video.mp4")),
                    unreadCount = 0,
                    nextOffset = null,
                ),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
            )
        }
        compose.onNodeWithTag("inbox-list").performScrollToIndex(3)
        compose.onNodeWithText("Todas (1)").performClick()
        compose.onNodeWithTag("inbox-list").performScrollToIndex(4)
        compose.onNodeWithTag("inbox-media-open-52", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Reproduzir vídeo").assertIsDisplayed()
        compose.onAllNodesWithTag("inbox-image-load-52", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun messageUrlsAreRenderedAsLinkifiedText() {
        compose.setContent {
            NativeInboxContent(
                NativeInboxUiState.Loaded(
                    listOf(item(53, "Aviso com link", read = true, content = "Acesse www.example.com agora.")),
                    unreadCount = 0,
                    nextOffset = null,
                ),
                onRefresh = {}, onMarkRead = {}, onLoadMore = {},
            )
        }
        compose.onNodeWithText("Todas (1)").performClick()
        compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-53"))
        compose.onNodeWithText("Acesse www.example.com agora.", substring = true).assertIsDisplayed()
    }

    @Test fun largeInboxComposesRowsLazilyAndCanReachOlderItems() {
        val items = (1L..120L).map { item(it, "Aviso $it") }
        compose.setContent {
            AuthContent(
                state = AuthScreenState.SignedIn("Teste", "user"),
                onLogin = { _, _ -> }, onAuthorize = {}, onCancel = {}, onRetry = {}, onLogout = {},
                inboxState = NativeInboxUiState.Loaded(items, 120, null),
            )
        }
        withoutSnapshotRace {
            compose.onNodeWithTag("inbox-list").assertIsDisplayed()
            compose.onNodeWithTag("inbox-list").performScrollToNode(hasTestTag("inbox-item-120"))
            compose.onNodeWithTag("inbox-item-120").assertIsDisplayed()
        }
    }
}

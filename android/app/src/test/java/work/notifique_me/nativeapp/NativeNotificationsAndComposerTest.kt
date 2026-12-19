package work.notifique_me.nativeapp

import android.app.Notification
import android.app.NotificationManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser
import work.notifique_me.nativeapp.auth.NativeInboxItem
import work.notifique_me.nativeapp.auth.NativeInboxPage
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeNotificationsAndComposerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun recipientPickerLogicAutoCollapsesInDefaultModeAndPreservesMultiSelectWithoutDuplicates() {
        val (s1, collapse1) = NativeRecipientPickerLogic.toggle(emptySet(), 10L, multiSelectMode = false)
        assertEquals(setOf(10L), s1)
        assertTrue(collapse1)

        // Reopen and pick a second recipient: keeps previous selection and collapses cleanly.
        val (s2, collapse2) = NativeRecipientPickerLogic.toggle(s1, 20L, multiSelectMode = false)
        assertEquals(setOf(10L, 20L), s2)
        assertTrue(collapse2)

        // Uncheck does not unexpectedly collapse so user can immediately swap selection.
        val (s3, collapse3) = NativeRecipientPickerLogic.toggle(s2, 10L, multiSelectMode = false)
        assertEquals(setOf(20L), s3)
        assertFalse(collapse3)

        // Multi-select mode keeps list open while checking multiple recipients.
        val (m1, mCollapse1) = NativeRecipientPickerLogic.toggle(s3, 30L, multiSelectMode = true)
        assertEquals(setOf(20L, 30L), m1)
        assertFalse(mCollapse1)

        // selectVisible never introduces duplicates.
        val merged = NativeRecipientPickerLogic.selectVisible(m1, listOf(20L, 30L, 40L, 40L, -1L))
        assertEquals(setOf(20L, 30L, 40L), merged)
        assertEquals(setOf(20L, 40L), NativeRecipientPickerLogic.remove(merged, 30L))
    }

    @Test
    fun composerCollapsesRecipientListOnSelectionPreservesMultiSelectAndSendsToAll() {
        val users = listOf(
            NativeAdminUser(1L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(2L, "Nubia Silva", "nubia", "nubia@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(3L, "Gabriel Souza", "gabriel", "gabriel@test.com", null, emptyList(), 100, 1, 1, 0),
        )
        var sentTitle: String? = null
        var sentBody: String? = null
        var sentTargetType: String? = null
        var sentIds: Set<Long>? = null

        compose.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(NativeAdminUiData(users = users)),
                    onRefresh = {},
                    onSend = { title, body, targetType, ids, _, _, _ ->
                        sentTitle = title
                        sentBody = body
                        sentTargetType = targetType
                        sentIds = ids
                    },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                )
            }
        }

        assertEquals(0, compose.onAllNodesWithText("Título").fetchSemanticsNodes().size)

        // 1. Default target "Todos (3)" reflects scoped recipients clearly.
        compose.onNodeWithText("Todos (3)").performScrollTo().assertIsDisplayed()

        // 2. Switch to "Usuários" -> opens list; tap Caio -> chip appears and list collapses automatically.
        compose.onNodeWithText("Usuários").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-row-1").performScrollTo().performClick()
        compose.onAllNodesWithTag("composer-recipient-picker-list").assertCountEquals(0)
        compose.onNodeWithTag("composer-recipient-picker-chip-1").performScrollTo().assertIsDisplayed()

        // 3. Reopen list, enable multi-select, filter for Nubia, select her (list stays open!), then Concluir.
        compose.onNodeWithTag("composer-recipient-picker-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-multi-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-search").performScrollTo().performTextInput("Nubia")
        compose.onNodeWithTag("composer-recipient-picker-row-2").performScrollTo().performClick()
        // Multi-select keeps list open AND retains previous selection (Caio)
        compose.onNodeWithTag("composer-recipient-picker-list").assertExists()
        compose.onNodeWithTag("composer-recipient-picker-done").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").assertDoesNotExist()
        compose.onNodeWithTag("composer-recipient-picker-chip-1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-chip-2").performScrollTo().assertIsDisplayed()

        // 4. Switch back to "Todos (3)", fill message only, confirm send -> targetType="all", empty targetIds.
        compose.onNodeWithText("Todos (3)").performScrollTo().performClick()
        compose.onNodeWithText("Mensagem").performScrollTo().performTextInput("Mensagem enviada para todos\nSegunda linha")
        compose.onNodeWithText("Enviar mensagem").performScrollTo().performClick()
        compose.onNodeWithText("Enviar").performClick()

        compose.runOnIdle {
            assertEquals("Mensagem enviada para todos", sentTitle)
            assertEquals("Mensagem enviada para todos\nSegunda linha", sentBody)
            assertEquals("all", sentTargetType)
            assertEquals(emptySet<Long>(), sentIds)
        }
    }

    @Test
    fun notificationDispatcherCreatesHighChannelAlertsMultipleMessagesUpdatesAndClearsBadgeOnReadAndLogout() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val shadowManager = Shadows.shadowOf(manager)

        NativeInboxNotificationDispatcher.clearOnLogout(app)

        // Dispatch WITHOUT pre-creating channel manually: dispatcher must ensure HIGH channel automatically.
        val item1 = NativeInboxItem(101L, 1001L, "Mensagem 1", "Primeiro aviso importante", null, "normal", Date(), false, null)
        val item2 = NativeInboxItem(102L, 1002L, "Mensagem 2", "Segundo aviso importante", null, "urgent", Date(), false, null)
        NativeInboxNotificationDispatcher.dispatch(app, NativeInboxPage(listOf(item1, item2), unreadCount = 2, nextBeforeDeliveryId = null))

        val channel = manager.getNotificationChannel(NativeNotificationChannels.MESSAGES)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue(channel.canShowBadge())
        assertTrue(channel.shouldVibrate())

        val n1 = shadowManager.getNotification(NativeInboxNotificationDispatcher.deliveryTag(101L), 0)
        val n2 = shadowManager.getNotification(NativeInboxNotificationDispatcher.deliveryTag(102L), 0)
        assertNotNull(n1)
        assertNotNull(n2)
        assertEquals("Mensagem 1", n1.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Mensagem 2", n2.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(2, n2.number)
        assertNotNull(n1.contentIntent)
        val pendingIntent = Shadows.shadowOf(n1.contentIntent).savedIntent
        assertTrue(pendingIntent.getBooleanExtra(NativeNotificationChannels.EXTRA_OPEN_INBOX, false))
        assertEquals(101L, pendingIntent.getLongExtra(NativeNotificationChannels.EXTRA_OPEN_DELIVERY_ID, -1L))

        // Duplicate dispatch must not repost already-posted delivery IDs.
        val countBeforeDup = shadowManager.allNotifications.size
        NativeInboxNotificationDispatcher.dispatch(app, NativeInboxPage(listOf(item1, item2), unreadCount = 2, nextBeforeDeliveryId = null))
        assertEquals(countBeforeDup, shadowManager.allNotifications.size)

        // Reading message 1 cancels only alert 101 while keeping alert 102 active.
        NativeInboxNotificationDispatcher.cancelForDelivery(app, 101L, remainingUnreadCount = 1)
        assertNull(shadowManager.getNotification(NativeInboxNotificationDispatcher.deliveryTag(101L), 0))
        assertNotNull(shadowManager.getNotification(NativeInboxNotificationDispatcher.deliveryTag(102L), 0))

        // Reading last message (remainingUnreadCount == 0) clears all inbox alerts & badge.
        NativeInboxNotificationDispatcher.cancelForDelivery(app, 102L, remainingUnreadCount = 0)
        assertNull(shadowManager.getNotification(NativeInboxNotificationDispatcher.deliveryTag(102L), 0))
        assertNull(shadowManager.getNotification(NativeNotificationChannels.SUMMARY_TAG, NativeNotificationChannels.SUMMARY_ID))

        // Logout clears alerts and dedup ledger cleanly.
        NativeInboxNotificationDispatcher.clearOnLogout(app)
        assertTrue(shadowManager.allNotifications.isEmpty())
    }

    @Test
    fun uploadMimeNormalizationHandlesOemAliasesAndNumericMediaStoreUris() {
        assertEquals("image/jpeg", normalizeUploadMime("image/jpg"))
        assertEquals("image/jpeg", normalizeUploadMime("IMAGE/JPEG; charset=utf-8"))
        assertEquals("video/mp4", normalizeUploadMime("video/x-m4v"))
        assertEquals("audio/mpeg", normalizeUploadMime("audio/mp3"))
        assertNull(normalizeUploadMime("application/pdf"))

        // Android MediaStore picker URIs often have numeric lastPathSegment ("video:10000123")
        // while OpenableColumns.DISPLAY_NAME carries the actual filename extension.
        assertEquals(
            "video/mp4",
            resolveUploadMimeFromInputs(
                providerMime = "application/octet-stream",
                displayName = "VID_20261217_001.MP4",
                uriSegment = "video:100001234",
            ),
        )
        assertEquals(
            "image/jpeg",
            resolveUploadMimeFromInputs(
                providerMime = null,
                displayName = "IMG_20261217.jpg",
                uriSegment = "image:998877",
            ),
        )
    }

    @Test
    fun inboxParserFallsBackToFirstAttachmentWhenImageUrlIsNull() {
        val inbox = org.json.JSONObject().put(
            "data",
            org.json.JSONArray().put(
                org.json.JSONObject()
                    .put("deliveryId", 501L)
                    .put("notificationId", 901L)
                    .put("title", "Vídeo recebido")
                    .put("content", "Confira o vídeo")
                    .put("imageUrl", org.json.JSONObject.NULL)
                    .put("priority", "normal")
                    .put("createdAt", "2026-12-17T00:05:52.000Z")
                    .put("isRead", false)
                    .put("readAt", org.json.JSONObject.NULL)
                    .put(
                        "attachments",
                        org.json.JSONArray().put(
                            org.json.JSONObject()
                                .put("id", 77L)
                                .put("filename", "demo.mp4")
                                .put("fileKey", "uploads/1/4/demo.mp4"),
                        ),
                    ),
            ),
        )
        val count = org.json.JSONObject().put("count", 1)
        val parsed = work.notifique_me.nativeapp.auth.NativeInboxPage.parseTrpc(inbox, count, limit = 20, offset = 0)
        assertEquals(1, parsed.items.size)
        assertEquals("uploads/1/4/demo.mp4", parsed.items.single().imageUrl)
        assertEquals(1, parsed.items.single().attachmentCount)
    }
}

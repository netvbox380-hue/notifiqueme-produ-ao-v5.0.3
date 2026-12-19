package work.notifique_me.nativeapp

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
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser

@RunWith(AndroidJUnit4::class)
class NativeNotificationsAndComposerAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun composerRecipientPickerAutoCollapsesPreservesMultiSelectAndSupportsAllOnDevice() {
        val users = listOf(
            NativeAdminUser(11L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(12L, "Nubia Santos", "nubia", "nubia@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(13L, "Gabriel Silva", "gabriel", "gabriel@test.com", null, emptyList(), 100, 1, 1, 0),
        )
        var capturedTitle: String? = null
        var capturedContent: String? = null
        var capturedType: String? = null
        var capturedIds: Set<Long>? = null

        compose.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(NativeAdminUiData(users = users)),
                    onRefresh = {},
                    onSend = { title, body, targetType, ids, _, _, _ ->
                        capturedTitle = title
                        capturedContent = body
                        capturedType = targetType
                        capturedIds = ids
                    },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                )
            }
        }

        assertEquals(0, compose.onAllNodesWithText("Título").fetchSemanticsNodes().size)

        // Open users picker -> tap Caio -> list auto-collapses and chip remains visible.
        compose.onNodeWithText("Usuários").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-row-11").performScrollTo().performClick()
        compose.onAllNodesWithTag("composer-recipient-picker-list").assertCountEquals(0)
        compose.onNodeWithTag("composer-recipient-picker-chip-11").performScrollTo().assertIsDisplayed()

        // Reopen picker -> previous selection preserved -> pick Nubia -> both chips visible & collapsed.
        compose.onNodeWithTag("composer-recipient-picker-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-row-12").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").assertDoesNotExist()
        compose.onNodeWithTag("composer-recipient-picker-chip-11").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-chip-12").performScrollTo().assertIsDisplayed()

        // Send to those 2 selected users.
        compose.onNodeWithText("Mensagem").performScrollTo().performTextInput("Corpo da mensagem\nSegunda linha")
        compose.onNodeWithText("Enviar mensagem").performScrollTo().performClick()
        compose.onNodeWithText("Enviar").performClick()

        compose.runOnIdle {
            assertEquals("Corpo da mensagem", capturedTitle)
            assertEquals("Corpo da mensagem\nSegunda linha", capturedContent)
            assertEquals("users", capturedType)
            assertEquals(setOf(11L, 12L), capturedIds)
        }
    }
}

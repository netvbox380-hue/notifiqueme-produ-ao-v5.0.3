package work.notifique_me.nativeapp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeSchedulesData
import work.notifique_me.nativeapp.auth.NativeSchedulesUiState

class NativeResponsiveLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val widthsDp = listOf(320, 360, 390, 430, 600, 768, 1024, 1280, 1440, 1920)

    @Test fun schedulesKeepActionsAndSummaryUsableAcrossWindowWidths() {
        val width = mutableIntStateOf(widthsDp.first())
        var refreshCalls = 0
        compose.setContent {
            // Exact constraints let the page subtree be measured at tablet/desktop
            // widths even when the CI emulator itself is narrower.
            Box(Modifier.requiredWidth(width.intValue.dp)) {
                PwaPage(window = PwaWindowInfo(width.intValue.dp), spacing = 12.dp) {
                    NativeSchedulesContent(
                        state = NativeSchedulesUiState.Loaded(NativeSchedulesData()),
                        onRefresh = { refreshCalls++ },
                        onCreate = { _, _, _, _, _, _, _, _ -> },
                        onUpdate = { _, _, _, _, _, _, _, _, _, _ -> },
                        onToggle = { _, _ -> },
                        onDelete = {},
                        onTimeline = {},
                        onCloseTimeline = {},
                    )
                }
            }
        }

        widthsDp.forEach { viewportWidth ->
            compose.runOnIdle { width.intValue = viewportWidth }
            compose.waitForIdle()
            compose.onNodeWithTag("schedule-create").assertIsDisplayed().performClick()
            compose.onNodeWithText("Novo agendamento").assertExists()
            compose.onNodeWithText("Cancelar").performClick()
            compose.onNodeWithText("Atualizar").performScrollTo().assertIsDisplayed().performClick()
            listOf("Total", "Ativos", "Aguardando", "Falhas").forEach {
                compose.onNodeWithText(it).assertExists()
            }
        }
        compose.runOnIdle { assertEquals(widthsDp.size, refreshCalls) }
    }

    @Test fun conversationHistoryActionsRemainReachableAcrossWindowWidths() {
        val width = mutableIntStateOf(widthsDp.first())
        var refreshCalls = 0
        var purgeCalls = 0
        compose.setContent {
            Box(Modifier.requiredWidth(width.intValue.dp)) {
                PwaPage(window = PwaWindowInfo(width.intValue.dp), spacing = 12.dp) {
                    NativeMessagesContent(
                        state = NativeMessagesUiState.Loaded(messages = emptyList(), total = 0),
                        onRefresh = { refreshCalls++ },
                        onPreviousPage = {},
                        onNextPage = {},
                        onPurge = { _, _, _, _ -> purgeCalls++ },
                        onOpenDetails = {},
                        onCloseDetails = {},
                        onOpenAttachment = {},
                        onCloseAttachmentPreview = {},
                    )
                }
            }
        }

        widthsDp.forEach { viewportWidth ->
            compose.runOnIdle { width.intValue = viewportWidth }
            compose.waitForIdle()
            compose.onNodeWithText("Limpar enviadas").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText("Apagar mensagens enviadas").assertIsDisplayed()
            compose.onNodeWithText("Cancelar").performClick()
            compose.onNodeWithText("Atualizar").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText("Página 1 de 1").assertExists()
        }
        compose.runOnIdle {
            assertEquals(widthsDp.size, refreshCalls)
            assertEquals(0, purgeCalls)
        }
    }
}

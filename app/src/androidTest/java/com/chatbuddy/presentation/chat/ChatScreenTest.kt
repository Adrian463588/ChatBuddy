package com.chatbuddy.presentation.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.chatbuddy.domain.model.BuiltInPersonaCatalog
import com.chatbuddy.domain.model.ChatMessage
import com.chatbuddy.ui.theme.ChatBuddyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptyStateDisplaysStarterPromptsAndDispatchesInput() {
        var latestInput = ""
        composeRule.setContent {
            ChatBuddyTheme {
                ChatScreen(
                    state = ChatUiState(
                        activePersona = BuiltInPersonaCatalog.default.toPersona(active = true)
                    ),
                    onInputChange = { latestInput = it },
                    onSend = {},
                    onStopStreaming = {},
                    onClearChat = {},
                    onUseRagChange = {},
                    onAllowWebFallbackChange = {},
                    onActivateDefaultPersona = {},
                    onBrowsePersonas = {},
                    onClearError = {},
                    onCopyMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("chat-empty-state").assertIsDisplayed()
        composeRule.onNodeWithTag("chat-starter-0").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals("Help me practice polite travel phrases in Indonesian", latestInput)
        }
    }

    @Test
    fun streamingShowsStopButtonAndInvokesStopCallback() {
        var state by mutableStateOf(
            ChatUiState(
                activePersona = BuiltInPersonaCatalog.default.toPersona(active = true),
                messages = listOf(
                    ChatMessage("1", ChatMessage.Role.USER, "Hello"),
                    ChatMessage("2", ChatMessage.Role.ASSISTANT, "Working...")
                ),
                streaming = true
            )
        )
        var stopCalls = 0
        var clearCalls = 0
        composeRule.setContent {
            ChatBuddyTheme {
                ChatScreen(
                    state = state,
                    onInputChange = {},
                    onSend = {},
                    onStopStreaming = { stopCalls++ },
                    onClearChat = { clearCalls++ },
                    onUseRagChange = {},
                    onAllowWebFallbackChange = {},
                    onActivateDefaultPersona = {},
                    onBrowsePersonas = {},
                    onClearError = {},
                    onCopyMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("chat-stop-button").assertIsDisplayed().performClick()
        assertEquals(0, composeRule.onAllNodesWithTag("chat-send-button").fetchSemanticsNodes().size)
        composeRule.runOnIdle {
            state = state.copy(streaming = false)
        }
        composeRule.onNodeWithTag("chat-clear-button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat-send-button").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(1, stopCalls)
            assertEquals(1, clearCalls)
        }
    }
}

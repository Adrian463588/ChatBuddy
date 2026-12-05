package com.chatbuddy.presentation.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chatbuddy.domain.model.ChatCitation
import com.chatbuddy.domain.model.ChatCitationKind
import com.chatbuddy.domain.model.ChatMessage

@Composable
internal fun ChatScreen(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStopStreaming: () -> Unit,
    onClearChat: () -> Unit,
    onUseRagChange: (Boolean) -> Unit,
    onAllowWebFallbackChange: (Boolean) -> Unit,
    onActivateDefaultPersona: () -> Unit,
    onBrowsePersonas: () -> Unit,
    onClearError: () -> Unit,
    onCopyMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text, state.streaming) {
        val lastItem = listState.layoutInfo.totalItemsCount - 1
        if (lastItem >= 0) listState.animateScrollToItem(lastItem)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("chat-list"),
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "chat-header") {
            ChatBentoHeader(
                state = state,
                onClearChat = onClearChat
            )
        }
        state.errorMessage?.let { message ->
            item(key = "chat-error") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(message, modifier = Modifier.weight(1f))
                        OutlinedButton(
                            onClick = onClearError,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }
        if (state.activePersona == null) {
            item(key = "chat-persona-prompt") {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Start with Sunny Companion", style = MaterialTheme.typography.titleMedium)
                        Text("A cheerful, grounded persona that asks one focused question when your request needs clarification.")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onActivateDefaultPersona,
                                enabled = !state.personaActionInProgress,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                if (state.personaActionInProgress) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.height(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("Use Sunny")
                                }
                            }
                            OutlinedButton(
                                onClick = onBrowsePersonas,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Browse personas")
                            }
                        }
                    }
                }
            }
        }
        item(key = "chat-knowledge") {
            ChatKnowledgeBento(
                state = state,
                onUseRagChange = onUseRagChange,
                onAllowWebFallbackChange = onAllowWebFallbackChange
            )
        }
        if (state.messages.isEmpty() && !state.streaming) {
            item(key = "chat-empty-state") {
                ChatEmptyState(
                    ragAvailable = state.ragAvailable,
                    onSelectPrompt = onInputChange
                )
            }
        }
        items(state.messages, key = { it.id }) { message ->
            ChatBubble(
                message = message,
                onCopy = { onCopyMessage(message.text) }
            )
        }
        item(key = "chat-composer") {
            ChatComposer(
                state = state,
                onInputChange = onInputChange,
                onSend = onSend,
                onStopStreaming = onStopStreaming
            )
        }
    }
}

@Composable
private fun ChatBentoHeader(
    state: ChatUiState,
    onClearChat: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null)
            Column(modifier = Modifier.weight(1f)) {
                Text("AI companion", style = MaterialTheme.typography.titleLarge)
                Text(
                    state.activePersona?.name ?: "Persona required",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    if (state.allowWebFallback) "Local + web" else "Local-first",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            if (state.messages.isNotEmpty()) {
                IconButton(
                    onClick = onClearChat,
                    enabled = !state.streaming,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("chat-clear-button")
                        .semantics { contentDescription = "Clear chat" }
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                }
            }
        }
    }
}

@Composable
private fun ChatEmptyState(
    ragAvailable: Boolean,
    onSelectPrompt: (String) -> Unit
) {
    val suggestions = buildList {
        if (ragAvailable) {
            add("Summarize key points from my indexed documents")
        }
        add("Help me practice polite travel phrases in Indonesian")
        add("Plan a simple half-day walking itinerary")
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat-empty-state"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                if (ragAvailable) {
                    "Ready for local chat and document Q&A"
                } else {
                    "Ready for offline conversation"
                },
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                if (ragAvailable) {
                    "Questions check your indexed documents first. Pick a starter prompt or write your own."
                } else {
                    "Responses run on your device using your active persona. Pick a starter prompt or write your own."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            suggestions.forEachIndexed { index, prompt ->
                OutlinedButton(
                    onClick = { onSelectPrompt(prompt) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("chat-starter-$index")
                ) {
                    Text(
                        prompt,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatKnowledgeBento(
    state: ChatUiState,
    onUseRagChange: (Boolean) -> Unit,
    onAllowWebFallbackChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Knowledge", style = MaterialTheme.typography.titleMedium)
            Text(
                "Local documents are checked first. Web search is optional.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Description, contentDescription = null)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Use local documents")
                    Text(
                        "Answer from indexed RAG sources",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Switch(
                    checked = state.useRag && state.ragAvailable,
                    onCheckedChange = onUseRagChange,
                    enabled = state.ragAvailable,
                    modifier = Modifier.semantics {
                        contentDescription = if (state.ragAvailable) {
                            "Use local document evidence"
                        } else {
                            "Local document evidence unavailable until embedding models are ready"
                        }
                    }
                )
            }
            if (!state.ragAvailable) {
                Text(
                    "Download the embedding bundles in Settings to enable local documents.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 32.dp)
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Public, contentDescription = null)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Search web if local sources miss")
                    Text(
                        "Only the question is sent over HTTPS",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Switch(
                    checked = state.allowWebFallback,
                    onCheckedChange = onAllowWebFallbackChange,
                    modifier = Modifier.semantics {
                        contentDescription = "Allow web search fallback"
                    }
                )
            }
        }
    }
}

@Composable
private fun ChatComposer(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStopStreaming: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = onInputChange,
                    label = { Text("Ask ChatBuddy") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat-input"),
                    minLines = 1,
                    maxLines = 5
                )
                if (state.streaming) {
                    FilledTonalIconButton(
                        onClick = onStopStreaming,
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat-stop-button")
                            .semantics { contentDescription = "Stop generating" }
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null)
                    }
                } else {
                    IconButton(
                        onClick = onSend,
                        enabled = state.input.isNotBlank(),
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat-send-button")
                            .semantics { contentDescription = "Send message" }
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
                    }
                }
            }
            when {
                state.webSearching -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        "Searching web & scraping content…",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                        }
                    )
                }
                state.streaming -> Text(
                    "ChatBuddy is responding…",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    }
                )
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, onCopy: () -> Unit) {
    val userMessage = message.role == ChatMessage.Role.USER
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (userMessage) Alignment.End else Alignment.Start
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp),
            color = if (userMessage) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    if (userMessage) "You" else "ChatBuddy",
                    style = MaterialTheme.typography.labelLarge
                )
                SelectionContainer { Text(message.text) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = "Copy message" }
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                    }
                }
                if (!userMessage && message.citations.isNotEmpty()) {
                    ChatSources(message.citations)
                }
            }
        }
    }
}

@Composable
private fun ChatSources(citations: List<ChatCitation>) {
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
        Text("Sources", style = MaterialTheme.typography.labelLarge)
        citations.forEach { citation ->
            val uri = citation.uri
            val sourceModifier = if (citation.kind == ChatCitationKind.WEB && uri != null) {
                Modifier
                    .clickable { runCatching { uriHandler.openUri(uri) } }
                    .semantics {
                        role = Role.Button
                        contentDescription = "Open source ${citation.title}"
                    }
            } else {
                Modifier
            }
            Surface(
                modifier = sourceModifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (citation.kind == ChatCitationKind.WEB) {
                            Icons.Outlined.Public
                        } else {
                            Icons.Outlined.Description
                        },
                        contentDescription = null
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(citation.title, style = MaterialTheme.typography.labelLarge)
                        Text(
                            "${citation.provider}${citation.score?.let { " · ${"%.2f".format(java.util.Locale.US, it)}" } ?: ""}",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            citation.excerpt,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (citation.kind == ChatCitationKind.WEB && uri != null) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open source")
                    }
                }
            }
        }
    }
}

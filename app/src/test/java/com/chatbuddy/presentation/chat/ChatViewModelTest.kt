package com.chatbuddy.presentation.chat

import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.BuiltInPersonaCatalog
import com.chatbuddy.domain.model.ChatCitation
import com.chatbuddy.domain.model.ChatCitationKind
import com.chatbuddy.domain.model.ChatMessage
import com.chatbuddy.domain.model.ChatRequest
import com.chatbuddy.domain.model.ChatStreamEvent
import com.chatbuddy.domain.model.ModelArtifact
import com.chatbuddy.domain.model.ModelCacheStatus
import com.chatbuddy.domain.model.ModelState
import com.chatbuddy.domain.model.ModelStatus
import com.chatbuddy.domain.model.ModelStorageKind
import com.chatbuddy.domain.model.Persona
import com.chatbuddy.domain.repository.ChatRepository
import com.chatbuddy.domain.repository.ModelRepository
import com.chatbuddy.domain.repository.PersonaRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun sendStreamsTokensAndCompletesWithCitations() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val citation = ChatCitation(
            kind = ChatCitationKind.LOCAL_DOCUMENT,
            title = "notes.txt · chunk 1",
            uri = null,
            excerpt = "ChatBuddy runs offline.",
            provider = "Local document",
            score = 0.92f
        )
        val chatRepo = FakeChatRepository {
            flowOf(
                ChatStreamEvent.Started,
                ChatStreamEvent.Token("Offline "),
                ChatStreamEvent.Token("ready"),
                ChatStreamEvent.Completed(
                    ChatMessage(
                        id = "assistant-1",
                        role = ChatMessage.Role.ASSISTANT,
                        text = "Offline ready",
                        citations = listOf(citation)
                    )
                )
            )
        }
        val viewModel = ChatViewModel(
            chatRepository = chatRepo,
            personaRepository = FakePersonaRepository(listOf(activePersona())),
            modelRepository = FakeModelRepository(embeddingReady = true)
        )
        advanceUntilIdle()

        viewModel.setInput("How does ChatBuddy run?")
        viewModel.send()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.streaming)
        assertFalse(state.webSearching)
        assertEquals("", state.input)
        assertEquals(2, state.messages.size)
        assertEquals(ChatMessage.Role.USER, state.messages[0].role)
        assertEquals("Offline ready", state.messages[1].text)
        assertEquals(listOf(citation), state.messages[1].citations)
    }

    @Test
    fun stopStreamingCancelsActiveGenerationAndKeepsPartialAssistantText() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var cancelled = false
        val startedToken = CompletableDeferred<Unit>()
        val chatRepo = FakeChatRepository {
            flow {
                emit(ChatStreamEvent.Started)
                emit(ChatStreamEvent.Token("Partial answer"))
                startedToken.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        val viewModel = ChatViewModel(
            chatRepository = chatRepo,
            personaRepository = FakePersonaRepository(listOf(activePersona())),
            modelRepository = FakeModelRepository(embeddingReady = false)
        )
        advanceUntilIdle()

        viewModel.setInput("Explain RAG")
        viewModel.send()
        runCurrent()
        startedToken.await()
        runCurrent()
        assertTrue(viewModel.state.value.streaming)

        viewModel.stopStreaming()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(cancelled)
        assertFalse(state.streaming)
        assertFalse(state.webSearching)
        assertNull(state.errorMessage)
        assertEquals(2, state.messages.size)
        assertEquals("Partial answer", state.messages[1].text)
    }

    @Test
    fun stopStreamingBeforeFirstTokenRemovesEmptyAssistantDraft() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var cancelled = false
        val searching = CompletableDeferred<Unit>()
        val chatRepo = FakeChatRepository {
            flow {
                emit(ChatStreamEvent.Started)
                emit(ChatStreamEvent.WebSearchStarted)
                searching.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        val viewModel = ChatViewModel(
            chatRepository = chatRepo,
            personaRepository = FakePersonaRepository(listOf(activePersona())),
            modelRepository = FakeModelRepository(embeddingReady = false)
        )
        advanceUntilIdle()

        viewModel.setInput("Search topic")
        viewModel.send()
        runCurrent()
        searching.await()
        runCurrent()
        assertTrue(viewModel.state.value.webSearching)

        viewModel.stopStreaming()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(cancelled)
        assertFalse(state.streaming)
        assertFalse(state.webSearching)
        assertEquals(1, state.messages.size)
        assertEquals(ChatMessage.Role.USER, state.messages.single().role)
    }

    @Test
    fun clearChatCancelsGenerationAndEmptiesMessages() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var cancelled = false
        val tokenEmitted = CompletableDeferred<Unit>()
        val chatRepo = FakeChatRepository {
            flow {
                emit(ChatStreamEvent.Started)
                emit(ChatStreamEvent.Token("Streaming..."))
                tokenEmitted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        val viewModel = ChatViewModel(
            chatRepository = chatRepo,
            personaRepository = FakePersonaRepository(listOf(activePersona())),
            modelRepository = FakeModelRepository(embeddingReady = false)
        )
        advanceUntilIdle()

        viewModel.setInput("Hello")
        viewModel.send()
        runCurrent()
        tokenEmitted.await()
        runCurrent()

        viewModel.clearChat()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(cancelled)
        assertFalse(state.streaming)
        assertFalse(state.webSearching)
        assertTrue(state.messages.isEmpty())
        assertNull(state.errorMessage)
    }

    @Test
    fun enablingRagWithoutEmbeddingModelsReportsActionableError() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = ChatViewModel(
            chatRepository = FakeChatRepository { flowOf() },
            personaRepository = FakePersonaRepository(listOf(activePersona())),
            modelRepository = FakeModelRepository(embeddingReady = false)
        )
        advanceUntilIdle()

        viewModel.setUseRag(true)

        val state = viewModel.state.value
        assertFalse(state.ragAvailable)
        assertFalse(state.useRag)
        assertEquals("Download the embedding models before using local documents", state.errorMessage)
    }

    @Test
    fun sendWithoutActivePersonaReportsErrorAndDoesNotStream() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val chatRepo = FakeChatRepository { flowOf() }
        val viewModel = ChatViewModel(
            chatRepository = chatRepo,
            personaRepository = FakePersonaRepository(listOf(activePersona().copy(active = false))),
            modelRepository = FakeModelRepository(embeddingReady = false)
        )
        advanceUntilIdle()

        viewModel.setInput("Hello")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(0, chatRepo.calls)
        assertEquals("Create and activate a persona before chatting", viewModel.state.value.errorMessage)
    }

    private fun activePersona(): Persona = BuiltInPersonaCatalog.default.toPersona(active = true)

    private class FakeChatRepository(
        private val streamFactory: (ChatRequest) -> Flow<ChatStreamEvent>
    ) : ChatRepository {
        var calls = 0

        override fun stream(request: ChatRequest): Flow<ChatStreamEvent> {
            calls++
            return streamFactory(request)
        }
    }

    private class FakePersonaRepository(initial: List<Persona>) : PersonaRepository {
        private val personas = MutableStateFlow(initial)
        override fun observePersonas(): Flow<List<Persona>> = personas
        override suspend fun save(persona: Persona): AppResult<Unit> {
            personas.value = listOf(persona)
            return AppResult.Success(Unit)
        }
        override suspend fun delete(id: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun setActive(id: String): AppResult<Unit> = AppResult.Success(Unit)
    }

    private class FakeModelRepository(embeddingReady: Boolean) : ModelRepository {
        private val status = if (embeddingReady) {
            ModelStatus.Ready(ModelStorageKind.SAF_PERSISTENT)
        } else {
            ModelStatus.NotInstalled
        }
        private val states = MutableStateFlow(
            listOf(
                ModelState(artifact("all-minilm-l6-v2-qint8-arm64"), status),
                ModelState(artifact("all-minilm-l6-v2-vocab"), status)
            )
        )
        override fun hasStorageFolder(): Boolean = true
        override suspend fun validateStorage(): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun listArtifacts(): AppResult<List<ModelArtifact>> = AppResult.Success(emptyList())
        override suspend fun inspectCache(): AppResult<List<ModelCacheStatus>> = AppResult.Success(emptyList())
        override fun observeStates(): Flow<List<ModelState>> = states
        override suspend fun selectStorageFolder(treeUri: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun download(artifactId: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun pause(artifactId: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun verify(artifactId: String): AppResult<Unit> = AppResult.Success(Unit)

        private fun artifact(id: String) = ModelArtifact(
            id = id,
            displayName = id,
            url = "https://example.com/$id",
            revision = "rev",
            sizeBytes = 1024L,
            sha256 = "0".repeat(64),
            license = "Apache-2.0",
            abi = setOf("arm64-v8a"),
            storageKind = ModelStorageKind.SAF_PERSISTENT
        )
    }
}

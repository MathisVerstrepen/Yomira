// KMK -->
package eu.kanade.tachiyomi.ui.suwayomi

import cafe.adriel.voyager.core.model.ScreenModelStore
import eu.kanade.tachiyomi.data.suwayomi.ServerConnection
import eu.kanade.tachiyomi.data.suwayomi.ServerManga
import eu.kanade.tachiyomi.data.suwayomi.ServerMangaUser
import eu.kanade.tachiyomi.data.suwayomi.ServerMeta
import eu.kanade.tachiyomi.data.suwayomi.ServerPageInfo
import eu.kanade.tachiyomi.data.suwayomi.ServerSource
import eu.kanade.tachiyomi.data.suwayomi.SourceResults
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiBackend
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiException
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiFailure
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

@OptIn(cafe.adriel.voyager.core.annotation.InternalVoyagerApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SuwayomiGlobalSearchModelTest {
    private val owners = mutableListOf<String>()

    @BeforeEach fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach fun cleanup() {
        owners.forEach(ScreenModelStore::onDisposeNavigator)
        Dispatchers.resetMain()
    }

    private inner class Fixture(query: String = "story", answer: suspend (Long, String) -> List<ServerManga>) {
        val sources = listOf(ServerSource(100, "First", "en", "", false), ServerSource(200, "Second", "en", "", false))
        val answer = AtomicReference(answer)
        val requests = CopyOnWriteArrayList<Long>()
        val library = ConcurrentHashMap<Int, Boolean>()
        val session = mockk<SuwayomiSession>()
        val backend = mockk<SuwayomiBackend>()
        val model: SuwayomiGlobalSearchModel

        init {
            every { session.id } returns "session"
            every { backend.session } returns MutableStateFlow(session)
            every { backend.requireSession(any()) } returns session
            coEvery { session.manga(any()) } answers { story(firstArg()) }
            coEvery { session.setLibrary(any(), any()) } coAnswers { library[firstArg()] = secondArg() }
            coEvery { session.execute(any(), any()) } coAnswers {
                val operation = firstArg<String>()
                when {
                    "metas(" in operation -> buildJsonObject { put("metas", Json.encodeToJsonElement(ServerConnection<ServerMeta>(emptyList(), ServerPageInfo(false), 0))) }
                    "sources(" in operation -> buildJsonObject { put("sources", Json.encodeToJsonElement(ServerConnection(sources, ServerPageInfo(false), sources.size))) }
                    "fetchSourceManga(" in operation -> {
                        val input = secondArg<JsonObject>().getValue("input").jsonObject
                        val source = input.getValue("source").jsonPrimitive.content.toLong()
                        requests += source
                        val mangas = this@Fixture.answer.get()(source, input.getValue("query").jsonPrimitive.content)
                        buildJsonObject { put("fetchSourceManga", Json.encodeToJsonElement(SourceResults(mangas, false))) }
                    }
                    else -> error("Unexpected query")
                }
            }
            val owner = "search-ui-${UUID.randomUUID()}".also { owners += it }
            model = ScreenModelStore.getOrPut(owner, null) { SuwayomiGlobalSearchModel("session", query, backend) }
        }

        /** Source 100 owns ids below 200. */
        fun story(id: Int) = ServerManga(id, if (id < 200) 100 else 200, "Story", user = ServerMangaUser(library[id] == true), url = "/manga/$id")
        suspend fun done() = withTimeout(5000) { model.state.first { !it.loadingSources && !it.searching && !it.working } }
    }

    private fun story(id: Int, source: Long) = ServerManga(id, source, "Story", user = ServerMangaUser(false), url = "/manga/$id")

    @Test
    fun `the same title from several sources becomes one group`() = runBlocking<Unit> {
        val state = Fixture { source, _ -> listOf(story(source.toInt(), source)) }.done()
        assertEquals(listOf(100L, 200L), state.groups.single().entries.map { it.source.id })
        assertEquals(2, state.searched)
    }

    @Test
    fun `retry asks only failed sources and keeps other results`() = runBlocking<Unit> {
        val fixture = Fixture { source, _ -> if (source == 200L) throw SuwayomiException(SuwayomiFailure.SERVER) else listOf(story(100, source)) }
        val failed = fixture.done()
        assertEquals(SourceSearch.Error(SuwayomiFailure.SERVER), failed.results[200])
        assertEquals(1, failed.groups.single().entries.size)
        fixture.requests.clear()
        fixture.answer.set { source, _ -> listOf(story(source.toInt(), source)) }
        fixture.model.retryFailed()
        assertEquals(2, fixture.done().groups.single().entries.size)
        assertEquals(listOf(200L), fixture.requests.toList())
        fixture.model.retryFailed()
        assertEquals(1, fixture.requests.size)
    }

    @Test
    fun `a new search discards a pending retry`() = runBlocking<Unit> {
        val fixture = Fixture { _, _ -> throw SuwayomiException(SuwayomiFailure.SERVER) }
        fixture.done()
        val gate = CompletableDeferred<Unit>()
        fixture.answer.set { source, query ->
            if (query == "story") gate.await()
            listOf(story(source.toInt(), source).copy(title = query))
        }
        fixture.model.retryFailed()
        fixture.model.search("other")
        val state = fixture.done()
        gate.complete(Unit)
        assertEquals("other", state.groups.single().title)
        assertEquals("other", fixture.model.state.value.groups.single().title)
    }

    @Test
    fun `a blank query lists no titles and asks no source`() = runBlocking<Unit> {
        val fixture = Fixture(query = " ") { source, _ -> listOf(story(source.toInt(), source)) }
        val state = fixture.done()
        assertTrue(state.groups.isEmpty())
        assertEquals(2, state.sources.size)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test
    fun `adding one source entry leaves the others of the title untouched`() = runBlocking<Unit> {
        val fixture = Fixture { source, _ -> listOf(story(source.toInt(), source)) }
        val second = fixture.done().groups.single().entries.last().manga
        fixture.model.confirm(second)
        fixture.model.favorite().join()
        val state = fixture.done()
        assertEquals(listOf(false, true), state.groups.single().entries.map { it.manga.user.inLibrary })
        assertEquals(second.id, state.groups.single().preferred.manga.id)
        assertTrue(state.selected.isEmpty())
        coVerify(exactly = 1) { fixture.session.setLibrary(any(), any()) }
    }

    @Test
    fun `dismissing a single confirmation leaves nothing selected`() = runBlocking<Unit> {
        val fixture = Fixture { source, _ -> listOf(story(source.toInt(), source)) }
        val state = fixture.done()
        fixture.model.confirm(state.mangas.first())
        fixture.model.dismiss()
        assertTrue(fixture.model.state.value.selected.isEmpty())
        assertNull(fixture.model.state.value.confirmation)
        fixture.model.toggleSelection()
        fixture.model.select(state.mangas.first())
        fixture.model.selectAll(invert = true)
        assertEquals(setOf(200), fixture.model.state.value.selected)
        fixture.model.confirm()
        fixture.model.dismiss()
        assertEquals(setOf(200), fixture.model.state.value.selected)
    }
}
// KMK <--

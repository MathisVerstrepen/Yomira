// KMK -->
package eu.kanade.tachiyomi.ui.suwayomi

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.BulkSelectionToolbar
import eu.kanade.tachiyomi.data.suwayomi.ServerManga
import eu.kanade.tachiyomi.data.suwayomi.ServerSource
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiBackend
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiException
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiFailure
import eu.kanade.tachiyomi.data.suwayomi.browsableServerSources
import eu.kanade.tachiyomi.data.suwayomi.browseSource
import eu.kanade.tachiyomi.data.suwayomi.migrationChapterCount
import eu.kanade.tachiyomi.data.suwayomi.searchServerSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What one source answered to the current search. */
internal sealed interface SourceSearch {
    data object Loading : SourceSearch
    data class Error(val failure: SuwayomiFailure) : SourceSearch
    data class Success(val mangas: List<ServerManga>) : SourceSearch
}

internal class SuwayomiGlobalSearchModel(
    private val sessionId: String,
    initialQuery: String,
    private val backend: SuwayomiBackend = Injekt.get(),
) : StateScreenModel<SuwayomiGlobalSearchModel.State>(State(query = initialQuery)) {
    private val jobs = mutableListOf<Job>()
    private val revision = java.util.concurrent.atomic.AtomicInteger()
    val chapterCounts = MigrationChapterCounts(screenModelScope) { manga -> backend.requireSession(sessionId).migrationChapterCount(manga) }

    init {
        loadSources()
    }
    fun loadSources() = search(state.value.query)
    fun query(value: String?) {
        mutableState.update { it.copy(query = value.orEmpty()) }
    }
    fun search(value: String) {
        jobs.forEach(Job::cancel)
        jobs.clear()
        val ticket = revision.incrementAndGet()
        val query = value.trim()
        mutableState.update { State(search = ticket, query = value, submittedQuery = query, working = it.working) }
        launchSearch(ticket) {
            val sources = backend.requireSession(sessionId).browsableServerSources()
            currentCoroutineContext().ensureActive()
            backend.requireSession(sessionId)
            mutableState.update { if (ticket != revision.get()) it else it.copy(sources = sources, loadingSources = false, results = if (query.isEmpty()) emptyMap() else sources.associateBy({ source -> source.id }, { SourceSearch.Loading })) }
            if (query.isNotEmpty() && ticket == revision.get()) searchSources(ticket, sources, query)
        }
    }

    /** Ask the failed sources again without discarding what the others already returned. */
    fun retryFailed() {
        val ticket = revision.get()
        val current = state.value
        val failed = current.sources.filter { current.results[it.id] is SourceSearch.Error }
        if (failed.isEmpty()) return
        mutableState.update { it.copy(results = it.results + failed.associate { source -> source.id to SourceSearch.Loading }) }
        launchSearch(ticket) { searchSources(ticket, failed, current.submittedQuery) }
    }
    private fun launchSearch(ticket: Int, block: suspend () -> Unit) {
        jobs += screenModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mutableState.update { if (ticket != revision.get()) it else it.copy(loadingSources = false, error = failure(e)) }
            }
        }
    }
    private suspend fun searchSources(ticket: Int, sources: List<ServerSource>, query: String) = searchServerSources(sources, query, fetch = { source, text ->
        backend.requireSession(sessionId).browseSource(source.id, 1, text, "SEARCH", emptyList()).also { backend.requireSession(sessionId) }
    }, emit = { source, result ->
        val item = result.fold(
            onSuccess = { SourceSearch.Success(it.mangas) },
            onFailure = { SourceSearch.Error(failure(it as? Exception ?: Exception(it))) },
        )
        mutableState.update {
            if (ticket != revision.get() || backend.session.value?.id != sessionId) it else it.withResults(it.results + (source.id to item))
        }
    })
    fun toggleSelection() {
        mutableState.update { it.copy(selectionMode = !it.selectionMode, selected = emptySet()) }
    }
    fun select(manga: ServerManga) {
        mutableState.update { it.copy(selected = if (manga.id in it.selected) it.selected - manga.id else it.selected + manga.id) }
    }
    fun selectAll(invert: Boolean) {
        mutableState.update { it.copy(selected = it.mangas.map(ServerManga::id).toSet() - if (invert) it.selected else emptySet()) }
    }
    fun confirm(manga: ServerManga? = null) {
        mutableState.update { it.copy(selected = manga?.let { value -> setOf(value.id) } ?: it.selected, confirmation = manga?.let { value -> !value.user.inLibrary } ?: true) }
    }
    fun dismiss() {
        mutableState.update { it.copy(confirmation = null, selected = if (it.selectionMode) it.selected else emptySet()) }
    }
    fun favorite() = screenModelScope.launch(Dispatchers.IO) {
        val chosen = state.value
        val favorite = chosen.confirmation ?: return@launch
        if (chosen.working || !mutableState.compareAndSet(chosen, chosen.copy(working = true, confirmation = null, error = null))) return@launch
        try {
            for (manga in chosen.mangas.filter { it.id in chosen.selected }) {
                val session = backend.requireSession(sessionId)
                val before = session.manga(manga.id)
                if (before.sourceId != manga.sourceId || before.url != manga.url) throw SuwayomiException(SuwayomiFailure.SESSION_CHANGED)
                session.setLibrary(manga.id, favorite)
                val updated = session.manga(manga.id)
                mutableState.update { state ->
                    state.withResults(state.results.mapValues { (_, result) -> if (result is SourceSearch.Success) SourceSearch.Success(result.mangas.map { if (it.id == updated.id) updated else it }) else result })
                        .copy(selected = state.selected - manga.id)
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            mutableState.update { it.copy(error = failure(e)) }
        } finally {
            mutableState.update { it.copy(working = false) }
        }
    }
    data class State(
        /** Identifies one submitted search, so its presentation can start afresh. */
        val search: Int = 0,
        val query: String = "",
        val submittedQuery: String = "",
        val sources: List<ServerSource> = emptyList(),
        val results: Map<Long, SourceSearch> = emptyMap(),
        val groups: List<SearchTitleGroup> = emptyList(),
        val loadingSources: Boolean = true,
        val error: SuwayomiFailure? = null,
        val selectionMode: Boolean = false,
        val selected: Set<Int> = emptySet(),
        val confirmation: Boolean? = null,
        val working: Boolean = false,
    ) {
        val searched: Int get() = results.values.count { it !is SourceSearch.Loading }
        val searching: Boolean get() = results.values.any { it is SourceSearch.Loading }
        val multipleLanguages: Boolean get() = sources.filter { it.id != 0L }.distinctBy { it.lang }.size > 1
        val mangas: List<ServerManga> get() = groups.flatMap { group -> group.entries.map { it.manga } }

        fun withResults(values: Map<Long, SourceSearch>) = copy(
            results = values,
            groups = groupSearchResults(sources, values.mapNotNull { (id, result) -> (result as? SourceSearch.Success)?.let { id to it.mangas } }.toMap(), submittedQuery),
        )
    }
}

@Composable
internal fun SuwayomiGlobalSearchPresenter(initialQuery: String) {
    val backend = remember { Injekt.get<SuwayomiBackend>() }
    val current by backend.session.collectAsState()
    val expected by rememberSaveable { mutableStateOf(current?.id) }
    val session = current?.takeIf { it.id == expected }
    val navigator = LocalNavigator.currentOrThrow
    if (session == null) {
        ConnectionError(SuwayomiFailure.SESSION_CHANGED, { navigator.pop() })
        return
    }
    val model = navigator.lastItem.rememberScreenModel { SuwayomiGlobalSearchModel(session.id, initialQuery) }
    val state by model.state.collectAsState()
    val counts by model.chapterCounts.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error) { state.error?.let { snackbar.showSnackbar(context.stringResource(failureResource(it))) } }
    BackHandler(state.selectionMode) { model.toggleSelection() }
    val open: (ServerManga) -> Unit = { navigator.push(serverMangaScreen(session.id, it.id)) }
    Scaffold(
        topBar = { behavior ->
            if (state.selectionMode) {
                BulkSelectionToolbar(selectedCount = state.selected.size, isRunning = state.working, onClickClearSelection = model::toggleSelection, onChangeCategoryClick = { model.confirm() }, onSelectAll = { model.selectAll(false) }, onReverseSelection = { model.selectAll(true) })
            } else {
                SuwayomiSearchToolbar(state, behavior, navigateUp = { navigator.pop() }, onQuery = model::query, onSearch = model::search, onToggleSelection = model::toggleSelection)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (state.loadingSources) {
            LoadingScreen()
        } else if (state.sources.isEmpty() && state.error != null) {
            ConnectionError(state.error!!, { model.loadSources() })
        } else {
            SuwayomiSearchResults(
                sessionId = session.id,
                state = state,
                counts = counts,
                contentPadding = padding,
                onVisible = model.chapterCounts::visible,
                onRetryCount = model.chapterCounts::retry,
                onClick = { if (state.selectionMode) model.select(it) else open(it) },
                onLongClick = { if (state.selectionMode) open(it) else model.confirm(it) },
                onRetrySources = model::retryFailed,
                onOpenSource = { navigator.push(SuwayomiSourceScreen(session.id, it, initialQuery = state.submittedQuery)) },
            )
        }
    }
    state.confirmation?.let { favorite ->
        AlertDialog(onDismissRequest = model::dismiss, title = { Text(stringResource(if (favorite) KMR.strings.suwayomi_add_library else KMR.strings.suwayomi_remove_library)) }, text = { Text(stringResource(KMR.strings.suwayomi_bulk_notice, state.selected.size)) }, confirmButton = { TextButton(onClick = { model.favorite() }) { Text(stringResource(MR.strings.action_ok)) } }, dismissButton = { TextButton(onClick = model::dismiss) { Text(stringResource(MR.strings.action_cancel)) } })
    }
}
// KMK <--

// KMK -->
package eu.kanade.tachiyomi.ui.suwayomi

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.browse.components.bulkSelectionButton
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.data.suwayomi.ServerManga
import eu.kanade.tachiyomi.data.suwayomi.ServerSource
import eu.kanade.tachiyomi.data.suwayomi.SuwayomiImages
import eu.kanade.tachiyomi.data.suwayomi.coverUrl
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

private const val TITLE_KEY = "title-"
private const val TITLES_PER_PAGE = 20

@Composable
internal fun SuwayomiSearchToolbar(
    state: SuwayomiGlobalSearchModel.State,
    scrollBehavior: TopAppBarScrollBehavior,
    navigateUp: () -> Unit,
    onQuery: (String?) -> Unit,
    onSearch: (String) -> Unit,
    onToggleSelection: () -> Unit,
) {
    Box {
        SearchToolbar(
            searchQuery = state.query,
            onChangeSearchQuery = onQuery,
            onSearch = onSearch,
            onClickCloseSearch = navigateUp,
            navigateUp = navigateUp,
            scrollBehavior = scrollBehavior,
            actions = { AppBarActions(persistentListOf(bulkSelectionButton(state.working, onToggleSelection))) },
        )
        if (state.searching) {
            LinearProgressIndicator(
                progress = { state.searched.toFloat() / state.results.size },
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            )
        }
    }
}

/** Results of a server search, one row per title with every source that carries it. */
@Composable
internal fun SuwayomiSearchResults(
    sessionId: String,
    state: SuwayomiGlobalSearchModel.State,
    counts: Map<MigrationCountKey, MigrationChapterCount>,
    contentPadding: PaddingValues,
    onVisible: (List<ServerManga>) -> Unit,
    onRetryCount: (ServerManga) -> Unit,
    onClick: (ServerManga) -> Unit,
    onLongClick: (ServerManga) -> Unit,
    onRetrySources: () -> Unit,
    onOpenSource: (ServerSource) -> Unit,
) {
    // A new search starts from the top; returning from a title restores the previous position.
    val listState = rememberSaveable(state.search, saver = LazyListState.Saver) { LazyListState() }
    var limit by rememberSaveable(state.search) { mutableIntStateOf(TITLES_PER_PAGE) }
    var expandedTitles by rememberSaveable(state.search) { mutableStateOf(emptyList<String>()) }
    var showSources by rememberSaveable(state.search) { mutableStateOf(false) }

    val groups by rememberUpdatedState(state.groups)
    val reportVisible by rememberUpdatedState(onVisible)
    LaunchedEffect(listState) {
        try {
            snapshotFlow {
                val keys = listState.layoutInfo.visibleItemsInfo.mapNotNull { (it.key as? String)?.takeIf { key -> key.startsWith(TITLE_KEY) }?.removePrefix(TITLE_KEY) }.toSet()
                groups.filter { it.key in keys }.flatMap { group -> group.shown(group.key in expandedTitles).map { it.manga } }
            }.distinctUntilChanged().collect { reportVisible(it) }
        } finally {
            reportVisible(emptyList())
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        if (state.submittedQuery.isEmpty()) {
            item(key = "hint") {
                Text(
                    stringResource(KMR.strings.suwayomi_search_hint),
                    Modifier.fillMaxWidth().padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }
        // Always first, so titles arriving above the others stay visible while the list is at the top.
        item(key = "status") { SearchStatus(state) }
        items(state.groups.take(limit), key = { TITLE_KEY + it.key }, contentType = { "title" }) { group ->
            SearchTitleRow(
                sessionId = sessionId,
                group = group,
                expanded = group.key in expandedTitles,
                showLanguage = state.multipleLanguages,
                counts = counts,
                selectionMode = state.selectionMode,
                selected = state.selected,
                onExpand = { expandedTitles = expandedTitles + group.key },
                onRetryCount = onRetryCount,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = Modifier.animateItem(),
            )
        }
        if (state.groups.size > limit) {
            item(key = "more") {
                TextButton(onClick = { limit += TITLES_PER_PAGE }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text(stringResource(KMR.strings.suwayomi_search_more_titles, state.groups.size - limit))
                }
            }
        }
        searchSources(sessionId, state, showSources, { showSources = !showSources }, onRetrySources, onOpenSource)
    }
}

private fun LazyListScope.searchSources(
    sessionId: String,
    state: SuwayomiGlobalSearchModel.State,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (ServerSource) -> Unit,
) {
    val pending = state.sources.filter { state.results[it.id] is SourceSearch.Loading }
    val failed = state.sources.filter { state.results[it.id] is SourceSearch.Error }
    val empty = state.sources.count { (state.results[it.id] as? SourceSearch.Success)?.mangas?.isEmpty() == true }
    if (pending.isEmpty() && state.groups.isEmpty()) {
        item(key = "empty") {
            MigrationEmpty(Icons.Outlined.SearchOff, stringResource(MR.strings.no_results_found), stringResource(KMR.strings.suwayomi_search_empty_hint))
        }
    }
    if (pending.isNotEmpty()) {
        item(key = "pending") {
            SearchSourceLine({ CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }) {
                val others = pending.size - 1
                Text(
                    if (others == 0) stringResource(KMR.strings.suwayomi_search_pending, pending.first().name) else pluralStringResource(KMR.plurals.suwayomi_search_pending_others, others, pending.first().name, others),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    item(key = "sources-divider") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
    if (failed.isNotEmpty()) {
        item(key = "failed") {
            SearchSourceLine({ Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) }) {
                Text(
                    if (failed.size == 1) stringResource(KMR.strings.suwayomi_search_failed, failed.first().name) else pluralStringResource(KMR.plurals.suwayomi_search_failed_sources, failed.size, failed.size),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onRetry) { Text(stringResource(KMR.strings.suwayomi_retry)) }
            }
        }
    }
    item(key = "sources") {
        SearchSourceLine({ Icon(Icons.Outlined.Explore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }, Modifier.clickable(role = Role.Button, onClick = onToggle)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(KMR.strings.suwayomi_search_all_sources), style = MaterialTheme.typography.bodyMedium)
                if (empty > 0) Text(pluralStringResource(KMR.plurals.suwayomi_search_sources_empty, empty, empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                stringResource(if (expanded) KMR.strings.suwayomi_search_hide_sources else KMR.strings.suwayomi_search_show_sources),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (expanded) {
        items(state.sources, key = { "source-${it.id}" }, contentType = { "source" }) { source ->
            SearchSourceLine({ MigrationProviderIcon(sessionId, source, Modifier.size(24.dp)) }, Modifier.animateItem().clickable(role = Role.Button) { onOpen(source) }) {
                Column(Modifier.weight(1f)) {
                    Text(source.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val result = state.results[source.id]
                    val details = listOfNotNull(
                        source.languageName().takeIf { state.multipleLanguages && it.isNotBlank() },
                        when (result) {
                            is SourceSearch.Success -> if (result.mangas.isEmpty()) stringResource(MR.strings.no_results_found) else pluralStringResource(KMR.plurals.suwayomi_search_titles, result.mangas.size, result.mangas.size)
                            is SourceSearch.Error -> failureText(result.failure)
                            else -> null
                        },
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = if (result is SourceSearch.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.results[source.id] is SourceSearch.Loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SearchStatus(state: SuwayomiGlobalSearchModel.State) {
    val titles = pluralStringResource(KMR.plurals.suwayomi_search_titles, state.groups.size, state.groups.size)
    val matching = state.results.values.count { it is SourceSearch.Success && it.mangas.isNotEmpty() }
    Text(
        when {
            state.searching && state.groups.isEmpty() -> stringResource(KMR.strings.suwayomi_search_progress, state.searched, state.results.size)
            state.searching -> stringResource(KMR.strings.suwayomi_search_progress_titles, titles, state.searched, state.results.size)
            else -> stringResource(KMR.strings.suwayomi_search_summary, titles, pluralStringResource(KMR.plurals.suwayomi_search_sources, matching, matching))
        },
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SearchSourceLine(leading: @Composable () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { leading() }
        content()
    }
}

@Composable
private fun SearchTitleRow(
    sessionId: String,
    group: SearchTitleGroup,
    expanded: Boolean,
    showLanguage: Boolean,
    counts: Map<MigrationCountKey, MigrationChapterCount>,
    selectionMode: Boolean,
    selected: Set<Int>,
    onExpand: () -> Unit,
    onRetryCount: (ServerManga) -> Unit,
    onClick: (ServerManga) -> Unit,
    onLongClick: (ServerManga) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = group.shown(expanded)
    val chapterCounts = entries.map { counts[it.manga.migrationCountKey()]?.count }
    // Emphasise the most complete source once every displayed count is known and they actually differ.
    val best = chapterCounts.filterNotNull().takeIf { it.size == entries.size && it.distinct().size > 1 }?.max()
    // While selecting, only the source rows act: a title can stand for several entries.
    val open = Modifier.clickable(enabled = !selectionMode, role = Role.Button) { onClick(group.preferred.manga) }
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.width(92.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).then(open),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Filled.MenuBook, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            group.preferred.manga.coverUrl()?.let { AsyncImage(SuwayomiImages.url(sessionId, it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f).animateContentSize()) {
            Text(
                group.title,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(open).padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            entries.forEachIndexed { index, entry ->
                HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                SearchEntryRow(
                    sessionId = sessionId,
                    entry = entry,
                    details = listOfNotNull(
                        entry.source.languageName().takeIf { showLanguage && it.isNotBlank() },
                        entry.manga.title.takeIf { !it.equals(group.title, ignoreCase = true) },
                    ).joinToString(" · "),
                    count = counts[entry.manga.migrationCountKey()],
                    emphasised = best != null && chapterCounts[index] == best,
                    selectionMode = selectionMode,
                    isSelected = entry.manga.id in selected,
                    onRetryCount = { onRetryCount(entry.manga) },
                    onClick = { onClick(entry.manga) },
                    onLongClick = { onLongClick(entry.manga) },
                )
            }
            if (entries.size < group.entries.size) {
                TextButton(onClick = onExpand) {
                    val hidden = group.entries.size - entries.size
                    Text(pluralStringResource(KMR.plurals.suwayomi_search_more_sources, hidden, hidden))
                }
            }
        }
    }
}

@Composable
private fun SearchEntryRow(
    sessionId: String,
    entry: SearchEntry,
    details: String,
    count: MigrationChapterCount?,
    emphasised: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onRetryCount: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { if (selectionMode) selected = isSelected }
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MigrationProviderIcon(sessionId, entry.source, Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.source.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.manga.user.inLibrary) Text(stringResource(MR.strings.in_library), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            count?.count != null -> Text(
                pluralStringResource(KMR.plurals.suwayomi_migration_provider_chapters, count.count, count.count),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasised) FontWeight.Bold else null,
                color = if (emphasised) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            count?.error != null -> IconButton(onClick = onRetryCount) {
                Icon(Icons.Outlined.Refresh, stringResource(KMR.strings.suwayomi_search_retry_count), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            count?.loading == true -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
        if (selectionMode) Checkbox(checked = isSelected, onCheckedChange = null)
    }
}

/** The server's local source has no real language. */
private fun ServerSource.languageName(): String = if (id == 0L) "" else LocaleHelper.getLocalizedDisplayName(lang)
// KMK <--

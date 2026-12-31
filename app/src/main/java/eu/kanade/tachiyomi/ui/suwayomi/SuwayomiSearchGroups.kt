// KMK -->
package eu.kanade.tachiyomi.ui.suwayomi

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.data.suwayomi.ServerManga
import eu.kanade.tachiyomi.data.suwayomi.ServerSource
import java.text.Normalizer
import java.util.Locale

@Immutable
internal data class SearchEntry(val source: ServerSource, val manga: ServerManga)

/** One title and every source entry carrying it, in the server's source order. */
@Immutable
internal data class SearchTitleGroup(val key: String, val entries: List<SearchEntry>) {
    val title: String get() = entries.first().manga.title

    /** The entry opened from the cover: the one already in the library, otherwise the first source's. */
    val preferred: SearchEntry get() = entries.firstOrNull { it.manga.user.inLibrary } ?: entries.first()

    fun shown(expanded: Boolean): List<SearchEntry> = if (expanded || entries.size <= COLLAPSED_ENTRIES + 1) entries else entries.take(COLLAPSED_ENTRIES)

    private companion object {
        const val COLLAPSED_ENTRIES = 4
    }
}

private val apostrophes = Regex("['’‘ʼ`]")
private val separators = Regex("[^\\p{L}\\p{M}\\p{N}]+")

/** Titles are the same only when they differ by nothing more than case, width, spacing or punctuation. */
internal fun searchTitleKey(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT)
    .replace(apostrophes, "")
    .replace(separators, " ")
    .trim()
    .ifEmpty { title.trim() }

/**
 * Merge source results by title, closest match to [query] first. A title's place depends on how it matches the query,
 * then on how high its sources rank it, so late responses rarely move titles that are already displayed.
 */
internal fun groupSearchResults(sources: List<ServerSource>, results: Map<Long, List<ServerManga>>, query: String): List<SearchTitleGroup> {
    val entries = linkedMapOf<String, MutableList<SearchEntry>>()
    val positions = mutableMapOf<String, Int>()
    sources.forEach { source ->
        results[source.id].orEmpty().distinctBy { it.id }.forEachIndexed { index, manga ->
            val key = searchTitleKey(manga.title)
            entries.getOrPut(key) { mutableListOf() } += SearchEntry(source, manga)
            positions[key] = minOf(index, positions[key] ?: index)
        }
    }
    val wanted = searchTitleKey(query)
    val words = wanted.split(' ')
    fun distance(key: String) = when {
        key == wanted -> 0
        key.startsWith(wanted) -> 1
        words.all { it in key } -> 2
        else -> 3
    }
    return entries.map { (key, values) -> SearchTitleGroup(key, values) }
        .sortedWith(compareBy({ distance(it.key) }, { positions.getValue(it.key) }))
}
// KMK <--

// KMK -->
package eu.kanade.tachiyomi.ui.suwayomi

import eu.kanade.tachiyomi.data.suwayomi.ServerManga
import eu.kanade.tachiyomi.data.suwayomi.ServerMangaUser
import eu.kanade.tachiyomi.data.suwayomi.ServerSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class SuwayomiSearchGroupsTest {
    private val first = ServerSource(1, "First", "en", "", false)
    private val second = ServerSource(2, "Second", "en", "", false)
    private fun manga(id: Int, source: ServerSource, title: String, inLibrary: Boolean = false) = ServerManga(id, source.id, title, user = ServerMangaUser(inLibrary), url = "/$id")

    @Test
    fun `titles differing only by case, width or punctuation share one group`() {
        assertEquals(searchTitleKey("Noble Lady’s Guide"), searchTitleKey("noble  lady's guide!"))
        assertEquals(searchTitleKey("Re:Zero"), searchTitleKey("ＲＥ： zero"))
        assertNotEquals(searchTitleKey("Noble Lady"), searchTitleKey("Noble Lady 2"))
        assertNotEquals(searchTitleKey("세상에 나쁜 영애는 없다"), searchTitleKey("나태공자 노력천재 되다"))
    }

    @Test
    fun `titles made only of symbols stay distinct`() {
        assertEquals("!!", searchTitleKey(" !! "))
        val groups = groupSearchResults(listOf(first), mapOf(1L to listOf(manga(1, first, "!!"), manga(2, first, "??"))), "query")
        assertEquals(2, groups.size)
    }

    @Test
    fun `groups keep every source entry in source order, including duplicates within one source`() {
        val groups = groupSearchResults(
            listOf(first, second),
            // Responses arrive in any order.
            mapOf(2L to listOf(manga(3, second, "Noble Lady"), manga(4, second, "NOBLE LADY")), 1L to listOf(manga(1, first, "Noble lady"))),
            "noble lady",
        )
        assertEquals(listOf(1, 3, 4), groups.single().entries.map { it.manga.id })
        assertEquals("Noble lady", groups.single().title)
    }

    @Test
    fun `closest titles come first, then the rank given by sources`() {
        val groups = groupSearchResults(
            listOf(first, second),
            mapOf(
                1L to listOf(manga(1, first, "Unrelated"), manga(2, first, "Reformation of the Noble Lady"), manga(3, first, "Noble Lady Reformation Guide")),
                2L to listOf(manga(4, second, "Other"), manga(5, second, "Noble Lady Reformation")),
            ),
            "Noble lady reformation",
        )
        assertEquals(listOf(5, 3, 2, 1, 4), groups.map { it.entries.single().manga.id })
    }

    @Test
    fun `the library entry is preferred and long source lists collapse`() {
        val entries = (1..6).map { SearchEntry(first, manga(it, first, "Title", inLibrary = it == 3)) }
        val group = SearchTitleGroup("title", entries)
        assertEquals(3, group.preferred.manga.id)
        assertEquals(4, group.shown(false).size)
        assertEquals(6, group.shown(true).size)
        // Hiding a single source would take as much room as showing it.
        assertEquals(5, group.copy(entries = entries.take(5)).shown(false).size)
    }
}
// KMK <--

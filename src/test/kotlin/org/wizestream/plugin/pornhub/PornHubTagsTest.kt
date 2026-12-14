/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import com.grack.nanojson.JsonObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class PornHubTagsTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test fun extractsDeclaredTagsWithoutExtraRequests() {
        val page = Jsoup.parse("""<meta property="video:tag" content="Science"><meta name="keywords" content="Music, Nature, Science">""")
        val schema = JsonObject().apply { put("keywords", listOf("Science", "History", "", "x".repeat(161))) }
        assertEquals(listOf("Science", "History", "Music", "Nature"), PornHubTagMetadata.read(page, schema))
    }

    @Test fun paginatesPublishedLabelsAndRejectsStaleScope() {
        val catalog = PornHubTagCatalog(77, {
            listOf(PornHubKioskFilters.Choice("a", "Science", "https://example.invalid/"),
                PornHubKioskFilters.Choice("b", "Nature", "https://example.invalid/"))
        }, { error("No network requests in this fixture") })
        val request = TagBrowseRequest(context, "", emptyMap(), 1)
        val first = catalog.getTags(request, null)
        assertEquals(listOf("a"), first.entries.map { it.id })
        assertEquals(listOf("b"), catalog.getTags(request, first.nextCursor).entries.map { it.id })
        assertThrows(ParsingException::class.java) {
            catalog.getTags(TagBrowseRequest(context, "Nature", emptyMap(), 1), first.nextCursor)
        }
        assertThrows(ParsingException::class.java) {
            catalog.getTagContent(TagContentRequest(context, listOf("unknown"), TagCombination.ALL, emptyList(), emptyMap()), null)
        }
    }
}

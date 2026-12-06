/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.localization.ContentCountry

class PornHubKioskFiltersTest {
    @Test
    fun publishedAlternativesAreScopedDeduplicatedAndSearchable() {
        val document = Jsoup.parse("""
            <nav>
            <a href="?o=mv&amp;t=m">Monthly ranking</a>
            <a href="?t=m&amp;o=mv&amp;page=1">Duplicate</a>
            <a href="?c=123">Fixture category</a>
            <a href="?o=mv&amp;page=2">Continuation</a>
            <a href="?o=mv&amp;redirect=example">Unknown parameter</a>
            <a href="https://example.invalid/video?o=mv">Foreign</a>
            <a href="/account?o=mv">Unrelated</a>
            </nav>
        """.trimIndent(), PornHubUrls.listingUrl())
        val choices = PornHubKioskFilters.readChoices(document)
        assertEquals(listOf("Monthly ranking", "Fixture category"), choices.map { it.label })
        assertTrue(choices.all { it.id.length == 64 })
        assertEquals(listOf("Monthly ranking"), PornHubKioskFilters.optionPage(choices, "monthly", null, "en-US").options.map { it.label })
        assertThrows(ParsingException::class.java) {
            PornHubCatalog.validateContinuation(choices[1].url, choices[0].url)
        }
    }

    @Test
    fun optionCursorCannotMoveBetweenQueriesOrLocales() {
        val choices = (0..40).map { PornHubKioskFilters.Choice(it.toString(), "Option " + it, PornHubUrls.listingUrl()) }
        val page = PornHubKioskFilters.optionPage(choices, "", null, "en-US")
        assertEquals(40, page.options.size)
        val cursor = requireNotNull(page.nextCursor)
        assertEquals(1, PornHubKioskFilters.optionPage(choices, "", cursor, "en-US").options.size)
        assertThrows(ParsingException::class.java) { PornHubKioskFilters.optionPage(choices, "", cursor, "fr-CA") }
    }

    @Test
    fun defaultAndInvalidSelectionNeverRequireMetadata() {
        val filters = PornHubKioskFilters()
        val request = KioskBrowseRequest(PornHubService.VIDEOS_KIOSK, Localization.DEFAULT, ContentCountry.DEFAULT, emptyMap())
        assertEquals(PornHubUrls.listingUrl(), filters.selectedUrl(request))
        val invalid = KioskBrowseRequest(PornHubService.VIDEOS_KIOSK, Localization.DEFAULT, ContentCountry.DEFAULT, mapOf("listing" to listOf("https://example.invalid")))
        assertThrows(ParsingException::class.java) { filters.selectedUrl(invalid) }
    }
}

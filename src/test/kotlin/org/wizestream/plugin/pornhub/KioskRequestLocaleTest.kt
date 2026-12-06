/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class KioskRequestLocaleTest {
    @Test
    fun selectedCountryFormsAValidatedLanguagePreference() {
        val locale = KioskRequestLocale.capture(Localization("fr", "FR"), ContentCountry("ca"))
        assertEquals("fr-CA,fr;q=0.8", locale.acceptLanguage)
        val invalid = KioskRequestLocale.capture(Localization("bad\r\nheader"), ContentCountry("invalid"))
        assertEquals("en-US,en;q=0.8", invalid.acceptLanguage)
    }

    @Test
    fun continuationRetainsProviderStateAndCannotCrossLocale() {
        val locale = KioskRequestLocale.capture(Localization("en"), ContentCountry("CA"))
        val next = Page("https://example.invalid/next", null, listOf("seen"), null, null)
        val result = locale.bind(InfoItemsPage<StreamInfoItem>(emptyList(), next, emptyList(), 2))
        val continuation = requireNotNull(result.nextPage)
        assertEquals(next.url, continuation.url)
        assertEquals(next.ids, continuation.ids)
        assertEquals(2, result.filteredCount)
        locale.requireMatching(continuation)
        assertThrows(ParsingException::class.java) {
            KioskRequestLocale.capture(Localization("en"), ContentCountry("GB")).requireMatching(continuation)
        }
        assertThrows(ParsingException::class.java) {
            KioskRequestLocale.capture(Localization("fr"), ContentCountry("CA")).requireMatching(continuation)
        }
        assertThrows(ParsingException::class.java) { locale.requireMatching(next) }
    }
}

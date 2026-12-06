/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import java.util.Locale
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** HTTP language preference only: it never changes network location or access restrictions. */
internal class KioskRequestLocale private constructor(private val language: String, private val region: String) {
    val acceptLanguage: String get() = "$language-$region,$language;q=0.8"
    private val scope: String get() = "kiosk-locale-v1:$language-$region"

    fun bind(result: InfoItemsPage<StreamInfoItem>): InfoItemsPage<StreamInfoItem> {
        val next = result.nextPage ?: return result
        // Keep provider continuation URL and any deduplication state intact. Scope is local only.
        return InfoItemsPage(result.items, Page(next.url, scope, next.ids, next.cookies, next.body), result.errors, result.filteredCount)
    }

    fun requireMatching(page: Page) {
        if (page.id != scope) throw ParsingException("Kiosk language or country changed; refresh the listing")
    }

    companion object {
        fun capture(localization: Localization, country: ContentCountry): KioskRequestLocale {
            val language = localization.languageCode.lowercase(Locale.ROOT).takeIf { it in Locale.getISOLanguages() } ?: "en"
            val region = country.countryCode.uppercase(Locale.ROOT).takeIf { it in Locale.getISOCountries() } ?: "US"
            return KioskRequestLocale(language, region)
        }
    }
}

/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterKind
import org.schabi.newpipe.extractor.plugin.KioskFilterOption
import org.schabi.newpipe.extractor.plugin.KioskFilterOptionsPage

/** Select complete, provider-published listing routes; never synthesize combinations or run scripts. */
internal class PornHubKioskFilters {
    private data class Snapshot(val language: String, val time: Long, val options: List<Choice>)

    @Volatile private var snapshot: Snapshot? = null

    fun groups(request: KioskBrowseRequest): List<KioskFilterGroup> {
        val selected = selection(request)
        val catalog = catalog(request)
        if (selected != null && catalog.none { it.id == selected }) throw ParsingException("Discovery option is no longer available")
        return if (catalog.isEmpty()) emptyList() else listOf(
            KioskFilterGroup(GROUP, "Discovery listing", KioskFilterKind.OTHER, 1, true, catalog.take(PAGE_SIZE).map(Choice::option))
        )
    }

    fun selectedUrl(request: KioskBrowseRequest): String {
        val selected = selection(request) ?: return PornHubUrls.listingUrl()
        return catalog(request).firstOrNull { it.id == selected }?.url
            ?: throw ParsingException("Discovery option is no longer available")
    }

    fun options(request: KioskBrowseRequest, groupId: String, query: String, cursor: String?): KioskFilterOptionsPage {
        selection(request)
        if (groupId != GROUP || query.length > 128 || query.any(Char::isISOControl)) throw ParsingException("Invalid discovery option search")
        return optionPage(catalog(request), query, cursor, KioskRequestLocale.capture(request.localization, request.contentCountry).acceptLanguage)
    }

    private fun selection(request: KioskBrowseRequest): String? {
        if (request.kioskId != PornHubService.VIDEOS_KIOSK || request.selections.keys.any { it != GROUP }) {
            throw ParsingException("Unknown discovery filter")
        }
        val selected = request.selections[GROUP].orEmpty()
        if (selected.size > 1 || selected.any { !it.matches(Regex("[a-f0-9]{64}")) }) throw ParsingException("Invalid discovery option")
        return selected.singleOrNull()
    }

    /** Only observed tag-specific routes qualify for the native Tags contract. */
    fun tagChoices(request: KioskBrowseRequest): List<Choice> = catalog(request).filter { choice ->
        runCatching {
            val parameters = PornHubUrls.parameters(URI(choice.url)).map { it.first }.toSet() - "page"
            parameters.size == 1 && parameters.single() in setOf("tag", "tags")
        }.getOrDefault(false)
    }

    private fun catalog(request: KioskBrowseRequest): List<Choice> {
        val language = KioskRequestLocale.capture(request.localization, request.contentCountry).acceptLanguage
        val now = System.nanoTime()
        snapshot?.takeIf { it.language == language && now - it.time in 0..TimeUnit.SECONDS.toNanos(30) }?.let { return it.options }
        val initial = PornHubUrls.listingUrl()
        val document = PornHubClient(NewPipe.getDownloader()).getPage(initial, language)
        PornHubCatalog.validateContinuation(document.location().ifBlank { initial }, initial, 1)
        val choices = readChoices(document)
        snapshot = Snapshot(language, System.nanoTime(), choices)
        return choices
    }

    internal data class Choice(val id: String, val label: String, val url: String) {
        fun option() = KioskFilterOption(id, label)
    }

    companion object {
        private const val GROUP = "listing"
        private const val PAGE_SIZE = 40
        private const val MAX_CHOICES = 1000
        private val allowedKeys = setOf("o", "t", "c", "category", "tag", "tags")

        internal fun readChoices(document: Document): List<Choice> {
            val found = linkedMapOf<String, Choice>()
            for (link in document.select("a[href]").asSequence().take(10000)) {
                if (link.parents().any { it.hasClass("videoblock") || it.hasClass("pagination") || it.hasClass("page_next") }) continue
                val label = link.text().trim()
                if (label.isBlank() || label.length > 160 || label.any(Char::isISOControl)) continue
                val href = link.attr("href").trim()
                val absolute = runCatching {
                    if (href.startsWith('?')) document.location().substringBefore('?') + href
                    else URI(document.location()).resolve(href).toString()
                }.getOrNull() ?: continue
                val identity = routeIdentity(absolute) ?: continue
                val id = hash(identity)
                found.putIfAbsent(id, Choice(id, label, absolute))
                if (found.size >= MAX_CHOICES) break
            }
            return found.values.toList()
        }

        /** Only first-page alternatives of the existing listing, with bounded known filter keys. */
        private fun routeIdentity(url: String): String? = runCatching {
            val uri = URI(PornHubUrls.siteUrl(url))
            if (URI(url).rawFragment != null || uri.path.trimEnd('/') != "/video") return null
            val pairs = PornHubUrls.parameters(uri)
            if (pairs.map { it.first }.distinct().size != pairs.size) return null
            val values = pairs.toMap()
            if (values["page"] != null && values["page"] != "1") return null
            val filters = values.filterKeys { it != "page" }
            if (filters.isEmpty() || filters.keys.any { it !in allowedKeys } ||
                filters.values.any { it.isBlank() || it.length > 128 || it.any(Char::isISOControl) }) return null
            "/video?" + filters.toSortedMap().entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
            }
        }.getOrNull()

        internal fun optionPage(choices: List<Choice>, query: String, cursor: String?, language: String): KioskFilterOptionsPage {
            val matches = choices.filter { it.label.contains(query, ignoreCase = true) }
            val fingerprint = hash(language + "|" + query + "|" + matches.joinToString(",") { it.id })
            val offset = if (cursor == null) 0 else {
                val pieces = cursor.split(':')
                if (pieces.size != 2 || pieces[0] != fingerprint) throw ParsingException("Stale discovery option cursor")
                pieces[1].toIntOrNull()?.takeIf { it in 1 until matches.size && it % PAGE_SIZE == 0 }
                    ?: throw ParsingException("Invalid discovery option cursor")
            }
            val options = matches.drop(offset).take(PAGE_SIZE)
            val next = if (offset + options.size < matches.size) fingerprint + ":" + (offset + options.size) else null
            return KioskFilterOptionsPage(options.map(Choice::option), next)
        }

        private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

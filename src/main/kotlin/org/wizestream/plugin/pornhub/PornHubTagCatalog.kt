/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.UUID
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

/** Reuse provider-published kiosk routes and their existing access and page validation. */
internal class PornHubTagCatalog(
    private val serviceId: Int,
    private val choices: (KioskBrowseRequest) -> List<PornHubKioskFilters.Choice>,
    private val open: (KioskBrowseRequest) -> KioskExtractor<*>
) : TagCatalogProvider {
    private class ContentState(
        val request: WeakReference<TagContentRequest>,
        val extractor: KioskExtractor<*>,
        var items: List<InfoItem>,
        var next: Page?,
        var cursor: String? = null,
        var pages: Int = 1
    )

    private var content: ContentState? = null

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true, true, emptyList(), emptyList(), setOf(TagCombination.ALL), false, false
    )

    private fun kiosk(context: TagQueryContext, id: String? = null) = KioskBrowseRequest(
        PornHubService.VIDEOS_KIOSK, context.localization, context.contentCountry,
        if (id == null) emptyMap() else mapOf("listing" to listOf(id))
    )

    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        if (request.selections.isNotEmpty()) throw ParsingException("Unsupported tag filter")
        val matches = choices(kiosk(request.context)).filter { it.label.contains(request.query, ignoreCase = true) }
        val scope = MessageDigest.getInstance("SHA-256")
            .digest((request.context.toString() + "|" + request.query + "|" + request.pageSize + "|" +
                matches.joinToString(",") { it.id }).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val offset = if (cursor == null) 0 else {
            val parts = cursor.split(':')
            if (parts.size != 2 || parts[0] != scope) throw ParsingException("Stale tag catalog cursor")
            parts[1].toIntOrNull()?.takeIf { it in 1 until matches.size && it % request.pageSize == 0 }
                ?: throw ParsingException("Invalid tag catalog cursor")
        }
        val entries = matches.drop(offset).take(request.pageSize).map { TagCatalogEntry(it.id, it.label, null) }
        val end = offset + entries.size
        return TagPage(entries, if (end < matches.size) "$scope:$end" else null)
    }

    @Synchronized
    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        if (request.tagIds.size != 1 || request.combination != TagCombination.ALL ||
            request.excludedTagIds.isNotEmpty() || request.selections.isNotEmpty()
        ) throw ParsingException("Only one published tag route is supported")
        val state = if (cursor == null) {
            content = null
            val id = request.tagIds.single()
            if (choices(kiosk(request.context)).none { it.id == id }) throw ParsingException("Tag route is unavailable")
            val extractor = open(kiosk(request.context, id))
            extractor.fetchPage()
            val page = extractor.initialPage
            ContentState(WeakReference(request), extractor, checkedItems(page.items),
                page.nextPage.takeIf { page.hasNextPage() })
        } else {
            val saved = content ?: throw ParsingException("Tag session expired")
            if (saved.request.get() !== request || saved.cursor != cursor) throw ParsingException("Stale tag content cursor")
            if (saved.items.isEmpty()) {
                val next = saved.next ?: throw ParsingException("No next tag page")
                if (saved.pages >= 100) throw ParsingException("Tag page limit reached")
                val page = saved.extractor.getPage(next)
                saved.items = checkedItems(page.items)
                saved.next = page.nextPage.takeIf { page.hasNextPage() }
                saved.pages++
            }
            saved
        }
        if (Thread.currentThread().isInterrupted) {
            content = null
            throw InterruptedException("Tag request cancelled")
        }
        val items = state.items.take(request.pageSize)
        state.items = state.items.drop(items.size)
        val next = if (state.items.isNotEmpty() || (state.next != null && state.pages < 100)) UUID.randomUUID().toString() else null
        state.cursor = next
        content = state.takeIf { next != null }
        return TagContentPage(items, emptyList(), next)
    }

    private fun checkedItems(items: List<InfoItem>): List<InfoItem> {
        if (items.size > 1000 || items.any { it.serviceId != serviceId }) {
            throw ParsingException("Invalid provider tag page")
        }
        return items.toList()
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage =
        throw ParsingException("No additional native tag facets")
}

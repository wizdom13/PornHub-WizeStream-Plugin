/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.pornhub

import com.grack.nanojson.JsonObject
import org.jsoup.nodes.Document

/** Read declared metadata from the already fetched document; no extra request. */
internal object PornHubTagMetadata {
    fun read(page: Document, schema: JsonObject): List<String> {
        val labels = LinkedHashSet<String>()
        fun add(value: String) {
            val label = value.trim()
            if (labels.size < 100 && label.isNotBlank() && label.length <= 160 &&
                label.none(Char::isISOControl)
            ) labels.add(label)
        }
        fun keywords(value: String) {
            if (value.length <= 32_000) value.split(',').take(200).forEach(::add)
        }
        when (val value = schema["keywords"]) {
            is String -> keywords(value)
            is List<*> -> value.asSequence().take(200).filterIsInstance<String>().forEach(::add)
        }
        page.select("meta[property=video:tag][content]").take(200).forEach { add(it.attr("content")) }
        page.select("meta[name=keywords][content]").take(10).forEach { keywords(it.attr("content")) }
        return labels.toList()
    }
}

package com.ondalive.app

import java.text.Normalizer
import java.util.Locale

private val accentMarks = Regex("""\p{M}+""")
private val wordSeparators = Regex("""[^\p{L}\p{N}]+""")

internal fun normalizeSearchText(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(accentMarks, "")
        .trim()

internal fun channelSearchTerms(query: String): List<String> {
    val text = normalizeSearchText(query)
    if (text.isEmpty()) return emptyList()
    return wordSeparators.split(text).filter { it.isNotEmpty() }.ifEmpty { listOf(text) }
}

internal class ChannelSearch(channels: List<Channel>) {
    private val searchableText by lazy {
        channels.associate { channel ->
            channel.id to normalizeSearchText("${channel.name} ${channel.group}")
        }
    }

    fun matches(channel: Channel, terms: List<String>): Boolean {
        val text = searchableText.getValue(channel.id)
        return terms.all { it in text } || channel.sources.any { source ->
            val original = normalizeSearchText("${source.channel.name} ${channel.group}")
            terms.all { it in original }
        }
    }
}

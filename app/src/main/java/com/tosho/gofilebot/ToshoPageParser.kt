package com.tosho.gofilebot

/** One GoFile link found in the "Download" box of an AnimeTosho post. */
data class ParsedLink(val label: String, val url: String)

/** One file of a multi-file release, with its own Gofile link. */
data class ParsedFile(val name: String, val url: String)

/** What we learned from reading a post page. */
sealed class PageResult {
    /** GoFile link(s) found in the Download box. */
    data class Links(
        val links: List<ParsedLink>,
        /** Two or more entries when the release is made of several files. */
        val files: List<ParsedFile> = emptyList()
    ) : PageResult()

    /** The page says the files are not cached / cannot be displayed. Ignore this post for good. */
    object NotCached : PageResult()

    /** No GoFile link in the Download box (yet). Maybe still being uploaded. */
    object NotReady : PageResult()
}

/**
 * Reads an AnimeTosho post page and returns ONLY the GoFile links that sit in the
 * "Download" box. Links in the "Extractions" box (audio, subtitles ...) and in the
 * comments are ignored.
 *
 * This is pure Kotlin on purpose (no Android / Jsoup) so it can be tested anywhere.
 */
object ToshoPageParser {

    private val TOKEN = Regex(
        """<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)\b([^>]*)>|([^<]+)""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val SCRIPT_STYLE = Regex("""<(script|style)\b.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HREF = Regex("""\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
    private val COMMENT_ATTR = Regex("""\b(?:id|class)\s*=\s*["']?[^"'>]*comment""", RegexOption.IGNORE_CASE)
    private val GOFILE = Regex("""^https?://(?:www\.)?gofile\.io/d/[A-Za-z0-9_-]+""", RegexOption.IGNORE_CASE)
    private val PART_LABEL = Regex("""^part\s*\d+$""", RegexOption.IGNORE_CASE)
    private val WHITESPACE = Regex("""\s+""")
    private val FILE_NAME = Regex("""(?i)([^\r\n<>|]*?\.(?:mkv|mp4|m4v|webm|avi|mov|ts))(?![A-Za-z0-9])""")
    private val FILES_LABEL = Regex("""(?i)^files?(\s*\(\d+\))?$""")
    private val VOID_TAGS = setOf("br", "img", "hr", "input", "meta", "link", "area", "base", "col", "source", "wbr")

    private val NOT_CACHED_PHRASES = listOf(
        "not cached", "isn't cached", "aren't cached", "wasn't cached", "weren't cached",
        "can't display", "cannot display", "can not display", "unable to display",
        "couldn't display", "could not display"
    )

    fun parse(html: String): PageResult {
        val clean = SCRIPT_STYLE.replace(html, " ")

        var downloadSeen = false
        var inDownload = false
        var inFiles = false
        var lastName = ""
        val names = LinkedHashMap<String, String>()

        var anchorHref: String? = null
        var anchorInDownload = false
        val anchorText = StringBuilder()

        var commentTag: String? = null
        var commentDepth = 0

        val visible = StringBuilder()
        val found = LinkedHashMap<String, String>()

        for (m in TOKEN.findAll(clean)) {
            val raw = m.value
            if (raw.startsWith("<!--")) continue

            val tag = m.groupValues[2].lowercase()
            if (tag.isNotEmpty()) {
                val closing = m.groupValues[1] == "/"
                val attrs = m.groupValues[3]

                // Skip everything inside a comments section.
                val ct = commentTag
                if (ct != null) {
                    if (tag == ct) {
                        if (closing) {
                            commentDepth--
                            if (commentDepth <= 0) commentTag = null
                        } else {
                            commentDepth++
                        }
                    }
                    continue
                }
                if (!closing && tag !in VOID_TAGS && COMMENT_ATTR.containsMatchIn(attrs)) {
                    commentTag = tag
                    commentDepth = 1
                    anchorHref = null
                    continue
                }

                if (tag == "a") {
                    if (closing) {
                        val href = anchorHref
                        val linkText = anchorText.toString().trim()
                        if (href != null && anchorInDownload && GOFILE.containsMatchIn(href)) {
                            val url = GOFILE.find(href)!!.value
                            val label = if (PART_LABEL.matches(linkText)) linkText else ""
                            if (!found.containsKey(url)) {
                                found[url] = label
                                names[url] = lastName
                            }
                            lastName = ""
                        } else {
                            val fileMatch = FILE_NAME.find(linkText)
                            if (fileMatch != null) lastName = fileMatch.groupValues[1].trim()
                        }
                        anchorHref = null
                    } else {
                        anchorHref = extractHref(attrs)
                        anchorInDownload = inDownload || inFiles
                        anchorText.setLength(0)
                    }
                }
            } else {
                if (commentTag != null) continue
                val text = decode(m.groupValues[4]).replace(WHITESPACE, " ")
                visible.append(text).append(' ')
                if (anchorHref != null) {
                    anchorText.append(text)
                } else {
                    val label = text.trim().trimEnd(':').trim()
                    val fileMatch = FILE_NAME.find(label)
                    if (fileMatch != null) lastName = fileMatch.groupValues[1].trim()
                    if (FILES_LABEL.matches(label)) {
                        inFiles = true
                    } else if (label.equals("Download", ignoreCase = true)) {
                        if (!downloadSeen) {
                            downloadSeen = true
                            inDownload = true
                        }
                    } else if (label.equals("Extractions", ignoreCase = true) ||
                        label.equals("Extraction", ignoreCase = true)
                    ) {
                        inDownload = false
                        inFiles = false
                    } else if (label.equals("Comments", ignoreCase = true) ||
                        label.equals("Comment", ignoreCase = true)
                    ) {
                        inFiles = false
                    }
                }
            }
        }

        if (found.isNotEmpty()) {
            val named = names.filter { it.value.isNotBlank() }
            val files = when {
                named.size >= 2 -> named.map { ParsedFile(it.value, it.key) }
                found.size >= 2 && found.values.all { it.isBlank() } ->
                    found.keys.mapIndexed { i, u -> ParsedFile("File " + (i + 1), u) }
                else -> emptyList()
            }
            return PageResult.Links(found.map { ParsedLink(it.value, it.key) }, files)
        }

        val text = visible.toString().lowercase().replace('’', '\'')
        if (NOT_CACHED_PHRASES.any { text.contains(it) }) return PageResult.NotCached
        return PageResult.NotReady
    }

    private fun extractHref(attrs: String): String? {
        val m = HREF.find(attrs) ?: return null
        val v = m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }
        return decode(v).trim()
    }

    private fun decode(s: String): String {
        if (!s.contains('&')) return s
        var out = s
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = Regex("""&#(\d+);""").replace(out) { r ->
            val code = r.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0xFFFF) code.toChar().toString() else r.value
        }
        return out.replace("&amp;", "&")
    }
}

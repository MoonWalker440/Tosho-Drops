package com.tosho.gofilebot

import java.net.URI

/** One file of a release: its AnimeTosho file page (where the media info lives). */
data class DetailFile(val name: String, val url: String, val size: String = "")

/** One block of media info, for example "Video #1" with rows like Codec / Resolution. */
data class InfoSection(val title: String, val rows: List<Pair<String, String>>)

/** A screenshot: a small preview and the full-size picture. */
data class Shot(val thumb: String, val full: String)

/**
 * Reads AnimeTosho pages: the file links and screenshots of a release page, and the media info
 * of a file page. Pure Kotlin, and tolerant on purpose: it looks at the shape of the page
 * (tables, headings, pictures after the word "Screenshots") instead of exact class names.
 */
object ToshoDetailParser {
    private val SCRIPT_STYLE = Regex("""<(script|style|noscript)\b.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9]*)\b([^>]*)>|([^<]+)""", RegexOption.DOT_MATCHES_ALL)
    private val ANCHOR = Regex("""<a\b([^>]*)>(.*?)</a\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG = Regex("""<img\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val HREF = Regex("""\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
    private val IMG_EXT = Regex("""\.(jpe?g|png|webp|gif|avif)(\?|#|$)""", RegexOption.IGNORE_CASE)
    private val NOT_A_SHOT = Regex("""logo|icon|favicon|flag|sprite|avatar|emoji|/static/|spacer|loading""", RegexOption.IGNORE_CASE)
    private val WS = Regex("""\s+""")

    fun decode(s: String): String {
        var t = s
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        t = Regex("""&#(\d+);""").replace(t) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        t = Regex("""&#x([0-9a-fA-F]+);""").replace(t) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value }
        return t
    }

    private fun text(html: String): String =
        decode(WS.replace(html.replace(Regex("""<[^>]*>"""), " "), " ")).trim()

    private fun attr(attrs: String, name: String): String? {
        val m = Regex("""\b""" + name + """\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(attrs) ?: return null
        return decode(m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } })
    }

    fun resolve(base: String, link: String): String? {
        val l = link.trim()
        if (l.isEmpty() || l.startsWith("javascript:") || l.startsWith("data:")) return null
        return try {
            URI(base).resolve(l.replace(" ", "%20")).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun clean(html: String) = COMMENT.replace(SCRIPT_STYLE.replace(html, " "), " ")

    private val VIDEO_SLUG = Regex("""(?i)[-_.](mkv|mp4|m4v|webm|avi|mov|ts|flv)\.\d+(?:[/?#]|$)""")
    private val SIZE = Regex("""(?i)\(?\s*(\d+(?:[.,]\d+)?\s?[KMGT]i?B)\s*\)?""")

    /**
     * The release's own video file pages (not the subtitle / font / audio extractions), in page
     * order, each with its size when the page shows one next to the name.
     */
    fun files(html: String, base: String): List<DetailFile> {
        val body = clean(html)
        val out = LinkedHashMap<String, DetailFile>()
        for (m in ANCHOR.findAll(body)) {
            val href = attr(m.groupValues[1], "href") ?: continue
            if (!href.contains("/file/")) continue
            val url = resolve(base, href) ?: continue
            if (!VIDEO_SLUG.containsMatchIn(url)) continue
            if (out.containsKey(url)) continue
            val label = text(m.groupValues[2])
            val fromUrl = url.substringAfterLast("/file/").substringBeforeLast('.').replace('-', ' ')
            val after = text(body.substring(m.range.last + 1, minOf(body.length, m.range.last + 160)))
            val size = SIZE.find(after.take(40))?.groupValues?.get(1)?.trim().orEmpty()
            out[url] = DetailFile(if (label.length > 3) label else fromUrl, url, size)
        }
        if (out.isEmpty()) {
            // No name ends in a video extension: fall back to the first file page.
            for (m in ANCHOR.findAll(body)) {
                val href = attr(m.groupValues[1], "href") ?: continue
                if (!href.contains("/file/")) continue
                val url = resolve(base, href) ?: continue
                val label = text(m.groupValues[2])
                return listOf(DetailFile(if (label.length > 3) label else "File", url))
            }
        }
        return out.values.toList()
    }

    /** Screenshots of a release page: the pictures that come after the word "Screenshots". */
    fun screenshots(html: String, base: String): List<Shot> {
        val body = clean(html)
        val label = Regex("""(?i)screenshots?""").findAll(body).map { it.range.first }.toList()
        // Try each place the word appears (menus can contain it too); the first with pictures wins.
        for (start in label) {
            val part = body.substring(start, minOf(body.length, start + 60_000))
            val shots = shotsIn(part, base)
            if (shots.isNotEmpty()) return shots
        }
        return shotsIn(body, base, onlyNamedShots = true)
    }

    private fun shotsIn(part: String, base: String, onlyNamedShots: Boolean = false): List<Shot> {
        val out = LinkedHashMap<String, Shot>()
        val used = mutableListOf<IntRange>()
        // Pictures wrapped in a link: the link points at the full-size one.
        for (a in ANCHOR.findAll(part)) {
            val img = IMG.find(a.groupValues[2]) ?: continue
            val src = attr(img.groupValues[1], "src") ?: attr(img.groupValues[1], "data-src") ?: continue
            val thumb = resolve(base, src) ?: continue
            val href = attr(a.groupValues[1], "href")?.let { resolve(base, it) }
            val full = if (href != null && IMG_EXT.containsMatchIn(href)) href else thumb
            used.add(a.range)
            add(out, thumb, full, onlyNamedShots)
        }
        for (img in IMG.findAll(part)) {
            if (used.any { img.range.first in it }) continue
            val src = attr(img.groupValues[1], "src") ?: attr(img.groupValues[1], "data-src") ?: continue
            val url = resolve(base, src) ?: continue
            add(out, url, url, onlyNamedShots)
        }
        return out.values.toList()
    }

    private fun add(out: MutableMap<String, Shot>, thumb: String, full: String, onlyNamed: Boolean) {
        if (!IMG_EXT.containsMatchIn(full) && !IMG_EXT.containsMatchIn(thumb)) return
        if (NOT_A_SHOT.containsMatchIn(full) || NOT_A_SHOT.containsMatchIn(thumb)) return
        if (onlyNamed && !full.contains("screenshot", true) && !thumb.contains("screenshot", true)) return
        if (!out.containsKey(full)) out[full] = Shot(thumb, full)
    }

    private val HEADER = Regex("""(?i)^(general|video|audio|text|image|menu|other)(\s*#\d+)?$""")
    private val ROW = Regex("""^(.{1,70}?)\s+:\s?(.*)$""")

    /**
     * The real media info of a file page: the "Additional Info" block (General, Video, Audio, Text
     * ...), one "Name : value" line per row. Everything else on the page (hashes, links, download
     * boxes) is ignored.
     */
    fun info(html: String): List<InfoSection> {
        var t = clean(html)
        t = Regex("""(?i)<br\s*/?>""").replace(t, "\n")
        t = Regex("""(?i)</(p|div|tr|li|pre|h[1-6]|table|td|th|code)>""").replace(t, "\n")
        t = Regex("""<[^>]*>""").replace(t, "")
        val lines = decode(t).split('\n').map { it.replace('\u00a0', ' ').trim() }

        // Start at the first section title that is followed by a "Name : value" line.
        var start = -1
        for (i in lines.indices) {
            if (!HEADER.matches(lines[i])) continue
            val next = lines.drop(i + 1).firstOrNull { it.isNotEmpty() } ?: continue
            if (ROW.matches(next)) { start = i; break }
        }
        if (start < 0) return emptyList()

        val sections = ArrayList<InfoSection>()
        var title = ""
        var rows = ArrayList<Pair<String, String>>()
        fun flush() {
            if (title.isNotEmpty() && rows.isNotEmpty()) sections.add(InfoSection(title, rows))
            rows = ArrayList()
        }
        var prevBlank = false
        for (i in start until lines.size) {
            val s = lines[i]
            if (s.isEmpty()) { prevBlank = true; continue }
            val header = HEADER.matches(s)
            val row = ROW.matchEntire(s)
            when {
                header -> { flush(); title = s }
                row != null -> rows.add(row.groupValues[1].trim() to row.groupValues[2].trim())
                prevBlank -> break // the block is over
                rows.isNotEmpty() -> {
                    val last = rows.removeAt(rows.size - 1)
                    rows.add(last.first to (last.second + " " + s).trim())
                }
            }
            prevBlank = false
        }
        flush()
        return sections
    }
}

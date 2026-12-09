package com.tosho.gofilebot

import java.net.URI

/** One file of a release: its AnimeTosho file page (where the media info lives). */
data class DetailFile(val name: String, val url: String)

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

    /** The /file/ pages linked from a release page, in page order. */
    fun files(html: String, base: String): List<DetailFile> {
        val out = LinkedHashMap<String, DetailFile>()
        for (m in ANCHOR.findAll(clean(html))) {
            val href = attr(m.groupValues[1], "href") ?: continue
            if (!href.contains("/file/")) continue
            val url = resolve(base, href) ?: continue
            if (out.containsKey(url)) continue
            val label = text(m.groupValues[2])
            val fromUrl = url.substringAfterLast("/file/").substringBeforeLast('.').replace('-', ' ')
            out[url] = DetailFile(if (label.isNotBlank() && label.length > 3) label else fromUrl, url)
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

    /** Media info of a file page: every table row with two or more cells, grouped under its heading. */
    fun info(html: String): List<InfoSection> {
        val body = clean(html)
        val sections = ArrayList<InfoSection>()
        var title = "Info"
        var rows = ArrayList<Pair<String, String>>()
        fun flush() {
            if (rows.isNotEmpty()) sections.add(InfoSection(title, rows))
            rows = ArrayList()
        }

        var inRow = false
        var cell: StringBuilder? = null
        val cells = ArrayList<String>()
        var headCell = false
        var heading: String? = null
        var headingBuf: StringBuilder? = null
        var pre: StringBuilder? = null
        var total = 0

        for (m in TAG.findAll(body)) {
            val tag = m.groupValues[2].lowercase()
            if (tag.isEmpty()) {
                val t = m.groupValues[4]
                cell?.append(t)
                headingBuf?.append(t)
                pre?.append(t)
                continue
            }
            val closing = m.groupValues[1] == "/"
            when (tag) {
                "tr" -> if (!closing) {
                    inRow = true; cells.clear(); headCell = false
                } else if (inRow) {
                    inRow = false
                    val c = cells.map { it }.filter { it.isNotBlank() }
                    if (c.size >= 2) {
                        rows.add(c[0].trimEnd(':').trim() to c.drop(1).joinToString(" "))
                        total++
                    } else if (c.size == 1) {
                        if (headCell || c[0].length <= 40) {
                            flush(); title = c[0].trimEnd(':').trim()
                        } else {
                            rows.add("" to c[0]); total++
                        }
                    }
                }
                "td", "th" -> if (!closing) {
                    cell = StringBuilder()
                    if (tag == "th") headCell = true
                } else {
                    cell?.let { cells.add(decode(WS.replace(it.toString(), " ")).trim()) }
                    cell = null
                }
                "br" -> { cell?.append(" "); pre?.append("\n") }
                "h1", "h2", "h3", "h4", "h5", "h6", "caption", "summary", "legend" ->
                    if (!closing) headingBuf = StringBuilder() else {
                        heading = headingBuf?.let { decode(WS.replace(it.toString(), " ")).trim() }
                        headingBuf = null
                        if (!heading.isNullOrBlank() && !inRow) { flush(); title = heading!! }
                    }
                "pre" -> if (!closing) pre = StringBuilder() else {
                    val block = pre?.toString().orEmpty()
                    pre = null
                    val parsed = block.lines().map { decode(it).trim() }.filter { it.isNotEmpty() }
                    if (parsed.isNotEmpty()) {
                        flush()
                        title = "Details"
                        for (line in parsed) {
                            val i = line.indexOf(':')
                            if (i in 1..40) rows.add(line.substring(0, i).trim() to line.substring(i + 1).trim())
                            else rows.add("" to line)
                        }
                        flush()
                    }
                }
            }
            if (total > 500) break
        }
        flush()
        return sections.filter { it.rows.isNotEmpty() }
    }
}

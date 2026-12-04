package com.freedomfighter.readersbooks.remote

/**
 * The front page of an issue, for the news shown as a newsstand: its cover when it has one, and
 * its longest articles, each with its headline and its first picture. Read on the drive without
 * fetching the issue, as [News] tells an issue from a book: the zip directory says how long each
 * article is, then the few longest are read, and their pictures. Rule for rule the desktop
 * app's epub_front.
 */
object Fronts {
    /** One article of a front page: its headline, its picture as the issue holds it (null: none, or too heavy), and the path of its page in the issue. */
    class Article(val title: String, val picture: ByteArray?, val path: String = "")
    class Front(val cover: ByteArray?, val articles: List<Article>)

    /** How many articles a front page names. */
    const val ARTICLES = 3
    /** A picture heavier than this is left on the drive. */
    private const val PICTURE_LIMIT = 6_000_000L
    /** How many of the longest chapters are read to find [ARTICLES] with a headline. */
    private const val TRIES = 7
    /** A chapter smaller than this (bytes of its page) is not named after a longer one. */
    private const val SHORT = 2000L

    private val ITEM = Regex("<item\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ID = Regex("\\bid=\"([^\"]+)\"")
    private val HREF = Regex("\\bhref=\"([^\"]+)\"")
    private val NAV = Regex("properties=\"[^\"]*\\bnav\\b")
    private val COVER_ITEM = Regex("properties=\"[^\"]*\\bcover-image\\b")
    private val COVER_META = Regex("<meta\\b[^>]*name=\"cover\"[^>]*>", RegexOption.IGNORE_CASE)
    private val CONTENT = Regex("\\bcontent=\"([^\"]+)\"")
    private val ITEMREF = Regex("<itemref\\b[^>]*idref=\"([^\"]+)\"")
    private val H1 = Regex("<h1\\b[^>]*>(.*?)</h1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG = Regex("<img\\b[^>]*\\bsrc=\"([^\"]+)\"|<image\\b[^>]*\\bhref=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("<br\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ANCHOR = Regex("<a\\b[^>]*\\bhref=\"([^\"#]+)", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]*>")
    private val SPACES = Regex("\\s+")
    private val NUMERIC = Regex("&#(x[0-9a-fA-F]+|\\d+);")
    private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif")

    /** A headline as text: its tags off, its entities read, its spaces single. */
    fun plain(html: String): String {
        val t = TAG.replace(BREAK.replace(html, " "), "").replace("&nbsp;", " ")
        val n = NUMERIC.replace(t) { m ->
            val v = m.groupValues[1]
            val code = runCatching { if (v.startsWith("x") || v.startsWith("X")) v.substring(1).toInt(16) else v.toInt() }.getOrNull()
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else " "
        }
        return SPACES.replace(News.unescape(n).replace('\u00a0', ' '), " ").trim()
    }

    private fun decoded(href: String) = runCatching { java.net.URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8") }.getOrDefault(href)

    /** The front page of the issue `read` gives; null when the drive would not say. An issue without a headline has an empty one. */
    suspend fun front(read: News.Reader): Front? {
        val entries = News.directory(read) ?: return null
        val opfName = entries.keys.firstOrNull { it.lowercase().endsWith(".opf") } ?: return null
        val opf = News.member(read, entries, opfName) ?: return null
        val base = if ('/' in opfName) opfName.substringBeforeLast('/') + "/" else ""
        val items = HashMap<String, String>()
        var nav: String? = null
        var cover: String? = null
        for (m in ITEM.findAll(opf)) {
            val tag = m.value
            val href = HREF.find(tag)?.groupValues?.get(1) ?: continue
            val path = News.normalize(base + decoded(href))
            ID.find(tag)?.let { items[it.groupValues[1]] = path }
            if (NAV.containsMatchIn(tag)) nav = path
            if (COVER_ITEM.containsMatchIn(tag)) cover = path
        }
        if (cover == null) cover = COVER_META.find(opf)?.let { CONTENT.find(it.value) }?.let { items[it.groupValues[1]] }
        suspend fun picture(path: String?): ByteArray? {
            if (path == null || path.substringAfterLast('.', "").lowercase() !in PICTURES) return null
            return News.bytes(read, entries, path, PICTURE_LIMIT)
        }
        // the articles are what the contents page names (a title page, a printed contents have a heading too)
        val listed = nav?.let { n ->
            val dir = if ('/' in n) n.substringBeforeLast('/') + "/" else ""
            News.member(read, entries, n)?.let { text -> ANCHOR.findAll(text).map { News.normalize(dir + decoded(it.groupValues[1])) }.toSet() }
        } ?: emptySet()
        val spine = ITEMREF.findAll(opf).mapNotNull { items[it.groupValues[1]] }.distinct().filter { it != nav && it in entries }.toList()
        val chapters = (spine.filter { it in listed }.ifEmpty { spine }).sortedByDescending { entries.getValue(it).size }
        val articles = ArrayList<Article>()
        var lead = 0L
        for (path in chapters.take(TRIES)) {
            if (articles.size >= ARTICLES) break
            // beside a real article, a few lines are no headline of the issue (a printed contents, a notice)
            if (lead >= SHORT && entries.getValue(path).size < SHORT) break
            val text = News.member(read, entries, path) ?: continue
            val title = H1.find(text)?.let { plain(it.groupValues[1]) }?.takeIf { it.isNotEmpty() } ?: continue
            val src = IMG.find(text)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            val dir = if ('/' in path) path.substringBeforeLast('/') + "/" else ""
            if (articles.isEmpty()) lead = entries.getValue(path).size
            articles += Article(title, src?.takeIf { !it.startsWith("data:") && "://" !in it }?.let { picture(News.normalize(dir + decoded(it))) }, path)
        }
        return Front(picture(cover), articles)
    }
}

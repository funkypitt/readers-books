package com.freedomfighter.readersbooks

import com.freedomfighter.readersbooks.remote.Fronts
import com.freedomfighter.readersbooks.remote.News
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The front page of an issue, read by ranges as the drive hands them: its longest articles, their headlines, their pictures. */
class FrontsTest {
    private fun epub(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((name, data) in files) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun reader(bytes: ByteArray) = News.Reader { start, length ->
        val from = (start ?: maxOf(0L, bytes.size.toLong() - length)).toInt()
        bytes.copyOfRange(from, minOf(bytes.size, from + length)) to bytes.size.toLong()
    }

    private fun opf(n: Int, extra: String = "", meta: String = "") = "<package><metadata>$meta</metadata><manifest>" +
        "<item id=\"nav\" href=\"toc.xhtml\" properties=\"nav\" media-type=\"application/xhtml+xml\"/>" + extra +
        (0 until n).joinToString("") { "<item id=\"c$it\" href=\"c$it.xhtml\" media-type=\"application/xhtml+xml\"/>" } +
        "</manifest><spine><itemref idref=\"nav\"/>" + (0 until n).joinToString("") { "<itemref idref=\"c$it\"/>" } + "</spine></package>"

    private fun article(title: String, words: Int, img: String? = null) =
        ("<html><body><p class=\"category\">Monde</p><h1>$title</h1>" + (img?.let { "<img src='$it' alt=''/>" } ?: "") + "<p>" + "mot ".repeat(words) + "</p></body></html>").toByteArray()

    @Test fun theLongestArticlesComeFirstWithTheirPictures() = runBlocking {
        val a = byteArrayOf(1, 2, 3); val b = byteArrayOf(4, 5)
        val bytes = epub(mapOf(
            "OEBPS/content.opf" to opf(5).toByteArray(),
            // the contents page is the longest file of all, and no article
            "OEBPS/toc.xhtml" to ("<nav><h1>Sommaire</h1>" + "<li>x</li>".repeat(3000) + "</nav>").toByteArray(),
            "OEBPS/c0.xhtml" to article("Court", 10),
            "OEBPS/c1.xhtml" to article("Le plus long &amp; l&#8217;<em>autre</em>&nbsp;?", 900, "img/a%20b.jpg"),
            "OEBPS/c2.xhtml" to article("Moyen", 600),
            "OEBPS/c3.xhtml" to article("Long", 750, "../OEBPS/b.png"),
            "OEBPS/c4.xhtml" to ("<html><body><p>" + "sans titre ".repeat(2000) + "</p></body></html>").toByteArray(),
            "OEBPS/img/a b.jpg" to a, "OEBPS/b.png" to b))
        val front = Fronts.front(reader(bytes))!!
        assertEquals(listOf("Le plus long & l’autre ?", "Long", "Moyen"), front.articles.map { it.title })
        assertArrayEquals(a, front.articles[0].picture)
        assertArrayEquals(b, front.articles[1].picture)
        assertNull(front.articles[2].picture)
        assertNull(front.cover)
    }

    /** A headline of the newsstand leads to its article in the book as the reader holds it: by its page, else by its words. */
    @Test fun aHeadlineFindsItsArticleInTheBook() = runBlocking {
        val bytes = epub(mapOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>".toByteArray(),
            "OEBPS/content.opf" to opf(4).toByteArray(),
            "OEBPS/toc.xhtml" to ("<nav><ol>" + listOf("Court", "Le plus  long", "Moyen", "Long").mapIndexed { i, t ->
                "<li><a href=\"c$i.xhtml\"><span class=\"toc-cat\">Monde</span> <span class=\"toc-title\">$t</span></a></li>" }.joinToString("") + "</ol></nav>").toByteArray(),
            "OEBPS/c0.xhtml" to article("Court", 10),
            // longer than a chapter of the reader: cut in parts, the articles after it move down
            "OEBPS/c1.xhtml" to article("Le plus  long", 9000),
            "OEBPS/c2.xhtml" to article("Moyen", 600),
            "OEBPS/c3.xhtml" to article("Long", 750)))
        val file = java.io.File.createTempFile("issue", ".epub").apply { writeBytes(bytes); deleteOnExit() }
        val book = com.freedomfighter.readersbooks.books.BookParser.parse(file, com.freedomfighter.readersbooks.books.BookFormat.EPUB, "x")
        val front = Fronts.front(reader(bytes))!!
        assertEquals(listOf("Le plus long", "Long", "Moyen"), front.articles.map { it.title })
        assertEquals(listOf("OEBPS/c1.xhtml", "OEBPS/c3.xhtml", "OEBPS/c2.xhtml"), front.articles.map { it.path })
        for (a in front.articles) {
            val byPage = book.chapterOf(a.path, "")!!
            assertEquals(a.title, book.chapters[byPage].title.split(Regex("\\s+")).joinToString(" "))
            assertEquals(byPage, book.chapterOf(null, a.title))
            assertEquals(byPage, book.magazine!!.articles.first { it.chapter == byPage }.chapter)
        }
        assertEquals(true, book.chapterOf("OEBPS/c3.xhtml", "")!! > 3)
        assertNull(book.chapterOf("OEBPS/nowhere.xhtml", "Rien de tel"))
        assertNull(book.chapterOf(null, ""))
    }

    @Test fun onlyWhatTheContentsNameIsAnArticle() = runBlocking {
        val bytes = epub(mapOf(
            "OEBPS/content.opf" to opf(3).toByteArray(),
            "OEBPS/toc.xhtml" to "<nav><ol><li><a href=\"c1.xhtml\">Un</a></li><li><a href=\"c2.xhtml#top\">Deux</a></li></ol></nav>".toByteArray(),
            "OEBPS/c0.xhtml" to article("LE JOURNAL", 5000), "OEBPS/c1.xhtml" to article("Un", 600), "OEBPS/c2.xhtml" to article("Deux", 700)))
        assertEquals(listOf("Deux", "Un"), Fronts.front(reader(bytes))!!.articles.map { it.title })
    }

    @Test fun aFewLinesAreNoHeadlineBesideAnArticle() = runBlocking {
        val files = mapOf("c.opf" to opf(2).toByteArray(), "toc.xhtml" to "<nav><a href=\"c0.xhtml\">a</a><a href=\"c1.xhtml\">b</a></nav>".toByteArray(), "c1.xhtml" to article("Sommaire", 20))
        assertEquals(listOf("Un article"), Fronts.front(reader(epub(files + ("c0.xhtml" to article("Un article", 900)))))!!.articles.map { it.title })
        // alone, short pieces are the issue
        assertEquals(listOf("Sommaire", "Bref"), Fronts.front(reader(epub(files + ("c0.xhtml" to article("Bref", 10)))))!!.articles.map { it.title })
    }

    @Test fun theCoverIsFoundEitherWay() = runBlocking {
        val c = byteArrayOf(9, 9)
        val files = mapOf("c0.xhtml" to article("Un", 10), "toc.xhtml" to "<nav/>".toByteArray(), "cover.jpg" to c)
        val three = Fronts.front(reader(epub(files + ("c.opf" to opf(1, "<item id=\"cv\" href=\"cover.jpg\" properties=\"cover-image\" media-type=\"image/jpeg\"/>").toByteArray()))))!!
        assertArrayEquals(c, three.cover)
        val two = Fronts.front(reader(epub(files + ("c.opf" to opf(1, "<item id=\"cv\" href=\"cover.jpg\" media-type=\"image/jpeg\"/>", "<meta name=\"cover\" content=\"cv\"/>").toByteArray()))))!!
        assertArrayEquals(c, two.cover)
    }

    @Test fun whatIsNoEpubHasNoFront() = runBlocking { assertNull(Fronts.front(reader("not a zip at all".toByteArray()))) }

    /** Real issues, when FRONTS names some (files separated by ':'): what their front pages say, to read. */
    @Test fun realIssues() = runBlocking {
        for (path in (System.getenv("FRONTS") ?: return@runBlocking).split(':')) {
            val front = Fronts.front(reader(java.io.File(path).readBytes()))!!
            println(path.substringAfterLast('/') + " cover=" + front.cover?.size + " " + front.articles.map { it.title + " [" + it.picture?.size + "]" })
            assert(front.articles.isNotEmpty())
        }
    }
}

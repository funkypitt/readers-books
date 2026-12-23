package com.freedomfighter.readersbooks

import com.freedomfighter.readersbooks.books.Block
import com.freedomfighter.readersbooks.books.HtmlText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The links of a page are kept beside its text, which stays what it is without them. */
class LinksTest {
    private val page = """<html><body><h1 id="top">Contents</h1>
        <p>See <a href="ch2.xhtml#s3">the  third
        section</a> and <a href="https://example.org/a?b=1&amp;c=2">the <i>site</i></a>, or <a href="ftp://x/y">this</a>.</p>
        <p><a id="here"></a>Second paragraph, <a name="old">named</a>.</p><p id="last">Third.</p></body></html>"""

    @Test
    fun linksAndNames() {
        val marks = HtmlText.Marks { href -> if (href.startsWith("ftp:")) null else href }
        val paras = HtmlText.toBlocks(page, marks = marks) { null }.filterIsInstance<Block.Text>().flatMap { it.paragraphs }
        val plain = HtmlText.toBlocks(page) { null }.filterIsInstance<Block.Text>().flatMap { it.paragraphs }
        assertEquals(plain.map { it.text }, paras.map { it.text })
        assertNull(plain[1].links)
        val p = paras[1]
        assertEquals(listOf("the third section" to "ch2.xhtml#s3", "the site" to "https://example.org/a?b=1&c=2"),
            p.links!!.map { p.text.substring(it.start, it.end).replace('\n', ' ') to it.target })
        assertEquals("Contents", marks.named["top"]!!.text)
        assertEquals(paras[2], marks.named["here"])
        assertEquals(paras[2], marks.named["old"])
        assertEquals("Third.", marks.named["last"]!!.text)
        // a part of the paragraph keeps the part of its links
        val cut = p.slice(8, 20)
        assertEquals(listOf("third sectio"), cut.links!!.map { cut.text.substring(it.start, it.end).replace('\n', ' ') })
    }
}

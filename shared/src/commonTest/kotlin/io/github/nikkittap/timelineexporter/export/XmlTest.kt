package io.github.nikkittap.timelineexporter.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class XmlTest {
    // By code point, so no editor or tool turns them into the characters.
    private val backspace = Char(0x08)
    private val nul = Char(0x00)
    private val formFeed = Char(0x0C)
    private val nonCharacter = Char(0xFFFF)
    private val high = Char(0xD83C)
    private val low = Char(0xDFD6)

    @Test
    fun plainTextIsReturnedAsItIs() {
        val s = "Café du Monde, Paris\tline\nnext\r"
        assertSame(s, escapeXml(s))
    }

    @Test
    fun theFiveSpecialCharactersAreEscaped() {
        assertEquals("a &amp; b &lt;c&gt; &quot;d&quot; &apos;e&apos;", escapeXml("a & b <c> \"d\" 'e'"))
    }

    @Test
    fun charactersXmlCannotHoldAreDropped() {
        // A pasted label with a backspace, a NUL, a form feed and U+FFFF.
        val pasted = "Ho${backspace}me$nul &$formFeed work$nonCharacter"
        assertEquals("Home &amp; work", escapeXml(pasted))
    }

    @Test
    fun surrogatePairsStayAndLoneHalvesGo() {
        val beach = "$high$low"
        assertEquals("Beach $beach &amp; sea", escapeXml("Beach $beach & sea"))
        assertEquals(beach, escapeXml(beach))
        assertEquals("ab", escapeXml("a${high}b"))
        assertEquals("ab", escapeXml("a${low}b"))
        assertEquals("ab", escapeXml("a$low${high}b"))
    }
}

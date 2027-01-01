package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlyphNameUnicodeTest {

    @Test
    fun mapsSpace() {
        assertEquals(" ", GlyphNameUnicode.map("g3"))
    }

    @Test
    fun mapsUppercaseRange() {
        assertEquals("A", GlyphNameUnicode.map("g4"))
        assertEquals("O", GlyphNameUnicode.map("g18"))
        assertEquals("Z", GlyphNameUnicode.map("g29"))
    }

    @Test
    fun mapsLowercaseRange() {
        assertEquals("a", GlyphNameUnicode.map("g131"))
        assertEquals("e", GlyphNameUnicode.map("g135"))
        assertEquals("v", GlyphNameUnicode.map("g152"))
        assertEquals("z", GlyphNameUnicode.map("g156"))
    }

    @Test
    fun mapsDigitRange() {
        assertEquals("0", GlyphNameUnicode.map("g882"))
        assertEquals("9", GlyphNameUnicode.map("g891"))
    }

    @Test
    fun mapsPunctuationAndSymbols() {
        assertEquals("-", GlyphNameUnicode.map("g486"))
        assertEquals("_", GlyphNameUnicode.map("g820"))
        assertEquals("=", GlyphNameUnicode.map("g945"))
        assertEquals("+", GlyphNameUnicode.map("g938"))
        assertEquals("\u2019", GlyphNameUnicode.map("g495"))
        assertEquals("\u2013", GlyphNameUnicode.map("g514"))
        assertEquals(";", GlyphNameUnicode.map("g482"))
        assertEquals("?", GlyphNameUnicode.map("g491"))
        assertEquals("&", GlyphNameUnicode.map("g428"))
        assertEquals(",", GlyphNameUnicode.map("g481"))
        assertEquals(":", GlyphNameUnicode.map("g483"))
        assertEquals(".", GlyphNameUnicode.map("g484"))
        assertEquals("\u201C", GlyphNameUnicode.map("g498"))
        assertEquals("\u201D", GlyphNameUnicode.map("g499"))
        assertEquals("/", GlyphNameUnicode.map("g512"))
        assertEquals("(", GlyphNameUnicode.map("g523"))
        assertEquals(")", GlyphNameUnicode.map("g524"))
        assertEquals("'", GlyphNameUnicode.map("g821"))
    }

    @Test
    fun unknownGlyphReturnsNull() {
        assertNull(GlyphNameUnicode.map("g999"))
    }

    @Test
    fun nonNumericGlyphNamesReturnNull() {
        assertNull(GlyphNameUnicode.map("space"))
        assertNull(GlyphNameUnicode.map(null))
        assertNull(GlyphNameUnicode.map("g"))
    }
}

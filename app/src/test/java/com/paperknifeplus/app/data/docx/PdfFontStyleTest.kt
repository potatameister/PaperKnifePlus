package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFontStyleTest {

    @Test
    fun mapsNimbusRomanRegular() {
        val name = "NimbusRomNo9L-Regu"
        assertEquals("Times New Roman", PdfFontStyle.mapFamily(name))
        assertFalse(PdfFontStyle.isBold(name))
        assertFalse(PdfFontStyle.isItalic(name))
    }

    @Test
    fun detectsNimbusRomanMediumAsBold() {
        val name = "NimbusRomNo9L-Medi"
        assertEquals("Times New Roman", PdfFontStyle.mapFamily(name))
        assertTrue(PdfFontStyle.isBold(name))
        assertFalse(PdfFontStyle.isItalic(name))
    }

    @Test
    fun detectsNimbusRomanItalic() {
        val name = "NimbusRomNo9L-ReguItal"
        assertEquals("Times New Roman", PdfFontStyle.mapFamily(name))
        assertFalse(PdfFontStyle.isBold(name))
        assertTrue(PdfFontStyle.isItalic(name))
    }

    @Test
    fun mapsTypewriterFontToCourierNew() {
        val name = "CMTT9"
        assertEquals("Courier New", PdfFontStyle.mapFamily(name))
        assertFalse(PdfFontStyle.isBold(name))
        assertFalse(PdfFontStyle.isItalic(name))
    }

    @Test
    fun stripsSubsetPrefixBeforeNormalizing() {
        assertEquals("nimbusromno9l-medi", PdfFontStyle.normalizeName("ABCDEF+NimbusRomNo9L-Medi"))
        assertEquals("arial-boldmt", PdfFontStyle.normalizeName("XYZABC+Arial-BoldMT"))

        val subsetArialBold = "ABCDEF+Arial-BoldMT"
        assertEquals("Arial", PdfFontStyle.mapFamily(subsetArialBold))
        assertTrue(PdfFontStyle.isBold(subsetArialBold))
        assertFalse(PdfFontStyle.isItalic(subsetArialBold))

        val subsetMono = "QWERTY+CMTT9"
        assertEquals("Courier New", PdfFontStyle.mapFamily(subsetMono))
    }

    @Test
    fun mapsArialBoldMtToArialBold() {
        val name = "Arial-BoldMT"
        assertEquals("Arial", PdfFontStyle.mapFamily(name))
        assertTrue(PdfFontStyle.isBold(name))
        assertFalse(PdfFontStyle.isItalic(name))
    }

    @Test
    fun weightForcesBoldForUnknownFontName() {
        assertTrue(PdfFontStyle.isBold("UnknownCustomFont", weight = 700f))
        assertFalse(PdfFontStyle.isBold("UnknownCustomFont", weight = 400f))
        assertFalse(PdfFontStyle.isBold("UnknownCustomFont"))
    }

    @Test
    fun unknownSubsetFontDefaultsToTimesNewRoman() {
        assertEquals("Times New Roman", PdfFontStyle.mapFamily("ABCDEF+Foo"))
        assertFalse(PdfFontStyle.isBold("ABCDEF+Foo"))
        assertFalse(PdfFontStyle.isItalic("ABCDEF+Foo"))
    }

    @Test
    fun regularFontNamesAreNotBoldOrItalic() {
        for (name in listOf("NimbusRomNo9L-Regu", "Times-Roman", "Helvetica-Regular")) {
            assertFalse("$name should not be bold", PdfFontStyle.isBold(name))
            assertFalse("$name should not be italic", PdfFontStyle.isItalic(name))
        }
    }

    @Test
    fun italicAngleMarksFontItalic() {
        assertTrue(PdfFontStyle.isItalic("UnknownCustomFont", italicAngle = -12f))
        assertFalse(PdfFontStyle.isItalic("UnknownCustomFont", italicAngle = 0f))
    }

    @Test
    fun mapsSansAndMonoFamilies() {
        assertEquals("Arial", PdfFontStyle.mapFamily("Helvetica"))
        assertEquals("Arial", PdfFontStyle.mapFamily("Roboto-Regular"))
        assertEquals("Courier New", PdfFontStyle.mapFamily("CourierNewPSMT"))
        assertEquals("Times New Roman", PdfFontStyle.mapFamily(null))
    }
}

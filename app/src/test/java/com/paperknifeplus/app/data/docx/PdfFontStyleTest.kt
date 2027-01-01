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
    fun characterSpacingTwipsCalibratesSerifOnly() {
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 9f))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 18f))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Arial"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Arial", 18f))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Courier New"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips(null))
    }

    @Test
    fun characterSpacingTwipsUsesSourceFontNameCalibration() {
        assertEquals(2, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Cambria"))
        assertEquals(2, PdfFontStyle.characterSpacingTwips("Times New Roman", 8.2f, "ABCDEF+Cambria"))
        assertEquals(2, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Cambria-Bold"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Cambria-Italic"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 8.2f, "Cambria-BoldItalic"))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 14f, "Cambria"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 12f, "Times-Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 8.2f, "Times-Bold"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Times-Italic"))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 18f, "Times-Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "TimesNewRomanPSMT"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 12f, "TimesNewRomanPSMT"))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 18f, "TimesNewRomanPSMT"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 9f, "NimbusRomNo9L-Regu"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 12f, "NimbusRomNo9L-Regu"))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 18f, "NimbusRomNo9L-Regu"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Arial", 11f, "Cambria"))
    }

    @Test
    fun characterSpacingTwipsNormalizesSpacedAndHyphenatedSourceNames() {
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Times New Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 12f, "Times New Roman"))
        assertEquals(-2, PdfFontStyle.characterSpacingTwips("Times New Roman", 18f, "Times New Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "TimesNewRomanPSMT"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Times New Roman Bold"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Times-New-Roman"))
        assertEquals(0, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Times-Roman"))
        assertEquals(2, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "EMMOLK+Cambria"))
        assertEquals(2, PdfFontStyle.characterSpacingTwips("Times New Roman", 11f, "Cambria Math"))
    }

    @Test
    fun monospaceCharacterSpacingCalibratesMeasuredAdvance() {
        assertEquals(-14, PdfFontStyle.monospaceCharacterSpacingTwips(4.707f, 9f))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(5.4f, 9f))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(Float.NaN, 9f))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(4.7f, Float.POSITIVE_INFINITY))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(0f, 9f))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(4.7f, 0f))
        assertEquals(0, PdfFontStyle.monospaceCharacterSpacingTwips(-4.7f, 9f))
        assertEquals(100, PdfFontStyle.monospaceCharacterSpacingTwips(100f, 9f))
        assertEquals(-200, PdfFontStyle.monospaceCharacterSpacingTwips(0.01f, 20f))
    }

    @Test
    fun mapsSansAndMonoFamilies() {
        assertEquals("Arial", PdfFontStyle.mapFamily("Helvetica"))
        assertEquals("Arial", PdfFontStyle.mapFamily("Roboto-Regular"))
        assertEquals("Courier New", PdfFontStyle.mapFamily("CourierNewPSMT"))
        assertEquals("Times New Roman", PdfFontStyle.mapFamily(null))
    }

    @Test
    fun effectiveFontSizeUsesRenderedScaleInsteadOfSquaringTf() {
        // PDFBox TextPosition: xScale/yScale already include Tf (not multipliers).
        // Tracemonkey body Tf 8.9664 rendered at ~8.9664pt, not 8.9664 * 8.9664 = 80.4pt.
        assertEquals(
            8.9664f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 8.9664f,
                fontSizeInPt = 8f,
                xScale = 8.9664f,
                yScale = 8.9664f
            ),
            0.0001f
        )
        assertEquals(
            17.93f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 17.93f,
                fontSizeInPt = 17f,
                xScale = 17.93f,
                yScale = 17.93f
            ),
            0.0001f
        )
    }

    @Test
    fun effectiveFontSizeHandlesTemplateScaleAndRotation() {
        // Tf=1 with Tm/CTM scaling making rendered vertical size 12pt.
        assertEquals(
            12f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 1f,
                fontSizeInPt = 0f,
                xScale = 0f,
                yScale = 12f
            ),
            0.0001f
        )
        // Fall back to xScale when yScale is unavailable (xScale already includes rotation).
        assertEquals(
            12f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 1f,
                fontSizeInPt = 0f,
                xScale = 12f,
                yScale = 0f
            ),
            0.0001f
        )
        // Rotated text: getScalingFactorX/Y recover the magnitude (12pt stays 12pt).
        assertEquals(
            12f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 12f,
                fontSizeInPt = 12f,
                xScale = 12f,
                yScale = 12f
            ),
            0.0001f
        )
        // 180-degree exact rotation can surface negative matrix scale entries.
        assertEquals(
            12f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 12f,
                fontSizeInPt = -12f,
                xScale = -12f,
                yScale = -12f
            ),
            0.0001f
        )
    }

    @Test
    fun effectiveFontSizePrefersVerticalOverHorizontalScaling() {
        // Tz 50%: xScale = 5, yScale = 10; w:sz should be 10, not 5.
        assertEquals(
            10f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 10f,
                fontSizeInPt = 10f,
                xScale = 5f,
                yScale = 10f
            ),
            0.0001f
        )
    }

    @Test
    fun effectiveFontSizeFallsBackToTruncatedAndRawTf() {
        assertEquals(
            10f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 10.9f,
                fontSizeInPt = 10f,
                xScale = 0f,
                yScale = 0f
            ),
            0.0001f
        )
        assertEquals(
            10.9f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 10.9f,
                fontSizeInPt = 0f,
                xScale = 0f,
                yScale = 0f
            ),
            0.0001f
        )
    }

    @Test
    fun effectiveFontSizeRejectsNonFiniteValues() {
        assertEquals(
            0f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = Float.NaN,
                fontSizeInPt = Float.POSITIVE_INFINITY,
                xScale = Float.NaN,
                yScale = Float.NEGATIVE_INFINITY
            ),
            0.0001f
        )
        assertEquals(
            0f,
            PdfFontStyle.effectiveFontSizePt(
                fontSize = 0f,
                fontSizeInPt = 0f,
                xScale = 0f,
                yScale = 0f
            ),
            0.0001f
        )
    }

    @Test
    fun halfPointRoundingRaisesSizesJustBelowHalfPoint() {
        assertEquals(8.5f, PdfFontStyle.roundHalfPointSize(8.233f), 0.0001f)
        assertEquals(8.5f, PdfFontStyle.roundHalfPointSize(8.2f), 0.0001f)
        assertEquals(8f, PdfFontStyle.roundHalfPointSize(8.19f), 0.0001f)
        assertEquals(11.5f, PdfFontStyle.roundHalfPointSize(11.668f), 0.0001f)
        assertEquals(9f, PdfFontStyle.roundHalfPointSize(8.9664f), 0.0001f)
        assertEquals(9f, PdfFontStyle.roundHalfPointSize(9f), 0.0001f)
        assertEquals(0f, PdfFontStyle.roundHalfPointSize(Float.NaN), 0.0001f)
    }
}

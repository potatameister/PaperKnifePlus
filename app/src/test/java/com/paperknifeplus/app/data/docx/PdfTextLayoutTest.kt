package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PdfTextLayoutTest {

    private val pageWidth = 612f
    private val pageHeight = 792f

    private fun line(
        text: String,
        left: Float,
        right: Float,
        baseline: Float,
        fontSize: Float = 11f,
        bold: Boolean = false,
        italic: Boolean = false,
        fontFamily: String? = "Calibri"
    ): PdfTextLine {
        val run = DocxRun(
            text = text,
            bold = bold,
            italic = italic,
            sizePt = fontSize,
            fontFamily = fontFamily
        )
        return PdfTextLine(
            runs = listOf(run),
            leftPt = left,
            rightPt = right,
            baselineY = baseline,
            topY = baseline - fontSize,
            bottomY = baseline,
            fontSizePt = fontSize,
            text = text
        )
    }

    private fun paragraphText(paragraph: DocxParagraph): String {
        return paragraph.runs.joinToString("") { it.text }
    }

    @Test
    fun wrappedLeftLinesJoinIntoOneParagraph() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Hello world this is", 72f, 538f, 100f),
                line("a wrapped line", 72f, 250f, 114f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals("Hello world this is a wrapped line", paragraphText(paragraph))
        assertEquals(0, paragraph.spaceBeforeTwips)
        assertEquals(0, paragraph.spaceAfterTwips)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
        assertTrue(paragraph.runs.all { it.sizePt == 11f && it.fontFamily == "Calibri" })
    }

    @Test
    fun centeredSingleLineTitleIsCentered() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("My Title", 250f, 362f, 100f, fontSize = 18f)),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.CENTER, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
    }

    @Test
    fun rightAlignedSingleLinePageNumberIsRight() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("Page 1", 480f, 540f, 100f)),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.RIGHT, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
    }

    @Test
    fun fullWidthWrappedLinesAreJustified() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Full width line one", 72f, 540f, 200f),
                line("Full width line two", 72f, 540f, 212f),
                line("short last line", 72f, 300f, 224f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.JUSTIFY, paragraph.alignment)
        assertEquals(
            "Full width line one Full width line two short last line",
            paragraphText(paragraph)
        )
    }

    @Test
    fun firstLineIndentIsDetected() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Indented opening line with enough words to span the column", 100f, 540f, 100f),
                line("continuation line", 72f, 400f, 112f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertTrue(abs(paragraph.firstLineIndentTwips - 560) <= 20)
    }

    @Test
    fun bulletStartsNewParagraphWithHangingIndent() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Intro text under a heading", 72f, 540f, 100f),
                line("\u2022 First item", 72f, 150f, 112f),
                line("continuation of first item text", 92f, 360f, 124f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        val intro = paragraphs[0]
        assertEquals("Intro text under a heading", paragraphText(intro))
        assertEquals(DocxAlignment.LEFT, intro.alignment)

        val bullet = paragraphs[1]
        assertNotNull(bullet.runs.firstOrNull())
        assertTrue(paragraphText(bullet).startsWith("\u2022"))
        assertEquals(
            "\u2022 First item continuation of first item text",
            paragraphText(bullet)
        )
        assertTrue(bullet.indentLeftTwips > 0)
        assertTrue(bullet.firstLineIndentTwips < 0)
        assertTrue(abs(bullet.firstLineIndentTwips) <= bullet.indentLeftTwips)
    }

    @Test
    fun largeVerticalGapSplitsParagraphsAndAddsSpaceAfter() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Paragraph one", 72f, 540f, 100f),
                line("Paragraph two", 72f, 540f, 160f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        assertEquals("Paragraph one", paragraphText(paragraphs[0]))
        assertEquals("Paragraph two", paragraphText(paragraphs[1]))
        assertTrue(paragraphs[0].spaceAfterTwips > 0)
        assertEquals(0, paragraphs[0].spaceBeforeTwips)
        assertEquals(0, paragraphs[1].spaceBeforeTwips)
    }

    @Test
    fun justifiedFirstLineIndentNotRightAligned() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("First line starts indented", 84f, 540f, 100f, fontSize = 9f),
                line("second continuation line", 72f, 540f, 110f, fontSize = 9f),
                line("last short line", 72f, 300f, 120f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.JUSTIFY, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(240, paragraph.firstLineIndentTwips)
        assertEquals(200, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)
    }

    @Test
    fun bulletParagraphWithHangingIndentStaysLeft() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("\u2022 item text", 60f, 540f, 100f, fontSize = 9f),
                line("continuation", 72f, 540f, 110f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals(240, paragraph.indentLeftTwips)
        assertEquals(-240, paragraph.firstLineIndentTwips)
    }

    @Test
    fun lineSpacingFromBaselines() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Full width line one", 72f, 540f, 100f, fontSize = 9f),
                line("Full width line two", 72f, 540f, 111f, fontSize = 9f),
                line("short last line", 72f, 300f, 122f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(220, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)
    }

    @Test
    fun monospaceLinesJoinWithLineBreaks() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("int x = 0;", 50f, 160f, 100f, fontSize = 9f, fontFamily = "Courier New"),
                line("return x;", 50f, 120f, 110f, fontSize = 9f, fontFamily = "Courier New")
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals("int x = 0;\nreturn x;", paragraphText(paragraph))
        assertEquals(200, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)
        assertTrue(paragraph.runs.all { it.fontFamily == "Courier New" })
    }

    @Test
    fun monospaceBlockIndentNotDoubleCounted() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("if (x) {", 50f, 93.2f, 100f, fontSize = 9f, fontFamily = "Courier New"),
                line("return x;", 71.6f, 120.2f, 110f, fontSize = 9f, fontFamily = "Courier New")
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
        val text = paragraphText(paragraph)
        assertTrue("mono lines should be newline separated", text.contains("\n"))
        val secondLine = text.substringAfter("\n")
        assertTrue(
            "second line should keep leading indentation spaces",
            secondLine.length - secondLine.trimStart().length >= 2
        )
        assertTrue(
            "second line content missing",
            secondLine.trimStart().startsWith("return x;")
        )
    }

    @Test
    fun monospaceSingleLineNeverRightAligned() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("code();", 400f, 540f, 100f, fontSize = 9f, fontFamily = "Courier New")),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        assertEquals(DocxAlignment.LEFT, paragraphs[0].alignment)
    }

    @Test
    fun rightAlignedTwoLines() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Right aligned one", 400f, 540f, 100f, fontSize = 9f),
                line("Right aligned two", 420f, 540f, 110f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.RIGHT, paragraph.alignment)
        assertEquals("Right aligned one Right aligned two", paragraphText(paragraph))
    }
}

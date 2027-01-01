package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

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
        fontFamily: String? = "Calibri",
        charSpacingTwips: Int = 0
    ): PdfTextLine {
        val run = DocxRun(
            text = text,
            bold = bold,
            italic = italic,
            sizePt = fontSize,
            fontFamily = fontFamily,
            charSpacingTwips = charSpacingTwips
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
    fun centeredFontSizeTransitionDoesNotInflateSpaceAfter() {
        val titleBaseline = 100f
        val titlePitch = 20.2f
        val authorsBaseline = titleBaseline + titlePitch + 35.87f
        val authorPitch = 13.08f
        val affiliationBaseline = authorsBaseline + authorPitch + 12.75f
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Trace-based Just-in-Time Type Specialization for Dynamic",
                    81.07f,
                    529.36f,
                    titleBaseline,
                    fontSize = 16f
                ),
                line(
                    "Languages",
                    264.05f,
                    345.91f,
                    titleBaseline + titlePitch,
                    fontSize = 16f
                ),
                line(
                    "Andreas Gal, Brendan Eich",
                    180f,
                    432f,
                    authorsBaseline,
                    fontSize = 9f
                ),
                line(
                    "Mike Shaver, David Anderson",
                    190f,
                    422f,
                    authorsBaseline + authorPitch,
                    fontSize = 9f
                ),
                line(
                    "Mozilla Corporation",
                    266.27f,
                    342.82f,
                    affiliationBaseline,
                    fontSize = 7f
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            558f
        )

        assertEquals(3, paragraphs.size)
        assertEquals(DocxAlignment.CENTER, paragraphs[0].alignment)
        assertEquals(404, paragraphs[0].lineSpacingTwips)
        assertEquals(262, paragraphs[1].lineSpacingTwips)
        assertEquals(161, paragraphs[2].lineSpacingTwips)
        assertTrue(
            "title spaceAfter should be base gap only: ${paragraphs[0].spaceAfterTwips}",
            abs(paragraphs[0].spaceAfterTwips - 458) <= 15
        )
        assertTrue(
            "authors spaceAfter should be base gap only: ${paragraphs[1].spaceAfterTwips}",
            abs(paragraphs[1].spaceAfterTwips - 102) <= 15
        )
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
    fun singleLineCenteredCaptionNearRightEdgeIsCenterNotRight() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("Figure 13. Centered caption text", 161f, 446f, 100f)),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.CENTER, paragraph.alignment)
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
                line("\u2022 First item", 72f, 520f, 112f),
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
            "\u2022  First item continuation of first item text",
            paragraphText(bullet)
        )
        assertTrue(bullet.indentLeftTwips > 0)
        assertTrue(bullet.firstLineIndentTwips < 0)
        assertTrue(abs(bullet.firstLineIndentTwips) <= bullet.indentLeftTwips)
    }

    @Test
    fun shortBulletLineSplitsFromFollowingIndentedParagraph() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("\u2022 The loop body is short.", 54f, 152f, 100f, fontSize = 9f),
                line(
                    "In this case, the VM will repeatedly pass the loop",
                    63f,
                    293f,
                    110f,
                    fontSize = 9f
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            293f
        )

        assertEquals(2, paragraphs.size)
        assertTrue(
            "first paragraph should be the short bullet",
            paragraphText(paragraphs[0]).startsWith("\u2022  The loop body is short.")
        )
        assertTrue(
            "second paragraph should be the following indented text",
            paragraphText(paragraphs[1]).contains("In this case")
        )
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
    fun largeVerticalGapCapsSpaceAfterAt600Points() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Paragraph one", 72f, 540f, 100f),
                line("Paragraph two", 72f, 540f, 900f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        assertEquals(12000, paragraphs[0].spaceAfterTwips)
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
        assertEquals(
            "First line starts indented second continuation line last short line",
            paragraphText(paragraph)
        )
        assertEquals(207, paragraph.lineSpacingTwips)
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
        // 11pt source pitch = 220 twips.
        assertEquals(220, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)
    }

    @Test
    fun reflowedProsePitchHonorsGdClampFloor() {
        // Two-column source pitch 9.9626pt * 20 = 199 twips, below the
        // 1.15x font pitch (207 twips for 9pt) that Google Docs enforces.
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Full width line one", 72f, 540f, 100f, fontSize = 9f),
                line("Full width line two", 72f, 540f, 109.9626f, fontSize = 9f),
                line("short last line", 72f, 300f, 119.9252f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(207, paragraph.lineSpacingTwips)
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
        assertEquals(207, paragraph.lineSpacingTwips)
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
    fun monospaceLeadingIndentUsesMeasuredCharWidth() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("abcde", 50f, 73.55f, 100f, fontSize = 9f, fontFamily = "Courier New"),
                line("fghi", 73.55f, 92.39f, 110f, fontSize = 9f, fontFamily = "Courier New")
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        // Measured char width 4.71pt: (73.55 - 50) / 4.71 = 5 spaces.
        assertEquals("abcde\n     fghi", paragraphText(paragraph))
    }

    @Test
    fun centeredParagraphPreservesLineBreaks() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Andreas Gal, Brendan Eich,", 200f, 400f, 100f, fontSize = 9f),
                line("Mike Shaver, David Anderson", 220f, 380f, 110f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            200f,
            400f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.CENTER, paragraph.alignment)
        val text = paragraphText(paragraph)
        assertEquals(
            "Andreas Gal, Brendan Eich,\nMike Shaver, David Anderson",
            text
        )
        assertTrue("centered lines must keep a line break", text.contains("\n"))
        assertFalse("centered lines must not be space-joined", text.contains("Eich, Mike"))
        assertTrue(paragraph.runs.all { it.fontFamily == "Calibri" && it.sizePt == 9f })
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
    fun centeredMixedMonoEmailLineIsCenterWithoutIndent() {
        val text = "{gal,brendan,shaver}@mozilla.com"
        val emailLine = PdfTextLine(
            runs = listOf(
                DocxRun(
                    text = "{",
                    italic = true,
                    sizePt = 9f,
                    fontFamily = "Times New Roman"
                ),
                DocxRun(
                    text = "gal,brendan,shaver",
                    sizePt = 9f,
                    fontFamily = "Courier New"
                ),
                DocxRun(
                    text = "}",
                    italic = true,
                    sizePt = 9f,
                    fontFamily = "Times New Roman"
                ),
                DocxRun(
                    text = "@mozilla.com",
                    sizePt = 9f,
                    fontFamily = "Courier New"
                )
            ),
            leftPt = 91f,
            rightPt = 519f,
            baselineY = 100f,
            topY = 91f,
            bottomY = 100f,
            fontSizePt = 9f,
            text = text
        )

        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(emailLine),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.CENTER, paragraph.alignment)
        assertEquals(0, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
        assertEquals(text, paragraphText(paragraph))
        assertEquals(4, paragraph.runs.size)
        val opening = paragraph.runs[0]
        assertEquals("{", opening.text)
        assertEquals("Times New Roman", opening.fontFamily)
        assertTrue(opening.italic)
        assertTrue(opening.vertAlign == null)
        val user = paragraph.runs[1]
        assertEquals("gal,brendan,shaver", user.text)
        assertEquals("Courier New", user.fontFamily)
        assertFalse(user.italic)
        assertTrue(user.vertAlign == null)
        val closing = paragraph.runs[2]
        assertEquals("}", closing.text)
        assertEquals("Times New Roman", closing.fontFamily)
        assertTrue(closing.italic)
        assertTrue(closing.vertAlign == null)
        val domain = paragraph.runs[3]
        assertEquals("@mozilla.com", domain.text)
        assertEquals("Courier New", domain.fontFamily)
        assertFalse(domain.italic)
        assertTrue(domain.vertAlign == null)
        assertTrue(paragraph.runs.all { it.vertAlign == null })
    }

    @Test
    fun monoCodeLineStaysLeftWithIndent() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("code();", 66f, 250f, 100f, fontSize = 9f, fontFamily = "Courier New")),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertEquals(240, paragraph.indentLeftTwips)
        assertEquals(0, paragraph.firstLineIndentTwips)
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
        assertEquals("Right aligned one\nRight aligned two", paragraphText(paragraph))
    }

    @Test
    fun overhangingLineDoesNotBreakJustifiedParagraph() {
        val lines = ArrayList<PdfTextLine>()
        lines.add(
            PdfTextLine(
                runs = listOf(
                    DocxRun(
                        text = "\u2022 overhanging bullet text",
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    )
                ),
                leftPt = 59f,
                rightPt = 303.8f,
                baselineY = 570f,
                topY = 561f,
                bottomY = 570f,
                fontSizePt = 9f,
                text = "\u2022 overhanging bullet text"
            )
        )
        lines.add(
            PdfTextLine(
                runs = listOf(
                    DocxRun(
                        text = "The remainder of this paragraph is justified",
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    )
                ),
                leftPt = 65.95f,
                rightPt = 293.1f,
                baselineY = 633.9f,
                topY = 624.9f,
                bottomY = 633.9f,
                fontSizePt = 9f,
                text = "The remainder of this paragraph is justified"
            )
        )
        val continuationWords = listOf(
            "body", "text", "continues", "across", "several",
            "justified", "lines", "here", "now"
        )
        for ((index, wordText) in continuationWords.withIndex()) {
            val baseline = 643f + index * 10f
            lines.add(
                PdfTextLine(
                    runs = listOf(
                        DocxRun(
                            text = wordText,
                            sizePt = 9f,
                            fontFamily = "Times New Roman"
                        )
                    ),
                    leftPt = 54f,
                    rightPt = 293.1f,
                    baselineY = baseline,
                    topY = baseline - 9f,
                    bottomY = baseline,
                    fontSizePt = 9f,
                    text = wordText
                )
            )
        }

        val paragraphs = PdfTextLayout.buildParagraphs(
            lines,
            pageWidth,
            pageHeight,
            54f,
            306f
        )
        assertTrue("bullet should split from body paragraph", paragraphs.size >= 2)
        val paragraph = paragraphs.firstOrNull {
            paragraphText(it).startsWith("The remainder")
        }
        assertNotNull("body paragraph missing", paragraph)
        val target = paragraph!!
        assertEquals(DocxAlignment.JUSTIFY, target.alignment)
        assertEquals(0, target.indentLeftTwips)
        assertTrue(
            "first line indent expected around 239, was ${target.firstLineIndentTwips}",
            target.firstLineIndentTwips in 235..245
        )
        assertTrue(
            "line spacing expected 207, was ${target.lineSpacingTwips}",
            target.lineSpacingTwips == 207
        )
    }

    @Test
    fun captionBoldLabelStaysWithContinuation() {
        val line1Text = "Figure 1. Sample program: sieve of Eratosthenes. primes is"
        val line2Text = "initialized to an array of 100 false values on entry to this code"
        val line3Text = "snippet."
        val lines = listOf(
            PdfTextLine(
                runs = listOf(
                    DocxRun(
                        text = "Figure 1.",
                        bold = true,
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    ),
                    DocxRun(
                        text = " Sample program: sieve of Eratosthenes. primes is",
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    )
                ),
                leftPt = 317f,
                rightPt = 556f,
                baselineY = 144f,
                topY = 135f,
                bottomY = 144f,
                fontSizePt = 9f,
                text = line1Text
            ),
            PdfTextLine(
                runs = listOf(
                    DocxRun(
                        text = line2Text,
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    )
                ),
                leftPt = 317f,
                rightPt = 556f,
                baselineY = 154f,
                topY = 145f,
                bottomY = 154f,
                fontSizePt = 9f,
                text = line2Text
            ),
            PdfTextLine(
                runs = listOf(
                    DocxRun(
                        text = line3Text,
                        sizePt = 9f,
                        fontFamily = "Times New Roman"
                    )
                ),
                leftPt = 317f,
                rightPt = 400f,
                baselineY = 164f,
                topY = 155f,
                bottomY = 164f,
                fontSizePt = 9f,
                text = line3Text
            )
        )

        val paragraphs = PdfTextLayout.buildParagraphs(
            lines,
            pageWidth,
            pageHeight,
            317f,
            556f
        )
        assertEquals("caption lines should stay one paragraph", 1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertTrue("first run should stay bold", paragraph.runs.first().bold)
        val text = paragraphText(paragraph)
        assertTrue(text.contains("Figure 1. Sample program"))
        assertTrue(text.contains("initialized to an array of 100 false values"))
        assertTrue(text.contains("snippet."))
        assertTrue("caption should keep lines together", paragraph.keepLines)
        assertFalse("caption should not keep with next", paragraph.keepNext)
    }

    @Test
    fun keepFlagsForCaptionHeadingAndBody() {
        val caption = PdfTextLayout.buildParagraphs(
            listOf(line("Figure 2. Filter response curve", 72f, 400f, 100f)),
            pageWidth,
            pageHeight
        ).single()
        assertTrue("caption should set keepLines", caption.keepLines)
        assertFalse("caption should not set keepNext", caption.keepNext)

        val heading = PdfTextLayout.buildParagraphs(
            listOf(line("Methods", 72f, 150f, 100f, fontSize = 12f, bold = true)),
            pageWidth,
            pageHeight
        ).single()
        assertTrue("bold heading should set keepNext", heading.keepNext)
        assertTrue("bold heading should set keepLines", heading.keepLines)

        val body = PdfTextLayout.buildParagraphs(
            listOf(line("Normal body text without emphasis", 72f, 300f, 100f)),
            pageWidth,
            pageHeight
        ).single()
        assertFalse("body should not set keepNext", body.keepNext)
        assertFalse("body should not set keepLines", body.keepLines)
    }

    @Test
    fun shortStandaloneLinesSplitWithColumnRightEdge() {
        val lines = listOf(
            line("First short line", 90f, 289.01f, 110.64f, fontSize = 12f),
            line("Second short line", 90f, 261.72f, 124.44f, fontSize = 12f)
        )
        val withEdge = PdfTextLayout.buildParagraphs(
            lines,
            pageWidth,
            pageHeight,
            contentLeftPt = 90f,
            contentRightPt = 289.01f,
            columnRightEdgePt = 522f
        )
        assertEquals("short lines should split into two paragraphs", 2, withEdge.size)
        assertEquals("First short line", paragraphText(withEdge[0]))
        assertEquals("Second short line", paragraphText(withEdge[1]))
        assertTrue(
            "first paragraph should stay left aligned",
            withEdge[0].alignment == DocxAlignment.LEFT
        )
        assertTrue(
            "second paragraph should stay left aligned",
            withEdge[1].alignment == DocxAlignment.LEFT
        )

        val withoutEdge = PdfTextLayout.buildParagraphs(
            lines,
            pageWidth,
            pageHeight,
            contentLeftPt = 90f,
            contentRightPt = 289.01f,
            columnRightEdgePt = null
        )
        assertEquals("null column edge keeps existing merge behavior", 1, withoutEdge.size)
        assertEquals(
            "First short line Second short line",
            paragraphText(withoutEdge[0])
        )
    }

    @Test
    fun tabbedRowLineSpacingFallsBackToFontPitch() {
        val ninePoint = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f, fontSize = 9f),
                line("Value", 150f, 200f, 100f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        assertEquals(1, ninePoint.size)
        assertEquals(207, ninePoint[0].lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, ninePoint[0].lineSpacingRule)

        val eightPoint = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f, fontSize = 8f),
                line("Value", 150f, 200f, 100f, fontSize = 8f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        assertEquals(1, eightPoint.size)
        assertEquals(184, eightPoint[0].lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, eightPoint[0].lineSpacingRule)
    }

    @Test
    fun singleLineBodyGetsExactFontPitchWithFitMargin() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("Caption fragment", 58f, 180f, 100f, fontSize = 9f)),
            pageWidth,
            pageHeight,
            54f,
            306f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        assertEquals(80, paragraph.indentLeftTwips)
        assertEquals(207, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)

        val title = PdfTextLayout.buildParagraphs(
            listOf(line("Chapter", 72f, 180f, 100f, fontSize = 14f)),
            pageWidth,
            pageHeight
        ).single()
        assertEquals(0, title.lineSpacingTwips)
    }

    @Test
    fun tableCellsSameBaselineJoinWithTabs() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f),
                line("JS Type", 150f, 200f, 100f),
                line("Description", 250f, 330f, 100f),
                line("x", 54f, 60f, 112f),
                line("object", 150f, 200f, 112f),
                line("an object", 250f, 310f, 112f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals("Expected one tabbed paragraph per table row", 2, paragraphs.size)

        val first = paragraphs[0]
        assertEquals("Tag\tJS Type\tDescription", paragraphText(first))
        assertFalse("cells must not be space joined", paragraphText(first).contains("Tag JS"))
        assertFalse("cells must not be newline joined", paragraphText(first).contains("\n"))
        assertEquals(DocxAlignment.LEFT, first.alignment)
        assertEquals(2, first.tabStopsTwips.size)
        assertTrue(
            "first tab stop expected near 1920, was ${first.tabStopsTwips}",
            abs(first.tabStopsTwips[0] - 1920) <= 80
        )
        assertTrue(
            "second tab stop expected near 3920, was ${first.tabStopsTwips}",
            abs(first.tabStopsTwips[1] - 3920) <= 80
        )
        assertTrue(first.tabStopsTwips[0] < first.tabStopsTwips[1])

        val second = paragraphs[1]
        assertEquals("x\tobject\tan object", paragraphText(second))
        assertTrue("second row should contain tabs", paragraphText(second).contains("\t"))
        assertEquals(DocxAlignment.LEFT, second.alignment)
        assertEquals(2, second.tabStopsTwips.size)
        assertTrue(
            "first tab stop expected near 1920, was ${second.tabStopsTwips}",
            abs(second.tabStopsTwips[0] - 1920) <= 80
        )
        assertTrue(
            "second tab stop expected near 3920, was ${second.tabStopsTwips}",
            abs(second.tabStopsTwips[1] - 3920) <= 80
        )
    }

    @Test
    fun headingToBodyGapUsesRenderedPitch() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Abstract", 72f, 150f, 100f, fontSize = 11f, bold = true),
                line(
                    "Body line one spanning the full text column width",
                    72f,
                    540f,
                    113.95f,
                    fontSize = 9f
                ),
                line("short body line two", 72f, 300f, 123.9126f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        assertEquals("Abstract", paragraphText(paragraphs[0]))
        assertEquals(207, paragraphs[1].lineSpacingTwips)
        assertTrue(
            "heading to body spaceAfter expected ~74, was ${paragraphs[0].spaceAfterTwips}",
            abs(paragraphs[0].spaceAfterTwips - 74) <= 10
        )
    }

    @Test
    fun bodyToHeadingGapUsesHeadingHeight() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Body line one spanning the full text column width",
                    72f,
                    540f,
                    100f,
                    fontSize = 9f
                ),
                line("short body line two", 72f, 300f, 109.9626f, fontSize = 9f),
                line("1. Introduction", 72f, 180f, 177.7026f, fontSize = 11f, bold = true)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        assertEquals(207, paragraphs[0].lineSpacingTwips)
        assertEquals("1. Introduction", paragraphText(paragraphs[1]))
        assertTrue(
            "body to heading spaceAfter expected ~1110, was ${paragraphs[0].spaceAfterTwips}",
            abs(paragraphs[0].spaceAfterTwips - 1110) <= 30
        )
    }

    @Test
    fun referenceEntryKeepsContinuationWithHangingIndent() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "[2] Mozilla \u2014 Firefox web browser and Thunderbird email client -",
                    58f,
                    293.1f,
                    164.4f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "http://www.mozilla.com.",
                    70.765f,
                    150.171f,
                    173.37f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "[3] Another reference entry",
                    58f,
                    250f,
                    181.9f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            293.1f
        )

        assertEquals(2, paragraphs.size)
        val ref = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, ref.alignment)
        assertEquals(335, ref.indentLeftTwips)
        assertTrue(
            "hanging indent expected near -256, was ${ref.firstLineIndentTwips}",
            abs(ref.firstLineIndentTwips + 256) <= 2
        )
        assertEquals(
            "[2] Mozilla \u2014 Firefox web browser and Thunderbird email client - http://www.mozilla.com.",
            paragraphText(ref)
        )
        val next = paragraphs[1]
        assertTrue(paragraphText(next).startsWith("[3]"))
        assertEquals(DocxAlignment.LEFT, next.alignment)
    }

    @Test
    fun tabbedReferenceEntryKeepsContinuationWithHangingIndent() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "[4] SpiderMonkey",
                    57.985f,
                    151f,
                    196.78f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "(JavaScript-C)",
                    152.55f,
                    232f,
                    196.78f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "Engine",
                    233.26f,
                    289f,
                    196.78f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "-",
                    290.449f,
                    293.103f,
                    196.78f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "http://www.mozilla.org/js/spidermonkey/",
                    70.765f,
                    203.85f,
                    205.75f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                ),
                line(
                    "[5] Rhino",
                    57.985f,
                    250f,
                    217.45f,
                    fontSize = 8f,
                    fontFamily = "Times New Roman"
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            293.1f
        )

        assertEquals(2, paragraphs.size)
        val ref = paragraphs[0]
        assertEquals(DocxAlignment.LEFT, ref.alignment)
        assertEquals(335, ref.indentLeftTwips)
        assertEquals(-256, ref.firstLineIndentTwips)
        assertEquals(184, ref.lineSpacingTwips)
        assertTrue(
            "expected three tab stops near 1971/3585/4725, was ${ref.tabStopsTwips}",
            ref.tabStopsTwips.size == 3 &&
                abs(ref.tabStopsTwips[0] - 1971) <= 2 &&
                abs(ref.tabStopsTwips[1] - 3585) <= 2 &&
                abs(ref.tabStopsTwips[2] - 4725) <= 5
        )
        assertEquals(
            "[4] SpiderMonkey\t(JavaScript-C)\tEngine\t-\n" +
                "http://www.mozilla.org/js/spidermonkey/",
            paragraphText(ref)
        )
        val next = paragraphs[1]
        assertEquals("[5] Rhino", paragraphText(next))
        assertEquals(DocxAlignment.LEFT, next.alignment)
    }

    @Test
    fun fullWidthLeftLineIsNotCentered() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(line("Full width body line at column edges", 58f, 293.1f, 100f, fontSize = 9f)),
            pageWidth,
            pageHeight,
            54f,
            293.1f
        )

        assertEquals(1, paragraphs.size)
        assertEquals(DocxAlignment.LEFT, paragraphs[0].alignment)
    }

    @Test
    fun captionRunsDropBodyTracking() {
        val caption = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Figure 9. Example caption",
                    72f,
                    260f,
                    100f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals(0, caption.runs.first().charSpacingTwips)

        val tableCaption = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Table 3. Example values",
                    72f,
                    260f,
                    100f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals(0, tableCaption.runs.first().charSpacingTwips)

        val body = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Normal body text without caption label",
                    72f,
                    300f,
                    100f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals(-6, body.runs.first().charSpacingTwips)

        val multiLineCaption = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Figure 5. Multi-line caption first line",
                    72f,
                    556f,
                    100f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                ),
                line(
                    "second line of the caption",
                    72f,
                    556f,
                    111f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertTrue(
            "multi-line caption should keep body tracking",
            multiLineCaption.runs.all { it.charSpacingTwips == -6 }
        )

        val prose = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Figure 7 shows that the parser handles this case",
                    72f,
                    556f,
                    100f,
                    fontSize = 9f,
                    fontFamily = "Times New Roman",
                    charSpacingTwips = -6
                )
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals(-6, prose.runs.first().charSpacingTwips)
    }

    @Test
    fun tabRowLastStopClampedForTrailingHyphen() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("[4]", 58f, 72f, 100f, fontSize = 9f),
                line("SpiderMonkey", 90f, 150f, 100f, fontSize = 9f),
                line("(JavaScript-C)", 160f, 235f, 100f, fontSize = 9f),
                line("Engine", 245f, 275f, 100f, fontSize = 9f),
                line("-", 290.45f, 293.09f, 100f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            293.1f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        val columnWidthTwips = ((293.1f - 54f) * 20f).roundToInt()
        val lastWidthTwips = ((293.09f - 290.45f) * 20f).roundToInt()
        val lastStop = paragraph.tabStopsTwips.last()
        assertTrue(
            "last stop should be clamped to $columnWidthTwips - $lastWidthTwips - 2: $lastStop",
            lastStop <= columnWidthTwips - lastWidthTwips - 2
        )
        assertTrue("tab stops must stay sorted", paragraph.tabStopsTwips == paragraph.tabStopsTwips.sorted())
        assertTrue(
            "tab stops must be distinct",
            paragraph.tabStopsTwips.distinct().size == paragraph.tabStopsTwips.size
        )
    }

    @Test
    fun smallGapAboveThresholdKept() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Copyright line one spanning the column width",
                    72f,
                    540f,
                    100f,
                    fontSize = 8f
                ),
                line("permission line two", 72f, 300f, 107.98f, fontSize = 8f),
                line(
                    "PLDI line one spanning the column width",
                    72f,
                    540f,
                    120.95f,
                    fontSize = 8f
                ),
                line("PLDI line two", 72f, 500f, 128.93f, fontSize = 8f)
            ),
            pageWidth,
            pageHeight
        )

        assertEquals(2, paragraphs.size)
        // 8pt prose is floored to the 1.15x font pitch (184 twips = 9.2pt).
        assertEquals(184, paragraphs[0].lineSpacingTwips)
        assertEquals(184, paragraphs[1].lineSpacingTwips)
        assertTrue(
            "small gap spaceAfter expected ~75, was ${paragraphs[0].spaceAfterTwips}",
            abs(paragraphs[0].spaceAfterTwips - 75) <= 8
        )
    }

    @Test
    fun bulletParagraphWidensSpaceAfterMarker() {
        val bulletLine = PdfTextLine(
            runs = listOf(
                DocxRun(
                    text = "\u2022",
                    italic = true,
                    sizePt = 9f,
                    fontFamily = "Times New Roman"
                ),
                DocxRun(
                    text = " The VM",
                    sizePt = 9f,
                    fontFamily = "Times New Roman"
                )
            ),
            leftPt = 54f,
            rightPt = 200f,
            baselineY = 100f,
            topY = 91f,
            bottomY = 100f,
            fontSizePt = 9f,
            text = "\u2022 The VM"
        )
        val bulletParagraph = PdfTextLayout.buildParagraphs(
            listOf(bulletLine),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals(
            "second run should start with two spaces: " +
                bulletParagraph.runs.map { it.text },
            "  The VM",
            bulletParagraph.runs[1].text
        )
        assertEquals("\u2022  The VM", paragraphText(bulletParagraph))

        val regularLine = PdfTextLine(
            runs = listOf(
                DocxRun(text = "A", sizePt = 9f, fontFamily = "Times New Roman"),
                DocxRun(text = " B", sizePt = 9f, fontFamily = "Times New Roman")
            ),
            leftPt = 54f,
            rightPt = 200f,
            baselineY = 100f,
            topY = 91f,
            bottomY = 100f,
            fontSizePt = 9f,
            text = "A B"
        )
        val regularParagraph = PdfTextLayout.buildParagraphs(
            listOf(regularLine),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals("A B", paragraphText(regularParagraph))

        val mergedParagraph = PdfTextLayout.buildParagraphs(
            listOf(line("\u2022 The VM", 54f, 200f, 100f, fontSize = 9f, fontFamily = "Times New Roman")),
            pageWidth,
            pageHeight,
            54f,
            556f
        ).single()
        assertEquals("\u2022  The VM", paragraphText(mergedParagraph))
    }

    @Test
    fun singleLineAndTabbedRowsUseFlowSourcePitchRatio() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Body line one spanning the full text column width",
                    72f,
                    540f,
                    100f,
                    fontSize = 11f
                ),
                line(
                    "Body line two spanning the full text column width",
                    72f,
                    540f,
                    112.85f,
                    fontSize = 11f
                ),
                line(
                    "Body line three spanning the full text column width",
                    72f,
                    540f,
                    125.7f,
                    fontSize = 11f
                ),
                line("Single line caption", 72f, 200f, 200f, fontSize = 11f),
                line("Tag", 54f, 80f, 300f, fontSize = 10.5f),
                line("Value", 150f, 200f, 300f, fontSize = 10.5f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        assertEquals(3, paragraphs.size)
        assertEquals(257, paragraphs[0].lineSpacingTwips)
        assertEquals(257, paragraphs[1].lineSpacingTwips)
        assertEquals(245, paragraphs[2].lineSpacingTwips)
    }

    @Test
    fun centeredGroupsAreIgnoredForSourcePitchRatio() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Centered Title Line One", 200f, 412f, 100f, fontSize = 16f),
                line("Centered Title Line Two", 160f, 452f, 120.2f, fontSize = 16f),
                line(
                    "Body line one spanning the full text column width",
                    72f,
                    540f,
                    160f,
                    fontSize = 9f
                ),
                line(
                    "Body line two spanning the full text column width",
                    72f,
                    540f,
                    169.9626f,
                    fontSize = 9f
                ),
                line("Body single line after flow", 72f, 300f, 200f, fontSize = 10f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(3, paragraphs.size)
        assertEquals(DocxAlignment.CENTER, paragraphs[0].alignment)
        assertEquals(404, paragraphs[0].lineSpacingTwips)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[1].alignment)
        assertEquals(207, paragraphs[1].lineSpacingTwips)
        // Ratio comes only from the 9pt left body (199 / 180), not the centered
        // 16pt title (404 / 320): 1.1056 * 10 * 20 -> 221 twips.
        assertEquals(230, paragraphs[2].lineSpacingTwips)
    }

    @Test
    fun twoLineExplicitBodyParagraphWithFullFirstLineIsJustify() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Full width first line spanning the whole body column", 72f, 540f, 200f),
                line("short last line", 72f, 300f, 212f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(1, paragraphs.size)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[0].alignment)
    }

    @Test
    fun justifiedParagraphAllowsRightEdgeWithinNearEdgeTolerance() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("First justified body line reaching the right edge", 72f, 540f, 200f),
                line("Second justified body line also full width", 72f, 537.5f, 212f),
                line("Third justified body line slightly narrower", 72f, 538f, 224f),
                line("short last line", 72f, 280f, 236f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(1, paragraphs.size)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[0].alignment)
    }

    @Test
    fun numberedSingleLineRowUsesSiblingCommonTabStop() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f, fontSize = 9f),
                line("Value", 92.5f, 150f, 100f, fontSize = 9f),
                line("3  Interacting with the table row", 54f, 220f, 112f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        assertEquals(2, paragraphs.size)
        val row = paragraphs[1]
        assertEquals("3\tInteracting with the table row", paragraphText(row))
        assertEquals(listOf(770), row.tabStopsTwips)
        assertTrue("row should split digits and tab into runs", row.runs.size >= 2)
    }

    @Test
    fun firstNumberedRowStartsNewParagraphAfterPlainText() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Intro paragraph text spanning the column", 72f, 540f, 100f, fontSize = 9f),
                line("1  Item one in the table", 72f, 300f, 112f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(2, paragraphs.size)
        assertEquals("Intro paragraph text spanning the column", paragraphText(paragraphs[0]))
        assertEquals("1\tItem one in the table", paragraphText(paragraphs[1]))
        assertTrue(
            "numbered row should split digits and tab into runs",
            paragraphs[1].runs.size >= 2
        )
    }

    @Test
    fun continuationAfterTabbedRowIsForcedLeft() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f, fontSize = 9f),
                line("Value", 120f, 300f, 100f, fontSize = 9f),
                line("continuation", 120f, 490f, 112f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        val continuation = paragraphs.firstOrNull { paragraphText(it) == "continuation" }
        assertNotNull("continuation paragraph missing", continuation)
        assertEquals(DocxAlignment.LEFT, continuation!!.alignment)
        assertEquals(1320, continuation.indentLeftTwips)
        assertEquals(0, continuation.firstLineIndentTwips)
    }

    @Test
    fun centeredTitleAfterTabbedRowStaysCentered() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Overview of the Technology Acceptance Model: Origins, Developments and Future Directions",
                    91.12f,
                    443f,
                    80f,
                    fontSize = 9f
                ),
                line("M Y Chuttur", 453.35f, 504f, 80f, fontSize = 9f),
                line(
                    "Overview of the Technology Acceptance Model:",
                    169.9f,
                    425.4f,
                    95f,
                    fontSize = 12f
                ),
                line(
                    "Origins, Developments and Future Directions",
                    190f,
                    405.3f,
                    110f,
                    fontSize = 12f
                )
            ),
            pageWidth,
            pageHeight,
            91.12f,
            504.18f
        )
        assertEquals(2, paragraphs.size)
        val header = paragraphs[0]
        assertEquals(listOf(7245), header.tabStopsTwips)
        assertEquals(DocxAlignment.LEFT, header.alignment)
        val title = paragraphs[1]
        assertEquals(DocxAlignment.CENTER, title.alignment)
        assertEquals(0, title.indentLeftTwips)
        assertEquals(0, title.firstLineIndentTwips)
        assertEquals(
            "Overview of the Technology Acceptance Model:\n" +
                "Origins, Developments and Future Directions",
            paragraphText(title)
        )
        assertFalse("centered title must not be tabbed", paragraphText(title).contains("\t"))
    }

    @Test
    fun numberedTableRowBeforeTabbedRowGetsTabStop() {
        for ((marker, nextMarker, content) in listOf(
            Triple("6", "7", "I find it easy to recover from errors encountered while using electronic mail."),
            Triple("11", "12", "My interaction with the electronic mail system is easy for me to understand."),
            Triple("8", "9", "My interaction with the electronic mail system is clear and understandable.")
        )) {
            val bodyLeft = 91.12f
            val secondCellLeft = bodyLeft + 1005 / 20f
            val paragraphs = PdfTextLayout.buildParagraphs(
                listOf(
                    line("$marker  $content", bodyLeft, 500.49f, 100f, fontSize = 11f),
                    line(nextMarker, bodyLeft, 97.2f, 112.85f, fontSize = 11f),
                    line(
                        "The electronic mail system is rigid and inflexible to interact with.",
                        secondCellLeft,
                        444.58f,
                        112.85f,
                        fontSize = 11f
                    )
                ),
                595f,
                842f,
                bodyLeft,
                504.1f
            )
            assertEquals("expected separate rows for marker $marker", 2, paragraphs.size)
            val row = paragraphs[0]
            assertEquals("$marker\t$content", paragraphText(row))
            assertEquals(listOf(1005), row.tabStopsTwips)
            val nextRow = paragraphs[1]
            assertTrue(
                "next row $nextMarker should contain a tab",
                paragraphText(nextRow).contains("\t")
            )
            assertEquals(listOf(1005), nextRow.tabStopsTwips)
        }
    }

    @Test
    fun continuationAfterTabbedRowKeepsTabStopIndent() {
        for (stopTwips in listOf(3198, 1005)) {
            val bodyLeft = 91.2f
            val secondCellLeft = bodyLeft + stopTwips / 20f
            val paragraphs = PdfTextLayout.buildParagraphs(
                listOf(
                    line("Variable", bodyLeft, 160f, 100f, fontSize = 9f),
                    line("Definition", secondCellLeft, 360f, 100f, fontSize = 9f),
                    line("continuation", secondCellLeft, 340f, 112f, fontSize = 9f)
                ),
                595f,
                842f,
                bodyLeft,
                504.1f
            )
            val continuation = paragraphs.firstOrNull { paragraphText(it) == "continuation" }
            assertNotNull("continuation paragraph missing for stop $stopTwips", continuation)
            assertEquals(DocxAlignment.LEFT, continuation!!.alignment)
            assertEquals(stopTwips, continuation.indentLeftTwips)
            assertEquals(0, continuation.firstLineIndentTwips)
        }
    }

    @Test
    fun fallbackPitchRatioAppliesWhenFlowHasNoMultilineRatio() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Row one", 72f, 200f, 100f),
                line("Row two", 72f, 200f, 112.85f),
                line("Row three", 72f, 200f, 125.7f),
                line("Row four", 72f, 200f, 138.55f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f,
            fallbackPitchRatio = 1.168f
        )
        assertTrue(paragraphs.isNotEmpty())
        assertEquals(257, paragraphs[0].lineSpacingTwips)
    }

    @Test
    fun boldSingleLineDoesNotUseSourcePitchRatio() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "Body line one spanning the full text column width",
                    72f,
                    540f,
                    100f,
                    fontSize = 11f
                ),
                line(
                    "Body line two spanning the full text column width",
                    72f,
                    540f,
                    112.85f,
                    fontSize = 11f
                ),
                line(
                    "Body line three spanning the full text column width",
                    72f,
                    540f,
                    125.7f,
                    fontSize = 11f
                ),
                line("Heading", 72f, 150f, 200f, fontSize = 11f, bold = true),
                line("Bold Note", 72f, 150f, 230f, fontSize = 9f, bold = true),
                line("Regular Caption", 72f, 200f, 260f, fontSize = 10.5f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(4, paragraphs.size)
        assertEquals(257, paragraphs[0].lineSpacingTwips)
        assertEquals("bold 11pt heading keeps auto spacing", 0, paragraphs[1].lineSpacingTwips)
        assertEquals("bold 9pt note keeps fallback pitch", 207, paragraphs[2].lineSpacingTwips)
        assertEquals("regular 10.5pt keeps ratio pitch", 245, paragraphs[3].lineSpacingTwips)
    }

    @Test
    fun continuationIndentAllowsMoreThan2880Twips() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "First line starts at the body margin and spans the column",
                    72f,
                    540f,
                    100f,
                    fontSize = 9f
                ),
                line(
                    "continuation line indented far to the right",
                    242f,
                    540f,
                    110f,
                    fontSize = 9f
                ),
                line(
                    "continued indented line ending short",
                    242f,
                    500f,
                    120f,
                    fontSize = 9f
                )
            ),
            pageWidth,
            pageHeight,
            contentLeftPt = 72f,
            contentRightPt = 540f
        )
        assertEquals(1, paragraphs.size)
        assertEquals(3400, paragraphs[0].indentLeftTwips)
    }

    @Test
    fun yearWithParenthesisDoesNotSplitParagraph() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line(
                    "With more than 700 citations to his original proposal for TAM,",
                    72f,
                    540f,
                    100f
                ),
                line("1989) has been adapted and extended in many ways.", 72f, 360f, 112.5f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(1, paragraphs.size)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[0].alignment)
        assertTrue(paragraphText(paragraphs[0]).contains("1989) has been adapted"))
    }

    @Test
    fun shortLineAfterFlushRightGroupSplitsAndJustifiesBothParagraphs() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("First full width line of paragraph one reaching the edge", 72f, 540f, 100f),
                line("Second full width line of paragraph one reaching the edge", 72f, 540f, 112.5f),
                line("Paragraph one ends with a short last line", 72f, 510f, 125f),
                line("First full width line of paragraph two reaching the edge", 72f, 540f, 137.5f),
                line("Second full width line of paragraph two reaching the edge", 72f, 540f, 150f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(2, paragraphs.size)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[0].alignment)
        assertEquals(DocxAlignment.JUSTIFY, paragraphs[1].alignment)
        assertTrue(paragraphText(paragraphs[0]).contains("short last line"))
        assertTrue(
            paragraphText(paragraphs[1])
                .startsWith("First full width line of paragraph two")
        )
    }

    @Test
    fun proseReflowJoinsLinesWithSpacesAndReportsWrappedLines() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("The quick brown fox jumps over the lazy dog and keeps", 72f, 540f, 100f, fontSize = 9f),
                line("running until it reaches the far edge of the column", 72f, 540f, 109.95f, fontSize = 9f),
                line("where it stops.", 72f, 200f, 119.9f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            72f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        val text = paragraphText(paragraph)
        assertFalse("prose must not keep hard breaks", text.contains("\n"))
        assertTrue(text.contains("keeps running"))
        assertTrue(text.contains("column where"))
        assertEquals(3, paragraph.wrappedLineCount)
        assertEquals(207, paragraph.lineSpacingTwips)
        assertEquals(DocxLineRule.EXACT, paragraph.lineSpacingRule)
    }

    @Test
    fun proseReflowKeepsHyphenFragmentsWithoutSpace() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("The compiler is quite slow when it com-", 72f, 540f, 100f, fontSize = 9f),
                line("piles large programs with mixed-", 72f, 540f, 109.95f, fontSize = 9f),
                line("mode execution in New York: Springer-", 72f, 540f, 119.9f, fontSize = 9f),
                line("Verlag, pages 982-", 72f, 540f, 129.85f, fontSize = 9f),
                line("1003.", 72f, 200f, 139.8f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            72f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val text = paragraphText(paragraphs[0])
        assertFalse("hyphen fragments must not keep hard breaks", text.contains("\n"))
        assertTrue("hyphenated line break should keep hyphen: $text", text.contains("com-piles"))
        assertTrue("compound hyphen should be preserved: $text", text.contains("mixed-mode"))
        assertTrue("uppercase compound hyphen should be preserved: $text", text.contains("Springer-Verlag"))
        assertTrue("digit range hyphen should be preserved: $text", text.contains("982-1003"))
        assertFalse("hyphen fragments must not get an inserted space: $text", text.contains("com- piles"))
    }

    @Test
    fun proseReflowSpacesStandaloneDashJoin() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("[2] Mozilla \u2014 Firefox web browser and Thunderbird email client -", 58f, 293.1f, 164.4f, fontSize = 8f, fontFamily = "Times New Roman"),
                line("http://www.mozilla.com.", 70.765f, 150.171f, 173.37f, fontSize = 8f, fontFamily = "Times New Roman")
            ),
            pageWidth,
            pageHeight,
            54f,
            293.1f
        )

        assertEquals(1, paragraphs.size)
        val text = paragraphText(paragraphs[0])
        assertFalse(text.contains("\n"))
        assertTrue("standalone dash should be spaced: $text", text.contains("client - http://"))
        assertEquals(184, paragraphs[0].lineSpacingTwips)
    }

    @Test
    fun leadingIndentedCodeBlockKeepsLineBreaks() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("  for (var i = 0; i < 10; ++i) { total += values[i]; }", 72f, 540f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
                line("    total += values[i % values.size] + offsets[i];", 72f, 540f, 110f, fontSize = 9f, fontFamily = "Times New Roman"),
                line("  }", 72f, 120f, 120f, fontSize = 9f, fontFamily = "Times New Roman")
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        val text = paragraphText(paragraph)
        assertTrue("code block must keep line breaks", text.contains("\n"))
        assertEquals(0, paragraph.wrappedLineCount)
    }

    @Test
    fun geometryIndentedBlockKeepsLineBreaksWhenLeadingSpacesTrimmed() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("for (var i = 0; i < 10; ++i) { total += values[i]; }", 72f, 540f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
                line("total += values[i % values.size] + offsets[i];", 72f, 540f, 110f, fontSize = 9f, fontFamily = "Times New Roman"),
                line("}", 72f, 120f, 120f, fontSize = 9f, fontFamily = "Times New Roman")
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val paragraph = paragraphs[0]
        val text = paragraphText(paragraph)
        assertTrue("geometry-indented block must keep line breaks", text.contains("\n"))
        assertEquals(0, paragraph.wrappedLineCount)
    }

    @Test
    fun geometryIndentBelowThresholdStillReflowsProse() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("This is a normal prose line that fills the column", 57f, 540f, 100f, fontSize = 9f),
                line("and continues on the next source line without a hard break", 57f, 540f, 110f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )

        assertEquals(1, paragraphs.size)
        val text = paragraphText(paragraphs[0])
        assertFalse("small geometry offset must still reflow", text.contains("\n"))
        assertEquals(2, paragraphs[0].wrappedLineCount)
    }

    @Test
    fun monospaceAndTabbedParagraphsDoNotReportWrappedLines() {
        val mono = PdfTextLayout.buildParagraphs(
            listOf(
                line("int x = 0;", 50f, 160f, 100f, fontSize = 9f, fontFamily = "Courier New"),
                line("return x;", 50f, 120f, 110f, fontSize = 9f, fontFamily = "Courier New")
            ),
            pageWidth,
            pageHeight
        ).single()
        assertEquals(0, mono.wrappedLineCount)
        assertTrue(paragraphText(mono).contains("\n"))

        val tabbed = PdfTextLayout.buildParagraphs(
            listOf(
                line("Tag", 54f, 80f, 100f, fontSize = 9f),
                line("Value", 150f, 200f, 100f, fontSize = 9f),
                line("Next", 54f, 80f, 112f, fontSize = 9f),
                line("Row", 150f, 200f, 112f, fontSize = 9f)
            ),
            pageWidth,
            pageHeight,
            54f,
            556f
        )
        assertTrue(tabbed.all { it.wrappedLineCount == 0 })
        assertTrue("tabbed rows must keep tabs", paragraphText(tabbed[0]).contains("\t"))
    }

    @Test
    fun raggedLeftLinesDoNotSplitAfterShortLine() {
        val paragraphs = PdfTextLayout.buildParagraphs(
            listOf(
                line("Ragged abstract line one with uneven right edge", 72f, 540f, 100f),
                line("Ragged abstract line two with uneven right edge", 72f, 525f, 112.5f),
                line("Ragged abstract line three with uneven right edge", 72f, 505f, 125f),
                line("Ragged abstract line four with uneven right edge", 72f, 515f, 137.5f)
            ),
            pageWidth,
            pageHeight,
            72f,
            540f
        )
        assertEquals(1, paragraphs.size)
    }
}

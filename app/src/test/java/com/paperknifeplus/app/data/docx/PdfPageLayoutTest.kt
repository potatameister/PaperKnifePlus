package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageLayoutTest {

    private val pageWidth = 612f
    private val pageHeight = 792f

    private fun word(
        text: String,
        left: Float,
        right: Float,
        baseline: Float,
        fontSize: Float = 11f
    ): PdfWord {
        val run = DocxRun(
            text = text,
            sizePt = fontSize,
            fontFamily = "Calibri"
        )
        return PdfWord(
            run = run,
            leftPt = left,
            rightPt = right,
            baselineY = baseline,
            topY = baseline - fontSize,
            bottomY = baseline,
            fontSizePt = fontSize
        )
    }

    private fun paragraphText(paragraph: DocxParagraph): String {
        return paragraph.runs.joinToString("") { it.text }
    }

    private fun allText(paragraphs: List<DocxParagraph>): String {
        return paragraphs.joinToString("\n") { paragraphText(it) }
    }

    @Test
    fun twoColumnReadingOrder() {
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 100f + index * 12f
            words.add(word(leftLabels[index], 50f, 290f, baseline))
            words.add(word(rightLabels[index], 322f, 560f, baseline))
        }

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        val joined = allText(paragraphs)
        val leftOne = joined.indexOf("Left one")
        val leftTwo = joined.indexOf("Left two")
        val rightOne = joined.indexOf("Right one")
        val rightTwo = joined.indexOf("Right two")
        assertTrue("left column text missing", leftOne >= 0 && leftTwo >= 0)
        assertTrue("right column text missing", rightOne >= 0 && rightTwo >= 0)
        assertTrue("left column should precede right column", leftOne < leftTwo)
        assertTrue("left column should precede right column", leftTwo < rightOne)
        assertTrue("right column should follow left column", rightOne < rightTwo)
        assertFalse(
            "no paragraph should mix left and right columns",
            paragraphs.any { paragraph ->
                val text = paragraphText(paragraph)
                text.contains("Left") && text.contains("Right")
            }
        )
    }

    @Test
    fun filtersWordsInsideFigure() {
        val figure = PdfRectBox(left = 350f, top = 150f, right = 550f, bottom = 300f)
        val words = listOf(
            word("Body text", 50f, 290f, 100f),
            word("Label", 400f, 440f, 200f),
            word("Below body", 50f, 290f, 320f)
        )

        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            listOf(figure),
            pageWidth,
            pageHeight
        )
        val joined = allText(paragraphs)
        assertFalse("figure label should be dropped", joined.contains("Label"))
        assertTrue("body text should be retained", joined.contains("Body text"))
        assertTrue("body text below figure should be retained", joined.contains("Below body"))
    }

    @Test
    fun spanningTitleThenColumns() {
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        val words = mutableListOf<PdfWord>()
        words.add(word("Document Title", 150f, 460f, 60f, fontSize = 18f))
        for (index in 0 until 4) {
            val baseline = 120f + index * 12f
            words.add(word(leftLabels[index], 50f, 290f, baseline))
            words.add(word(rightLabels[index], 322f, 560f, baseline))
        }

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertTrue("expected paragraphs", paragraphs.isNotEmpty())
        assertTrue(
            "first paragraph should be the spanning title",
            paragraphText(paragraphs.first()).contains("Document Title")
        )
        val joined = allText(paragraphs)
        val titleIndex = joined.indexOf("Document Title")
        val leftIndex = joined.indexOf("Left one")
        val rightIndex = joined.indexOf("Right one")
        assertTrue("title should precede body", titleIndex >= 0 && titleIndex < leftIndex)
        assertTrue("left column should precede right column", leftIndex < rightIndex)
    }

    @Test
    fun splitsLargeGapsWithinRow() {
        val words = listOf(
            word("Alpha", 50f, 90f, 100f),
            word("Beta", 200f, 240f, 100f)
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        val joined = allText(paragraphs)
        val alphaIndex = joined.indexOf("Alpha")
        val betaIndex = joined.indexOf("Beta")
        assertTrue("both words should be preserved", alphaIndex >= 0 && betaIndex >= 0)
        assertTrue("reading order should be left to right", alphaIndex < betaIndex)
    }
}

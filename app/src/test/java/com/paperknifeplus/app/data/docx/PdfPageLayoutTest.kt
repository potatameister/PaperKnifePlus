package com.paperknifeplus.app.data.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PdfPageLayoutTest {

    private val pageWidth = 612f
    private val pageHeight = 792f

    private fun word(
        text: String,
        left: Float,
        right: Float,
        baseline: Float,
        fontSize: Float = 11f,
        fontFamily: String = "Calibri",
        charSpacingTwips: Int = 0
    ): PdfWord {
        val run = DocxRun(
            text = text,
            sizePt = fontSize,
            fontFamily = fontFamily,
            charSpacingTwips = charSpacingTwips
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

    private fun flattenBlocks(blocks: List<DocxBlock>): List<DocxBlock> {
        val result = ArrayList<DocxBlock>()
        for (block in blocks) {
            if (block is DocxBlock.Table) {
                for (row in block.rows) {
                    for (cell in row.cells) {
                        result.addAll(flattenBlocks(cell.blocks))
                    }
                }
            } else {
                result.add(block)
            }
        }
        return result
    }

    private fun firstTable(blocks: List<DocxBlock>): DocxBlock.Table {
        val table = blocks.filterIsInstance<DocxBlock.Table>().firstOrNull()
        assertTrue("expected table block", table != null)
        return table!!
    }

    private fun tableColumnText(table: DocxBlock.Table, column: Int): String {
        val cell = table.rows.first().cells[column]
        return cell.blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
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

    @Test
    fun placesFigureBetweenTextBlocksSingleColumn() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = 100000L,
            heightEmu = 80000L
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 190f, right = 400f, bottom = 250f),
            image = image
        )
        val words = listOf(
            word("Above one", 50f, 290f, 100f),
            word("Above two", 50f, 290f, 150f),
            word("Below", 50f, 290f, 300f)
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight
        )

        val imageIndex = blocks.indexOfFirst { it is DocxBlock.Image }
        assertTrue("expected exactly one image block", imageIndex >= 0)
        assertTrue(
            "expected exactly one image block",
            blocks.count { it is DocxBlock.Image } == 1
        )
        assertTrue(
            "expected leading paragraph above figure",
            blocks.first() is DocxBlock.Paragraph
        )
        assertTrue(
            "expected trailing paragraph below figure",
            blocks.last() is DocxBlock.Paragraph
        )

        val aboveText = blocks.subList(0, imageIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        val belowText = blocks.subList(imageIndex + 1, blocks.size)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        assertTrue("above text should precede figure", aboveText.contains("Above one"))
        assertTrue("above text should contain second line", aboveText.contains("Above two"))
        assertFalse("above text should not contain below text", aboveText.contains("Below"))
        assertTrue("below text should follow figure", belowText.contains("Below"))
        assertFalse("below text should not contain above text", belowText.contains("Above"))

        val imageBlock = blocks[imageIndex] as DocxBlock.Image
        assertTrue(
            "figure image bytes should be preserved",
            imageBlock.image.bytes === image.bytes
        )
        assertEquals(image.widthEmu, imageBlock.image.widthEmu)
        assertEquals(image.heightEmu, imageBlock.image.heightEmu)
        assertEquals(image.extension, imageBlock.image.extension)
    }

    @Test
    fun placesFigureInRightColumnOrder() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = 100000L,
            heightEmu = 80000L
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 330f, top = 140f, right = 550f, bottom = 220f),
            image = image
        )
        val words = mutableListOf<PdfWord>()
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        for (index in leftLabels.indices) {
            words.add(word(leftLabels[index], 50f, 290f, 100f + index * 12f))
        }
        val rightAbove = listOf("Right above one", "Right above two")
        for (index in rightAbove.indices) {
            words.add(word(rightAbove[index], 322f, 562f, 100f + index * 12f))
        }
        val rightBelow = listOf("Right below one", "Right below two")
        for (index in rightBelow.indices) {
            words.add(word(rightBelow[index], 322f, 562f, 240f + index * 12f))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight
        )

        val imageIndex = blocks.indexOfFirst { it is DocxBlock.Image }
        assertTrue("expected image block", imageIndex >= 0)
        assertTrue(
            "expected exactly one image block",
            blocks.count { it is DocxBlock.Image } == 1
        )

        fun firstParagraphIndexContaining(text: String): Int {
            return blocks.indexOfFirst { block ->
                block is DocxBlock.Paragraph && paragraphText(block.paragraph).contains(text)
            }
        }

        val leftIndex = firstParagraphIndexContaining("Left")
        val rightAboveIndex = firstParagraphIndexContaining("Right above")
        val rightBelowIndex = firstParagraphIndexContaining("Right below")
        assertTrue("left column text missing", leftIndex >= 0)
        assertTrue("right column text above figure missing", rightAboveIndex >= 0)
        assertTrue("right column text below figure missing", rightBelowIndex >= 0)
        assertTrue("left column should precede right column", leftIndex < rightAboveIndex)
        assertTrue(
            "right column text above figure should precede image",
            rightAboveIndex < imageIndex
        )
        assertTrue("image should follow left column", leftIndex < imageIndex)
        assertTrue(
            "right column text below figure should follow image",
            imageIndex < rightBelowIndex
        )
        val imageBlock = blocks[imageIndex] as DocxBlock.Image
        assertTrue(
            "figure image bytes should be preserved",
            imageBlock.image.bytes === image.bytes
        )
        assertEquals(image.widthEmu, imageBlock.image.widthEmu)
        assertEquals(image.heightEmu, imageBlock.image.heightEmu)
        assertEquals(image.extension, imageBlock.image.extension)
    }

    @Test
    fun monospaceCodeRowsStayOneBlockWithLineBreaks() {
        val words = listOf(
            word("1", 50f, 55.4f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word("for", 75f, 91f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word("2", 50f, 55.4f, 110f, fontSize = 9f, fontFamily = "Courier New"),
            word("x++;", 75f, 96f, 110f, fontSize = 9f, fontFamily = "Courier New")
        )

        val blocks = PdfPageLayout.buildBlocks(words, emptyList(), pageWidth, pageHeight)
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertEquals("code rows should stay one paragraph", 1, paragraphs.size)

        val paragraph = paragraphs[0]
        val text = paragraphText(paragraph)
        assertTrue("row separator newline missing", text.contains("\n"))
        assertTrue("line number 1 missing", text.contains("1"))
        assertTrue("keyword for missing", text.contains("for"))
        assertTrue("line number 2 missing", text.contains("2"))
        assertTrue("statement x++; missing", text.contains("x++;"))
        val oneIndex = text.indexOf('1')
        val forIndex = text.indexOf("for")
        val twoIndex = text.indexOf('2')
        val stmtIndex = text.indexOf("x++;")
        assertTrue("first row order wrong", oneIndex in 0 until forIndex)
        assertTrue("rows should stay in order", forIndex < twoIndex && twoIndex < stmtIndex)
        assertTrue(
            "runs should keep monospace font",
            paragraph.runs.filter { it.text.isNotBlank() }
                .all { it.fontFamily == "Courier New" }
        )
        assertEquals(DocxAlignment.LEFT, paragraph.alignment)
        assertTrue("line spacing should be set", paragraph.lineSpacingTwips > 0)
    }

    @Test
    fun monospaceSpacesUseMeasuredCharWidth() {
        val words = listOf(
            word("a", 50f, 54.71f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word("b", 78.26f, 82.97f, 100f, fontSize = 9f, fontFamily = "Courier New")
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one monospace paragraph", 1, paragraphs.size)
        assertEquals("a     b", paragraphText(paragraphs[0]))
    }

    @Test
    fun mixedMonoPunctuationListStaysMonospaceLayout() {
        val words = listOf(
            word("raytrace", 66.95f, 104.6f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 104.6f, 106.8f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("access-binary-trees", 109.7f, 199.12f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 201.32f, 203.52f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("crypto-md5", 206.42f, 253.48f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 253.48f, 255.68f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("and", 258.58f, 272.7f, 100f, fontSize = 9f, fontFamily = "Times New Roman")
        )

        val blocks = PdfPageLayout.buildBlocks(words, emptyList(), pageWidth, pageHeight)
        val paragraphs = flattenBlocks(blocks).filterIsInstance<DocxBlock.Paragraph>().map { it.paragraph }
        assertEquals("mixed list row should stay one paragraph", 1, paragraphs.size)
        val paragraph = paragraphs[0]
        val runs = paragraph.runs
        val text = paragraphText(paragraph)
        assertTrue("list text missing: $text", text.contains("raytrace"))
        assertTrue("list text missing: $text", text.contains("access-binary-trees"))
        assertTrue("list text missing: $text", text.contains("crypto-md5"))
        assertTrue("list text missing: $text", text.contains("and"))

        val families = runs.filter { it.text.isNotBlank() }.mapNotNull { it.fontFamily }
        assertTrue("mono runs missing: $families", families.contains("Courier New"))
        assertTrue("serif runs missing: $families", families.contains("Times New Roman"))

        val commaRuns = runs.filter { it.text.contains(',') }
        assertTrue("comma runs missing", commaRuns.isNotEmpty())
        assertTrue(
            "commas should stay Times New Roman",
            commaRuns.all { it.fontFamily == "Times New Roman" }
        )

        val spaceRuns = runs.filter { run -> run.text.any { it == ' ' } }
        assertTrue("expected joining spaces", spaceRuns.isNotEmpty())
        assertTrue(
            "spaces around serif commas should be Times New Roman, got " +
                spaceRuns.map { "${it.text}|${it.fontFamily}" },
            spaceRuns.all { it.fontFamily == "Times New Roman" }
        )
        val monoRuns = runs.filter { it.fontFamily == "Courier New" }
        assertTrue(
            "narrow gaps should not add Courier spaces, got " +
                monoRuns.map { "${it.text}|${it.fontFamily}" },
            monoRuns.none { run -> run.text.any { it.isWhitespace() } }
        )
    }

    @Test
    fun mixedMonoRowTightensMonoCharSpacing() {
        val words = listOf(
            word(
                "and,",
                50f,
                72f,
                100f,
                fontSize = 9f,
                fontFamily = "Times New Roman",
                charSpacingTwips = -6
            ),
            word(
                "crypto-sha1",
                75f,
                140f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New",
                charSpacingTwips = -14
            ),
            word(
                ",",
                140f,
                142.2f,
                100f,
                fontSize = 9f,
                fontFamily = "Times New Roman",
                charSpacingTwips = -6
            ),
            word(
                "math-cordic",
                145f,
                200f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New",
                charSpacingTwips = -14
            ),
            word(
                ",",
                200f,
                202.2f,
                100f,
                fontSize = 9f,
                fontFamily = "Times New Roman",
                charSpacingTwips = -6
            )
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one mixed list paragraph", 1, paragraphs.size)
        val runs = paragraphs[0].runs
        val monoRuns = runs.filter { it.fontFamily == "Courier New" && it.text.isNotBlank() }
        assertTrue("mono runs missing: $runs", monoRuns.isNotEmpty())
        assertTrue(
            "mixed row mono char spacing should shrink by 2 twips: " +
                monoRuns.map { "${it.text}:${it.charSpacingTwips}" },
            monoRuns.all { it.charSpacingTwips == -16 }
        )
        val serifTextRuns = runs.filter {
            it.fontFamily == "Times New Roman" && it.text.contains("and")
        }
        assertTrue("serif word run missing: $runs", serifTextRuns.isNotEmpty())
        assertTrue(
            "serif char spacing must stay unchanged: " +
                serifTextRuns.map { "${it.text}:${it.charSpacingTwips}" },
            serifTextRuns.all { it.charSpacingTwips == -6 }
        )
    }

    @Test
    fun pureMonoRowKeepsMonoCharSpacing() {
        val words = listOf(
            word(
                "for",
                50f,
                63f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New",
                charSpacingTwips = -14
            ),
            word(
                "x++;",
                75f,
                94f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New",
                charSpacingTwips = -14
            )
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one monospace paragraph", 1, paragraphs.size)
        val monoRuns = paragraphs[0].runs.filter {
            it.fontFamily == "Courier New" && it.text.isNotBlank()
        }
        assertTrue("mono runs missing: ${paragraphs[0].runs}", monoRuns.isNotEmpty())
        assertTrue(
            "pure mono row char spacing must stay -14: " +
                monoRuns.map { "${it.text}:${it.charSpacingTwips}" },
            monoRuns.all { it.charSpacingTwips == -14 }
        )
        assertEquals(
            "same-style mono runs should still merge",
            1,
            monoRuns.size
        )
    }

    @Test
    fun characterWeightedMonospaceMajorityRoutesListRowToMono() {
        val words = listOf(
            word("abcd", 50f, 68.8f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 68.8f, 70.8f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("efgh", 73.7f, 92.5f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 92.5f, 94.5f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("ijkl", 97.4f, 116.2f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word(",", 116.2f, 118.2f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("x", 121.1f, 125.0f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("y", 133.5f, 138.0f, 100f, fontSize = 9f, fontFamily = "Times New Roman")
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one list paragraph", 1, paragraphs.size)
        assertEquals("abcd, efgh, ijkl, x  y", paragraphText(paragraphs[0]))
    }

    @Test
    fun longSerifWordWithShortMonoWordStaysNonMono() {
        val longSerif = "abcdefghijklmnopqrstuvwxyz0123"
        val words = listOf(
            word(longSerif, 50f, 170f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("for", 178.5f, 192.6f, 100f, fontSize = 9f, fontFamily = "Courier New")
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one paragraph", 1, paragraphs.size)
        assertEquals("$longSerif for", paragraphText(paragraphs[0]))
    }

    @Test
    fun nonMonoRowNarrowGapBeforeMonoWordUsesSerifSpace() {
        val words = listOf(
            word("value", 50f, 78f, 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("for", 80f, 94.1f, 100f, fontSize = 9f, fontFamily = "Courier New"),
            word("loop", 98f, 121f, 100f, fontSize = 9f, fontFamily = "Times New Roman")
        )

        val paragraphs = PdfPageLayout.buildParagraphs(words, emptyList(), pageWidth, pageHeight)
        assertEquals("expected one paragraph", 1, paragraphs.size)
        assertEquals("value for loop", paragraphText(paragraphs[0]))
        val runs = paragraphs[0].runs
        assertTrue("mono word run missing", runs.any {
            it.text == "for" && it.fontFamily == "Courier New"
        })
        val space = runs.firstOrNull { it.text.contains(" ") && it.fontFamily == "Times New Roman" }
        assertTrue("serif narrow space run missing: $runs", space != null)
        assertEquals("Times New Roman", space!!.fontFamily)
        assertEquals(
            PdfFontStyle.characterSpacingTwips("Times New Roman"),
            space.charSpacingTwips
        )
    }

    @Test
    fun twoColumnMonospaceRowsStaySeparate() {
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 100f + index * 10f
            words.add(
                word("L$index()", 50f, 290f, baseline, fontSize = 9f, fontFamily = "Courier New")
            )
            words.add(
                word("R$index()", 322f, 562f, baseline, fontSize = 9f, fontFamily = "Courier New")
            )
        }

        val blocks = PdfPageLayout.buildBlocks(words, emptyList(), pageWidth, pageHeight)
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertEquals("expected left and right column paragraphs", 2, paragraphs.size)

        val leftText = paragraphText(paragraphs[0])
        val rightText = paragraphText(paragraphs[1])
        for (index in 0 until 4) {
            assertTrue("left column line L$index missing", leftText.contains("L$index"))
            assertTrue("right column line R$index missing", rightText.contains("R$index"))
        }
        assertTrue("left column lines should be newline separated", leftText.contains("\n"))
        assertTrue("right column lines should be newline separated", rightText.contains("\n"))
        assertFalse(
            "no paragraph should mix left and right columns",
            paragraphs.any { paragraph ->
                val text = paragraphText(paragraph)
                text.contains("L0") && text.contains("R0")
            }
        )
        assertTrue(
            "left column lines should stay in order",
            leftText.indexOf("L0") < leftText.indexOf("L1") &&
                leftText.indexOf("L1") < leftText.indexOf("L2") &&
                leftText.indexOf("L2") < leftText.indexOf("L3")
        )
        assertTrue(
            "right column lines should stay in order",
            rightText.indexOf("R0") < rightText.indexOf("R1") &&
                rightText.indexOf("R1") < rightText.indexOf("R2") &&
                rightText.indexOf("R2") < rightText.indexOf("R3")
        )
    }

    @Test
    fun placesHorizontalRuleBetweenParagraphsSingleColumn() {
        val words = listOf(
            word("Above text", 100f, 300f, 80f),
            word("Below text", 100f, 300f, 310f)
        )
        val ruleBox = PdfRuleBox(
            rect = PdfRectBox(left = 100f, top = 190f, right = 500f, bottom = 192f),
            thicknessPt = 0.7f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(ruleBox)
        )

        assertEquals(3, blocks.size)
        val above = blocks[0]
        assertTrue("expected paragraph above rule", above is DocxBlock.Paragraph)
        assertTrue(
            "above paragraph should contain above text",
            paragraphText((above as DocxBlock.Paragraph).paragraph).contains("Above text")
        )
        val ruleBlock = blocks[1]
        assertTrue("expected rule block in the middle", ruleBlock is DocxBlock.Rule)
        val rule = ruleBlock as DocxBlock.Rule
        assertTrue("rule thickness should be preserved", kotlin.math.abs(rule.thicknessPt - 0.7f) <= 0.001f)
        assertEquals(0, rule.indentLeftTwips)
        assertEquals(-4000, rule.indentRightTwips)
        assertFalse("non-table rule should not be compact", rule.compact)
        val below = blocks[2]
        assertTrue("expected paragraph below rule", below is DocxBlock.Paragraph)
        assertTrue(
            "below paragraph should contain below text",
            paragraphText((below as DocxBlock.Paragraph).paragraph).contains("Below text")
        )
    }

    @Test
    fun placesRuleInsideRightColumnOrder() {
        val words = mutableListOf<PdfWord>()
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        for (index in leftLabels.indices) {
            words.add(word(leftLabels[index], 50f, 290f, 100f + index * 12f))
        }
        val rightAbove = listOf("Right above one", "Right above two")
        for (index in rightAbove.indices) {
            words.add(word(rightAbove[index], 322f, 562f, 100f + index * 12f))
        }
        val rightBelow = listOf("Right below one", "Right below two")
        for (index in rightBelow.indices) {
            words.add(word(rightBelow[index], 322f, 562f, 240f + index * 12f))
        }
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 322f, top = 200f, right = 560f, bottom = 202f),
            thicknessPt = 0.8f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(rule)
        )

        fun firstParagraphIndexContaining(text: String): Int {
            return blocks.indexOfFirst { block ->
                block is DocxBlock.Paragraph && paragraphText(block.paragraph).contains(text)
            }
        }

        val ruleIndex = blocks.indexOfFirst { it is DocxBlock.Rule }
        assertTrue("expected rule block", ruleIndex >= 0)
        assertTrue("expected exactly one rule block", blocks.count { it is DocxBlock.Rule } == 1)
        val leftIndex = firstParagraphIndexContaining("Left")
        val rightAboveIndex = firstParagraphIndexContaining("Right above")
        val rightBelowIndex = firstParagraphIndexContaining("Right below")
        assertTrue("left column text missing", leftIndex >= 0)
        assertTrue("right column text above rule missing", rightAboveIndex >= 0)
        assertTrue("right column text below rule missing", rightBelowIndex >= 0)
        assertTrue("left column should precede rule", leftIndex < ruleIndex)
        assertTrue("right above text should precede rule", rightAboveIndex < ruleIndex)
        assertTrue("rule should precede right below text", ruleIndex < rightBelowIndex)
    }

    @Test
    fun preserveColumnsTwoColumnPage() {
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 100f + index * 12f
            words.add(word(leftLabels[index], 50f, 290f, baseline))
            words.add(word(rightLabels[index], 322f, 560f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertTrue("expected one table block", blocks.size == 1)
        val table = blocks.first() as DocxBlock.Table
        assertEquals("expected one table row", 1, table.rows.size)
        val cells = table.rows[0].cells
        assertEquals("expected left/gutter/right cells", 3, cells.size)
        assertEquals(3, table.columnWidthsTwips.size)
        assertTrue("column widths should be positive", table.columnWidthsTwips.all { it > 0 })
        assertEquals(table.columnWidthsTwips[0], table.columnWidthsTwips[2])
        val contentWidthTwips = ((560f - 50f) * 20f).toInt()
        assertTrue(
            "grid widths should span the content width: ${table.columnWidthsTwips}",
            kotlin.math.abs(table.columnWidthsTwips.sum() - contentWidthTwips) <= 2
        )
        assertEquals(table.columnWidthsTwips[0], cells[0].widthTwips)
        assertEquals(table.columnWidthsTwips[1], cells[1].widthTwips)
        assertEquals(table.columnWidthsTwips[2], cells[2].widthTwips)
        assertTrue("gutter cell should be empty", cells[1].blocks.isEmpty())
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )

        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        assertTrue("left column text missing", leftText.contains("Left one"))
        assertTrue("left column text missing", leftText.contains("Left four"))
        assertFalse("right column text leaked into left cell", leftText.contains("Right"))
        assertTrue("right column text missing", rightText.contains("Right one"))
        assertTrue("right column text missing", rightText.contains("Right four"))
        assertFalse("left column text leaked into right cell", rightText.contains("Left"))

        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertFalse(
            "no paragraph should mix left and right columns",
            paragraphs.any { paragraph ->
                val text = paragraphText(paragraph)
                text.contains("Left") && text.contains("Right")
            }
        )

    }
    @Test
    fun preserveColumnsSpanningTitle() {
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        val words = mutableListOf<PdfWord>()
        words.add(word("Document Title", 150f, 460f, 60f, fontSize = 18f))
        for (index in 0 until 4) {
            val baseline = 120f + index * 12f
            words.add(word(leftLabels[index], 50f, 290f, baseline))
            words.add(word(rightLabels[index], 322f, 560f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertTrue("expected title and table blocks", blocks.size >= 2)
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val titleIndex = blocks.indexOfFirst {
            it is DocxBlock.Paragraph &&
                paragraphText(it.paragraph).contains("Document Title")
        }
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("title paragraph missing", titleIndex >= 0)
        assertTrue("table block missing", tableIndex >= 0)
        assertTrue("title should precede table", titleIndex < tableIndex)
        val table = blocks[tableIndex] as DocxBlock.Table
        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        assertTrue("left column text missing", leftText.contains("Left one"))
        assertFalse("right column should not precede break", leftText.contains("Right"))
        assertTrue("right column text missing", rightText.contains("Right one"))
        assertFalse("left column text should not leak right", rightText.contains("Left"))
        assertEquals(1, blocks.count { it is DocxBlock.Table })

    }
    @Test
    fun preserveColumnsFullWidthBlocksAfterColumnsFollowTable() {
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 100f + index * 12f
            words.add(word("Left $index", 50f, 290f, baseline))
            words.add(word("Right $index", 322f, 560f, baseline))
        }
        words.add(word("Bottom full width", 50f, 560f, 220f, fontSize = 11f))

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )

        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        val bottomIndex = blocks.indexOfFirst {
            it is DocxBlock.Paragraph &&
                paragraphText(it.paragraph).contains("Bottom full width")
        }
        assertTrue("table block missing", tableIndex >= 0)
        assertTrue("bottom full-width paragraph missing", bottomIndex >= 0)
        assertTrue("full-width block after columns should follow table", bottomIndex > tableIndex)
        val table = firstTable(blocks)
        assertFalse(
            "full-width block should not be inside column cells",
            tableColumnText(table, 0).contains("Bottom full width") ||
                tableColumnText(table, 2).contains("Bottom full width")
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
    }

    @Test
    fun preserveColumnsSingleColumnPrependsColumnsStart() {
        val words = listOf(
            word("Body one", 100f, 400f, 100f),
            word("Body two", 100f, 400f, 130f)
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )

        val first = blocks.firstOrNull()
        assertTrue(
            "single-column page should start with ColumnsStart",
            first is DocxBlock.ColumnsStart
        )
        assertEquals(1, (first as DocxBlock.ColumnsStart).columns.count)
        assertTrue(first.continuous)
        assertFalse(
            "single-column page should not have a column break",
            blocks.any { it is DocxBlock.ColumnBreak }
        )
        assertFalse(
            "single-column page should not request two columns",
            blocks.any { it is DocxBlock.ColumnsStart && it.columns.count == 2 }
        )
        val text = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        assertTrue("body text missing", text.contains("Body one"))
        assertTrue("second body line missing", text.contains("Body two"))
    }

    @Test
    fun detectsColumnsWithFullWidthSpans() {
        val words = mutableListOf<PdfWord>()
        val fullWidth = listOf(
            "Full width line one",
            "Full width line two",
            "Full width line three"
        )
        for ((index, text) in fullWidth.withIndex()) {
            words.add(word(text, 50f, 550f, 70f + index * 10f))
        }
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(word(leftLabels[index], 50f, 290f, baseline))
            words.add(word(rightLabels[index], 322f, 562f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val spanText = blocks.subList(0, tableIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        for (text in fullWidth) {
            assertTrue("span paragraph missing: $text", spanText.contains(text))
        }
        assertFalse("left column text leaked into span", spanText.contains("Left one"))

        val table = blocks[tableIndex] as DocxBlock.Table
        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        assertTrue("left column text missing", leftText.contains("Left one"))
        assertTrue("left column text missing", leftText.contains("Left four"))
        assertTrue("right column text missing", rightText.contains("Right one"))
        assertTrue("right column text missing", rightText.contains("Right four"))
        assertFalse("left column should not contain right text", leftText.contains("Right"))
        assertFalse("right column should not contain left text", rightText.contains("Left"))

        val allJoined = allText(
            flattenBlocks(blocks)
                .filterIsInstance<DocxBlock.Paragraph>()
                .map { it.paragraph }
        )
        for (text in fullWidth + leftLabels + rightLabels) {
            assertTrue("missing text: $text", allJoined.contains(text))
        }
    }

    @Test
    fun mixedBaselineColumnsKeepCodeLineNumbersIntact() {
        val words = mutableListOf<PdfWord>()
        val leftLabels = listOf(
            "Left body one",
            "Left body two",
            "Left body three",
            "Left body four"
        )
        val leftBaselines = listOf(79.97f, 89.93f, 99.89f, 109.85f)
        for (index in leftLabels.indices) {
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    leftBaselines[index],
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        fun codeWord(text: String, left: Float, right: Float, baseline: Float): PdfWord {
            return word(
                text,
                left,
                right,
                baseline,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        }

        val codeBaselines = listOf(78.23f, 88.19f, 98.15f, 108.11f)
        words.add(codeWord("1", 317f, 322.4f, codeBaselines[0]))
        words.add(codeWord("for", 326f, 342.2f, codeBaselines[0]))
        words.add(codeWord("2", 317f, 322.4f, codeBaselines[1]))
        words.add(codeWord("if", 335f, 345.8f, codeBaselines[1]))
        words.add(codeWord("3", 317f, 322.4f, codeBaselines[2]))
        words.add(codeWord("continue;", 345f, 562f, codeBaselines[2]))
        words.add(codeWord("4", 317f, 322.4f, codeBaselines[3]))
        words.add(codeWord("for", 336f, 352.2f, codeBaselines[3]))

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }

        val leftParagraph = paragraphs.firstOrNull {
            paragraphText(it).contains("Left body one")
        }
        val codeParagraph = paragraphs.firstOrNull {
            paragraphText(it).contains("continue;")
        }
        assertTrue("left column paragraph missing", leftParagraph != null)
        assertTrue("code paragraph missing", codeParagraph != null)

        val leftText = paragraphText(leftParagraph!!)
        for (label in leftLabels) {
            assertTrue("left line missing: $label", leftText.contains(label))
        }
        assertFalse("left paragraph should not contain code", leftText.contains("for"))
        assertFalse("left paragraph should not contain code", leftText.contains("continue;"))

        val codeText = paragraphText(codeParagraph!!)
        assertTrue("code lines should be newline separated", codeText.contains("\n"))
        val codeLines = codeText.split("\n")
        assertEquals("expected four code rows", 4, codeLines.size)
        assertTrue(
            "line 1 wrong: ${codeLines[0]}",
            Regex("""^1\s+for$""").matches(codeLines[0])
        )
        assertTrue(
            "line 2 wrong: ${codeLines[1]}",
            Regex("""^2\s+if$""").matches(codeLines[1])
        )
        assertTrue(
            "line 3 wrong: ${codeLines[2]}",
            Regex("""^3\s+continue;$""").matches(codeLines[2])
        )
        assertTrue(
            "line 4 wrong: ${codeLines[3]}",
            Regex("""^4\s+for$""").matches(codeLines[3])
        )
        assertFalse(
            "line numbers should not become standalone paragraphs",
            paragraphs.any { paragraphText(it).trim() == "2" || paragraphText(it).trim() == "3" }
        )
        assertFalse("code should not mix left column text", codeText.contains("Left body"))
    }

    @Test
    fun fullWidthCodeAboveTwoColumnBodyStaysSpan() {
        val words = mutableListOf<PdfWord>()
        val codeLines = listOf(
            Triple("alpha", "beta", 80f),
            Triple("gamma", "delta", 90f),
            Triple("epsilon", "zeta", 100f)
        )
        for ((firstWord, secondWord, baseline) in codeLines) {
            words.add(
                word(
                    firstWord,
                    54f,
                    280f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Courier New"
                )
            )
            words.add(
                word(
                    secondWord,
                    284.7f,
                    400f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Courier New"
                )
            )
        }
        words.add(
            word(
                "Figure 1. Full width caption",
                54f,
                556f,
                120f,
                fontSize = 9f,
                fontFamily = "Times New Roman"
            )
        )
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
            words.add(
                word(
                    rightLabels[index],
                    317f,
                    556f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val table = blocks[tableIndex] as DocxBlock.Table
        assertTrue(
            "gutter should come from in-band body segments: ${table.columnWidthsTwips[1]}",
            table.columnWidthsTwips[1] >= 430
        )

        val spanText = blocks.subList(0, tableIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        for (text in listOf("alpha", "beta", "gamma", "delta", "epsilon", "zeta")) {
            assertTrue("code text missing from span: $text", spanText.contains(text))
        }
        assertTrue(
            "caption text missing from span",
            spanText.contains("Figure 1. Full width caption")
        )
        assertFalse("body text should not be in span", spanText.contains("Left one"))

        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        assertTrue("left column text missing", leftText.contains("Left one"))
        assertTrue("left column text missing", leftText.contains("Left four"))
        assertTrue("right column text missing", rightText.contains("Right one"))
        assertTrue("right column text missing", rightText.contains("Right four"))
        assertFalse("left column should not contain right text", leftText.contains("Right"))
        assertFalse("right column should not contain left text", rightText.contains("Left"))

        val allParagraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertFalse(
            "code text should not be mixed with body paragraphs",
            allParagraphs.any { paragraph ->
                val text = paragraphText(paragraph)
                text.contains("alpha") &&
                    (text.contains("Left one") || text.contains("Right one"))
            }
        )

    }
    @Test
    fun figureCaptionInPreservedColumnSetsKeepNextAndScalesImage() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (247.2f * 12700f).toLong(),
            heightEmu = (100f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 330f, top = 140f, right = 540f, bottom = 210f),
            image = image
        )
        val words = mutableListOf<PdfWord>()
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        for (index in leftLabels.indices) {
            words.add(word(leftLabels[index], 54f, 293.1f, 100f + index * 12f))
        }
        val rightAbove = listOf("Right above one", "Right above two")
        for (index in rightAbove.indices) {
            words.add(word(rightAbove[index], 317f, 556f, 100f + index * 12f))
        }
        words.add(word("Figure 1. demo caption", 317f, 556f, 230f))

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        val images = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>()
        assertEquals("expected one image block", 1, images.size)
        val imageBlock = images.single()
        assertTrue("figure image should keep with caption", imageBlock.image.keepNext)
        assertTrue(
            "image width should be capped to column width: ${imageBlock.image.widthEmu}",
            imageBlock.image.widthEmu <= (239.1f * 12700f).toLong() + 2
        )
        assertTrue(
            "image height should scale with width",
            imageBlock.image.heightEmu < image.heightEmu
        )
        val caption = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Figure 1.") }
        assertTrue("caption paragraph missing", caption != null)
        assertTrue("caption should keep lines", caption!!.keepLines)
    }

    @Test
    fun unevenColumnTailsAndFigureStayInColumns() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (210f * 12700f).toLong(),
            heightEmu = (60f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 330f, top = 160f, right = 540f, bottom = 220f),
            image = image
        )
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 70f + index * 10f
            words.add(word("Left top $index", 54f, 293f, baseline))
            words.add(word("Right top $index", 317f, 556f, baseline))
        }
        val leftTail = listOf(
            "Left tail one",
            "Left tail two",
            "Left tail three",
            "Left tail four"
        )
        for ((index, text) in leftTail.withIndex()) {
            words.add(word(text, 54f, 293f, 110f + index * 10f))
        }
        val rightTail = listOf("Right tail one", "Right tail two")
        for ((index, text) in rightTail.withIndex()) {
            words.add(word(text, 317f, 556f, 110f + index * 10f))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val table = firstTable(blocks)
        assertEquals("expected one table row", 1, table.rows.size)
        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        for (text in listOf("Left top 0", "Left tail one", "Left tail four")) {
            assertTrue("left tail missing: $text", leftText.contains(text))
        }
        assertFalse("right column text leaked into left cell", leftText.contains("Right"))
        for (text in listOf("Right top 0", "Right tail one", "Right tail two")) {
            assertTrue("right tail missing: $text", rightText.contains(text))
        }
        assertFalse("left column text leaked into right cell", rightText.contains("Left"))

        val images = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>()
        assertEquals("expected one image block", 1, images.size)
        assertTrue(
            "figure should stay in the right column cell",
            flattenBlocks(table.rows[0].cells[2].blocks)
                .any { it is DocxBlock.Image }
        )

    }
    @Test
    fun shortFullWidthLineNearSpanningCodeStaysSpan() {
        val words = mutableListOf<PdfWord>()
        words.add(
            word(
                "shortCode()",
                54f,
                280f,
                90f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        words.add(
            word(
                "longCodeLineThatCrossesSplit()",
                54f,
                400f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(word(leftLabels[index], 54f, 293f, baseline))
            words.add(word(rightLabels[index], 317f, 556f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val spanText = blocks.subList(0, tableIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        assertTrue(
            "long code line missing from span",
            spanText.contains("longCodeLineThatCrossesSplit()")
        )
        assertTrue(
            "short code line near spanning code should stay in span",
            spanText.contains("shortCode()")
        )
        assertFalse("body text should not be in span", spanText.contains("Left one"))

        val table = blocks[tableIndex] as DocxBlock.Table
        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        assertFalse("short code line should not be in left column", leftText.contains("shortCode()"))
        assertFalse(
            "long code line should not be in left column",
            leftText.contains("longCodeLineThatCrossesSplit()")
        )
        assertTrue("left column text missing", leftText.contains("Left one"))
        assertTrue("left column text missing", leftText.contains("Left four"))
        assertTrue("right column text missing", rightText.contains("Right one"))
        assertTrue("right column text missing", rightText.contains("Right four"))

    }
    @Test
    fun narrowFigureImageIsNotScaled() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (100f * 12700f).toLong(),
            heightEmu = (50f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 120f, right = 250f, bottom = 200f),
            image = image
        )
        val words = listOf(
            word("Above one", 50f, 290f, 100f),
            word("Above two", 50f, 290f, 112f),
            word("Below one", 50f, 290f, 250f)
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight
        )
        val imageBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>().single()
        assertEquals(image.widthEmu, imageBlock.image.widthEmu)
        assertEquals(image.heightEmu, imageBlock.image.heightEmu)
        assertFalse("non-caption figure should not set keepNext", imageBlock.image.keepNext)
    }

    @Test
    fun preservesGapAroundRulesAndImages() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (200f * 12700f).toLong(),
            heightEmu = (189.6f * 12700f).toLong()
        )
        val words = mutableListOf<PdfWord>()
        val codeBaselines = listOf(84f, 98f, 112f, 128f)
        for ((index, baseline) in codeBaselines.withIndex()) {
            words.add(
                word(
                    "code line ${index + 1}",
                    100f,
                    300f,
                    baseline,
                    fontSize = 10f,
                    fontFamily = "Courier New"
                )
            )
        }
        val captionOneBaselines = listOf(153.8f, 167.8f)
        for ((index, baseline) in captionOneBaselines.withIndex()) {
            words.add(
                word(
                    "Caption one row ${index + 1}",
                    100f,
                    300f,
                    baseline,
                    fontSize = 10f
                )
            )
        }
        words.add(
            word(
                "Caption two after rule",
                100f,
                300f,
                401.5f,
                fontSize = 10f
            )
        )
        val ruleOne = PdfRuleBox(
            rect = PdfRectBox(left = 100f, top = 138.8f, right = 300f, bottom = 140f),
            thicknessPt = 0.8f
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 186.4f, right = 300f, bottom = 376f),
            image = image
        )
        val ruleTwo = PdfRuleBox(
            rect = PdfRectBox(left = 100f, top = 386.8f, right = 300f, bottom = 388f),
            thicknessPt = 0.8f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            listOf(figure),
            pageWidth,
            pageHeight,
            rules = listOf(ruleOne, ruleTwo)
        )

        val rules = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>()
        val images = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>()
        assertEquals("expected two rule blocks", 2, rules.size)
        assertEquals("expected one image block", 1, images.size)
        assertTrue(
            "first rule spacing out of range: ${rules[0].spaceBeforeTwips}",
            kotlin.math.abs(rules[0].spaceBeforeTwips - 153) <= 6
        )
        assertTrue(
            "second rule spacing out of range: ${rules[1].spaceBeforeTwips}",
            kotlin.math.abs(rules[1].spaceBeforeTwips - 166) <= 6
        )
        assertTrue(
            "image spacing out of range: ${images[0].image.spaceBeforeTwips}",
            kotlin.math.abs(images[0].image.spaceBeforeTwips - 309) <= 6
        )

        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val captionOne = paragraphs.firstOrNull { paragraphText(it).contains("Caption one") }
        val captionTwo = paragraphs.firstOrNull { paragraphText(it).contains("Caption two") }
        assertTrue("caption one paragraph missing", captionOne != null)
        assertTrue("caption two paragraph missing", captionTwo != null)
        assertTrue(
            "caption one spacing out of range: ${captionOne!!.spaceBeforeTwips}",
            kotlin.math.abs(captionOne.spaceBeforeTwips - 59) <= 6
        )
        assertTrue(
            "caption two spacing out of range: ${captionTwo!!.spaceBeforeTwips}",
            kotlin.math.abs(captionTwo.spaceBeforeTwips - 98) <= 6
        )

        fun paragraphIndex(text: String): Int {
            return blocks.indexOfFirst { block ->
                block is DocxBlock.Paragraph && paragraphText(block.paragraph).contains(text)
            }
        }

        val codeIndex = paragraphIndex("code line 1")
        val captionOneIndex = paragraphIndex("Caption one")
        val captionTwoIndex = paragraphIndex("Caption two")
        val ruleIndices = blocks.indices.filter { blocks[it] is DocxBlock.Rule }
        val imageIndex = blocks.indexOfFirst { it is DocxBlock.Image }
        assertTrue("code paragraph missing", codeIndex >= 0)
        assertTrue("caption one missing", captionOneIndex >= 0)
        assertTrue("caption two missing", captionTwoIndex >= 0)
        assertTrue("image missing", imageIndex >= 0)
        assertTrue(
            "block order should be monotonic: $codeIndex, $ruleIndices, $captionOneIndex, " +
                "$imageIndex, $captionTwoIndex",
            codeIndex < ruleIndices[0] &&
                ruleIndices[0] < captionOneIndex &&
                captionOneIndex < imageIndex &&
                imageIndex < ruleIndices[1] &&
                ruleIndices[1] < captionTwoIndex
        )
    }

    @Test
    fun doesNotOverapplyGapBetweenSpanAndColumns() {
        val words = mutableListOf<PdfWord>()
        words.add(word("Document Title", 150f, 460f, 60f, fontSize = 18f))
        words.add(word("Author Name", 100f, 500f, 90f, fontSize = 11f))
        words.add(word("author@example.com", 100f, 500f, 120f, fontSize = 9f))
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 186f + index * 10f
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    baseline,
                    fontSize = 11f,
                    fontFamily = "Times New Roman"
                )
            )
            words.add(
                word(
                    rightLabels[index],
                    317f,
                    556f,
                    baseline,
                    fontSize = 11f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val titleParagraph = paragraphs.firstOrNull { paragraphText(it).contains("Document Title") }
        val authorParagraph = paragraphs.firstOrNull { paragraphText(it).contains("Author Name") }
        assertTrue("title paragraph missing", titleParagraph != null)
        assertTrue("author paragraph missing", authorParagraph != null)
        assertEquals("title should not receive column gap", 0, titleParagraph!!.spaceBeforeTwips)
        assertEquals("author should not receive column gap", 0, authorParagraph!!.spaceBeforeTwips)

        val table = blocks[tableIndex] as DocxBlock.Table
        val leftFirstParagraph = table.rows[0].cells[0].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Left one") }
        val rightFirstParagraph = table.rows[0].cells[2].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Right one") }
        assertTrue("left column first paragraph missing", leftFirstParagraph != null)
        assertTrue("right column first paragraph missing", rightFirstParagraph != null)
        assertTrue(
            "left column cross-group gap should be restored and bounded: " +
                "${leftFirstParagraph!!.spaceBeforeTwips}",
            leftFirstParagraph.spaceBeforeTwips in 1..1440
        )
        assertEquals(
            "right column should start at column top with no leading space: " +
                "${rightFirstParagraph!!.spaceBeforeTwips}",
            0,
            rightFirstParagraph.spaceBeforeTwips
        )

    }
    @Test
    fun preserveColumnsCapsRightColumnLeadingSpace() {
        val words = mutableListOf<PdfWord>()
        words.add(word("Document Title", 150f, 460f, 60f, fontSize = 18f))
        words.add(word("Author Name", 100f, 500f, 90f, fontSize = 11f))
        words.add(word("author@example.com", 100f, 500f, 120f, fontSize = 9f))
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 186f + index * 10f
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    baseline,
                    fontSize = 11f,
                    fontFamily = "Times New Roman"
                )
            )
            words.add(
                word(
                    rightLabels[index],
                    317f,
                    556f,
                    baseline,
                    fontSize = 11f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val table = firstTable(blocks)
        val leftFirstParagraph = table.rows[0].cells[0].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Left one") }
        val rightPanel = table.rows[0].cells[2].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val rightFirstParagraph = rightPanel
            .firstOrNull { paragraphText(it).contains("Right one") }
        assertTrue("left column first paragraph missing", leftFirstParagraph != null)
        assertTrue("right column first paragraph missing", rightFirstParagraph != null)
        assertTrue(
            "left column leading gap should remain large: " +
                "${leftFirstParagraph!!.spaceBeforeTwips}",
            leftFirstParagraph.spaceBeforeTwips > 500
        )
        assertEquals(
            "right column leading gap should be zero: " +
                "${rightFirstParagraph!!.spaceBeforeTwips}",
            0,
            rightFirstParagraph.spaceBeforeTwips
        )
        val rightText = rightPanel.joinToString("\n") { paragraphText(it) }
        var previousIndex = -1
        for (label in rightLabels) {
            val index = rightText.indexOf(label)
            assertTrue("right column text missing: $label", index >= 0)
            assertTrue("right column text out of order: $label", index > previousIndex)
            previousIndex = index
        }
        val leftText = tableColumnText(table, 0)
        assertFalse("right column text leaked into left cell", leftText.contains("Right"))
        assertFalse("left column text leaked into right cell", rightText.contains("Left"))

    }
    @Test
    fun pageLevelPitchFallbackAppliesToTableRows() {
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val baseline = 100f + index * 12.85f
            words.add(
                word(
                    "${index + 1}  Table row number $index",
                    72f,
                    260f,
                    baseline,
                    fontSize = 11f,
                    fontFamily = "Times New Roman"
                )
            )
        }
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        assertTrue(paragraphs.isNotEmpty())
        assertEquals(257, paragraphs[0].lineSpacingTwips)
    }

    @Test
    fun smallTableGapSplitsCellsIntoTabbedRow() {
        val words = listOf(
            word("Tag", 54f, 80f, 100f, fontSize = 9f),
            word("Value", 92.5f, 150f, 100f, fontSize = 9f)
        )

        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )

        assertEquals(1, paragraphs.size)
        assertEquals("Tag\tValue", paragraphText(paragraphs[0]))
        assertTrue(
            "table split should define a tab stop",
            paragraphs[0].tabStopsTwips.isNotEmpty()
        )
    }

    @Test
    fun monospaceCodeAboveTwoColumnBodyStillDetectsSplit() {
        val words = mutableListOf<PdfWord>()
        val codeWords = (0 until 12).map { "codeRow$it" }
        val commentWords = (0 until 12).map { "commentRow$it" }
        for (index in 0 until 12) {
            val baseline = 50f + index * 10f
            words.add(
                word(
                    codeWords[index],
                    54f,
                    130f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Courier New"
                )
            )
            words.add(
                word(
                    commentWords[index],
                    170f,
                    460f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Courier New"
                )
            )
        }
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
            words.add(
                word(
                    rightLabels[index],
                    317f,
                    556f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val table = blocks[tableIndex] as DocxBlock.Table
        assertTrue(
            "gutter should come from in-band body segments: ${table.columnWidthsTwips[1]}",
            table.columnWidthsTwips[1] >= 420
        )

        val spanText = blocks.subList(0, tableIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        for (text in codeWords + commentWords) {
            assertTrue("top code/comment text missing from span: $text", spanText.contains(text))
        }
        assertFalse("body text should not be in span", spanText.contains("Left one"))
        assertFalse("body text should not be in span", spanText.contains("Right one"))

        val leftText = tableColumnText(table, 0)
        val rightText = tableColumnText(table, 2)
        var previousLeftIndex = -1
        for (text in leftLabels) {
            val index = leftText.indexOf(text)
            assertTrue("left column text missing: $text", index >= 0)
            assertTrue("left column text out of order: $text", index > previousLeftIndex)
            previousLeftIndex = index
        }
        var previousRightIndex = -1
        for (text in rightLabels) {
            val index = rightText.indexOf(text)
            assertTrue("right column text missing: $text", index >= 0)
            assertTrue("right column text out of order: $text", index > previousRightIndex)
            previousRightIndex = index
        }
        assertFalse("left column should not contain right text", leftText.contains("Right"))
        assertFalse("right column should not contain left text", rightText.contains("Left"))

    }
    @Test
    fun transitiveNearSpanningCodeChainStaysSpan() {
        val words = mutableListOf<PdfWord>()
        words.add(
            word(
                "longCodeLineThatCrossesSplit()",
                54f,
                400f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        words.add(
            word(
                "shortMiddleCode()",
                54f,
                280f,
                120f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        words.add(
            word(
                "shortTailCode()",
                54f,
                250f,
                145f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(word(leftLabels[index], 54f, 293f, baseline))
            words.add(word(rightLabels[index], 317f, 556f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val spanText = blocks.subList(0, tableIndex)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        for (text in listOf(
            "longCodeLineThatCrossesSplit()",
            "shortMiddleCode()",
            "shortTailCode()"
        )) {
            assertTrue("code line missing from span: $text", spanText.contains(text))
        }
        assertFalse("body text should not be in span", spanText.contains("Left one"))

    }
    @Test
    fun captionAndMonospaceBoundarySpacingRestored() {
        val words = mutableListOf<PdfWord>()
        words.add(word("Figure 1. Sample", 54f, 200f, 100f, fontSize = 9f, fontFamily = "Times New Roman"))
        words.add(word("primes", 202f, 240f, 100f, fontSize = 9f, fontFamily = "Courier New"))
        words.add(word("caption continues across", 242f, 530f, 100f, fontSize = 9f, fontFamily = "Times New Roman"))
        words.add(word("mov edx, ebx // code line", 54f, 400f, 130f, fontSize = 9f, fontFamily = "Courier New"))
        words.add(word("add eax, 1 // next line", 54f, 400f, 160f, fontSize = 9f, fontFamily = "Courier New"))
        words.add(word("Figure 2. Second", 54f, 200f, 190f, fontSize = 9f, fontFamily = "Times New Roman"))
        words.add(word("(*)", 202f, 226f, 190f, fontSize = 9f, fontFamily = "Courier New"))
        words.add(word("caption across columns", 228f, 520f, 190f, fontSize = 9f, fontFamily = "Times New Roman"))
        for (index in 0 until 4) {
            val baseline = 230f + index * 10f
            words.add(word("Left body $index", 54f, 293f, baseline, fontSize = 9f, fontFamily = "Times New Roman"))
            words.add(word("Right body $index", 317f, 556f, baseline, fontSize = 9f, fontFamily = "Times New Roman"))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val captionOne = paragraphs.firstOrNull { paragraphText(it).contains("Figure 1.") }
        val codeOne = paragraphs.firstOrNull { paragraphText(it).contains("mov edx") }
        val codeTwo = paragraphs.firstOrNull { paragraphText(it).contains("add eax") }
        val captionTwo = paragraphs.firstOrNull { paragraphText(it).contains("Figure 2.") }
        val leftBody = paragraphs.firstOrNull { paragraphText(it).contains("Left body 0") }
        assertTrue("caption one missing", captionOne != null)
        assertTrue("code one missing", codeOne != null)
        assertTrue("code two missing", codeTwo != null)
        assertTrue("caption two missing", captionTwo != null)
        assertTrue("left body missing", leftBody != null)
        assertTrue(
            "inline mono caption should still restore gap before mono code: ${codeOne!!.spaceBeforeTwips}",
            codeOne.spaceBeforeTwips > 300
        )
        assertEquals(
            "mono-to-mono code should not add boundary spacing",
            0,
            codeTwo!!.spaceBeforeTwips
        )
        assertTrue(
            "inline mono caption should receive gap from mono code: ${captionTwo!!.spaceBeforeTwips}",
            captionTwo.spaceBeforeTwips > 300
        )
        assertTrue(
            "inline mono caption should still restore gap before body: ${leftBody!!.spaceBeforeTwips}",
            leftBody.spaceBeforeTwips > 300
        )
    }

    @Test
    fun overlongColumnLineDoesNotShiftRightColumnIndent() {
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 5) {
            val baseline = 100f + index * 12f
            val leftRight = if (index == 2) 304f else 293f
            words.add(word("Left line $index", 54f, leftRight, baseline))
            words.add(word("Right line $index", 317f, 556f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val table = firstTable(blocks)
        assertTrue(
            "column gutter should ignore overlong outlier: ${table.columnWidthsTwips[1]}",
            table.columnWidthsTwips[1] in 460..500
        )
        val rightFirst = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Right line 0") }
        assertTrue("right column paragraph missing", rightFirst != null)
        assertEquals(
            "right column content should not be indented away from column edge",
            0,
            rightFirst!!.indentLeftTwips
        )

    }
    @Test
    fun monospaceSpanGapDoesNotAddSpaceBeforeColumns() {
        val words = mutableListOf<PdfWord>()
        words.add(
            word(
                "longCodeLineThatCrossesSplit()",
                54f,
                400f,
                100f,
                fontSize = 9f,
                fontFamily = "Courier New"
            )
        )
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 200f + index * 10f
            words.add(word(leftLabels[index], 54f, 293f, baseline))
            words.add(word(rightLabels[index], 317f, 556f, baseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val tableIndex = blocks.indexOfFirst { it is DocxBlock.Table }
        assertTrue("table block missing", tableIndex > 0)
        val table = blocks[tableIndex] as DocxBlock.Table
        val leftFirst = table.rows[0].cells[0].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Left one") }
        val rightFirst = table.rows[0].cells[2].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Right one") }
        assertTrue("left column first paragraph missing", leftFirst != null)
        assertTrue("right column first paragraph missing", rightFirst != null)
        assertEquals(
            "monospace span should not add cross-group spacing",
            0,
            leftFirst!!.spaceBeforeTwips
        )
        assertEquals(
            "monospace span should not add cross-group spacing",
            0,
            rightFirst!!.spaceBeforeTwips
        )

    }
    @Test
    fun footnoteMarkerWordBecomesSuperscript() {
        val words = listOf(
            word("1", 50f, 54f, baseline = 97.2f, fontSize = 6f),
            word("Body text", 58f, 120f, baseline = 100f, fontSize = 8f)
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        val runs = paragraphs.flatMap { it.runs }
        val joined = allText(paragraphs)
        assertTrue("expected marker before body: $joined", joined.contains("1 Body text"))
        val markerRun = runs.firstOrNull { it.text == "1" }
        assertTrue("marker run missing: ${runs.map { it.text }}", markerRun != null)
        assertEquals(5, markerRun!!.positionHalfPoints)
        assertNull(markerRun.vertAlign)
        val bodyRun = runs.firstOrNull { it.text.contains("Body text") }
        assertTrue("body run missing: ${runs.map { it.text }}", bodyRun != null)
        assertNull(bodyRun!!.vertAlign)
        assertNull(bodyRun.positionHalfPoints)
        assertTrue(
            "non-marker runs must stay normal baseline",
            runs.filter { it.text != "1" }.all {
                it.vertAlign == null && it.positionHalfPoints == null
            }
        )
    }

    @Test
    fun footnoteMarkerWordBecomesSubscriptAndSpaceStaysNormal() {
        val words = listOf(
            word("Body", 50f, 90f, baseline = 100f, fontSize = 8f),
            word("2", 93f, 97f, baseline = 102.8f, fontSize = 6f)
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        val runs = paragraphs.flatMap { it.runs }
        val joined = allText(paragraphs)
        assertTrue("expected body before marker: $joined", joined.contains("Body 2"))
        val markerRun = runs.firstOrNull { it.text == "2" }
        assertTrue("marker run missing: ${runs.map { it.text }}", markerRun != null)
        assertEquals(-5, markerRun!!.positionHalfPoints)
        assertNull(markerRun.vertAlign)
        val bodyRun = runs.firstOrNull { it.text.contains("Body") }
        assertTrue("body run missing: ${runs.map { it.text }}", bodyRun != null)
        assertNull(bodyRun!!.vertAlign)
        assertNull(bodyRun.positionHalfPoints)
        val spaceRuns = runs.filter { run ->
            run.text.isNotEmpty() && run.text.all { it == ' ' }
        }
        assertTrue("expected separate auto-space run: ${runs.map { it.text }}", spaceRuns.isNotEmpty())
        assertTrue(
            "auto-space must stay normal baseline",
            spaceRuns.all { it.vertAlign == null && it.positionHalfPoints == null }
        )
    }

    @Test
    fun inlineSuperscriptAfterTinyGapDoesNotInsertSpace() {
        val words = listOf(
            word("double.", 50f, 80f, baseline = 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("1", 80.3f, 83.3f, baseline = 96.2f, fontSize = 6f, fontFamily = "Times New Roman")
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        assertEquals(1, paragraphs.size)
        val text = paragraphText(paragraphs[0])
        assertEquals("double.1", text)
        val runs = paragraphs[0].runs
        val bodyRun = runs.firstOrNull { it.text.contains("double.") }
        assertTrue("body run missing: ${runs.map { it.text }}", bodyRun != null)
        assertNull(bodyRun!!.vertAlign)
        assertNull(bodyRun.positionHalfPoints)
        val markerRun = runs.firstOrNull { it.text == "1" }
        assertTrue("marker run missing: ${runs.map { it.text }}", markerRun != null)
        assertEquals(7, markerRun!!.positionHalfPoints)
        assertNull(markerRun.vertAlign)
        assertFalse("no space should be inserted", runs.any { it.text.contains(' ') })
    }

    @Test
    fun spacedSuperscriptKeepsNormalSpaceBeforeMarker() {
        val words = listOf(
            word("Body", 50f, 80f, baseline = 100f, fontSize = 9f, fontFamily = "Times New Roman"),
            word("2", 82.5f, 85.5f, baseline = 96.2f, fontSize = 6f, fontFamily = "Times New Roman")
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        assertEquals(1, paragraphs.size)
        assertEquals("Body 2", paragraphText(paragraphs[0]))
        val runs = paragraphs[0].runs
        val markerRun = runs.firstOrNull { it.text == "2" }
        assertTrue("marker run missing: ${runs.map { it.text }}", markerRun != null)
        assertEquals(7, markerRun!!.positionHalfPoints)
        assertNull(markerRun.vertAlign)
        val spaceRuns = runs.filter { run ->
            run.text.isNotEmpty() && run.text.all { it == ' ' }
        }
        assertTrue("expected separate auto-space run: ${runs.map { it.text }}", spaceRuns.isNotEmpty())
        assertTrue(
            "auto-space must stay normal baseline",
            spaceRuns.all { it.vertAlign == null && it.positionHalfPoints == null }
        )
    }

    @Test
    fun tableSeparatorRuleBetweenTabbedRowsIsCompact() {
        val words = listOf(
            word("Tag", 54f, 80f, 100f, fontSize = 9f),
            word("Type", 140f, 180f, 100f, fontSize = 9f),
            word("x", 54f, 60f, 125f, fontSize = 9f),
            word("value", 140f, 190f, 125f, fontSize = 9f)
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 54f, top = 110f, right = 190f, bottom = 111f),
            thicknessPt = 0.375f
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            rules = listOf(rule)
        )
        assertEquals(3, blocks.size)
        val header = blocks[0] as DocxBlock.Paragraph
        val ruleBlock = blocks[1] as DocxBlock.Rule
        val row = blocks[2] as DocxBlock.Paragraph
        assertTrue("header should be a tabbed row", header.paragraph.tabStopsTwips.isNotEmpty())
        assertTrue("row should be a tabbed row", row.paragraph.tabStopsTwips.isNotEmpty())
        assertTrue("table separator between tabbed rows should be compact", ruleBlock.compact)
        assertEquals(0, ruleBlock.spaceBeforeTwips)
    }

    @Test
    fun splitTableSeparatorRuleBetweenTabbedRowsIsCompact() {
        val words = mutableListOf<PdfWord>()
        val left = listOf("Left one", "Left two", "Left three", "Left four")
        val right = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in left.indices) {
            val baseline = 170f + index * 12f
            words.add(word(left[index], 54f, 293f, baseline, fontSize = 9f))
            words.add(word(right[index], 317f, 556f, baseline, fontSize = 9f))
        }
        val columns = listOf(
            54f to 80f,
            140f to 180f,
            220f to 260f,
            320f to 360f,
            400f to 450f
        )
        val header = listOf("Tag", "Type", "Unit", "Note", "Value")
        val row = listOf("x", "value", "ms", "n", "ok")
        for (index in columns.indices) {
            words.add(word(header[index], columns[index].first, columns[index].second, 100f, fontSize = 9f))
            words.add(word(row[index], columns[index].first, columns[index].second, 125f, fontSize = 9f))
        }
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 54f, top = 110f, right = 556f, bottom = 111f),
            thicknessPt = 0.375f
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            rules = listOf(rule),
            preserveColumns = true
        )
        val ruleBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single()
        assertTrue("split table separator should be compact", ruleBlock.compact)
        assertEquals(0, ruleBlock.spaceBeforeTwips)
    }

    @Test
    fun spanHeadingGivesRightColumnSmallLeadingSpace() {
        val words = mutableListOf<PdfWord>()
        words.add(word("Document Title", 150f, 460f, 60f, fontSize = 18f))
        words.add(word("Author Name", 100f, 500f, 90f, fontSize = 11f))
        words.add(word("author@example.com", 100f, 500f, 120f, fontSize = 9f))
        words.add(word("Abstract", 54f, 120f, 190f, fontSize = 11f))
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        for (index in 0 until 4) {
            val baseline = 210f + index * 10f
            words.add(
                word(
                    leftLabels[index],
                    54f,
                    293f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
            words.add(
                word(
                    rightLabels[index],
                    317f,
                    556f,
                    baseline,
                    fontSize = 9f,
                    fontFamily = "Times New Roman"
                )
            )
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val abstractParagraph = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).trim() == "Abstract" }
        assertTrue("Abstract heading missing", abstractParagraph != null)
        assertTrue(
            "Abstract heading should carry large spaceBefore: ${abstractParagraph!!.spaceBeforeTwips}",
            abstractParagraph.spaceBeforeTwips >= 1000
        )
        val table = firstTable(blocks)
        val leftFirst = table.rows[0].cells[0].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).trim() == "Abstract" }
        assertTrue("left column heading missing", leftFirst != null)
        assertEquals(
            "left column leading space should be unchanged",
            abstractParagraph.spaceBeforeTwips,
            leftFirst!!.spaceBeforeTwips
        )
        val rightFirst = table.rows[0].cells[2].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Right one") }
        assertTrue("right column first paragraph missing", rightFirst != null)
        assertEquals(44, rightFirst!!.spaceBeforeTwips)

    }
    @Test
    fun smallSameBaselineCaptionStaysNormal() {
        val words = listOf(
            word("Body", 50f, 90f, baseline = 100f, fontSize = 8f),
            word("cap", 93f, 105f, baseline = 100f, fontSize = 6f)
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        val runs = paragraphs.flatMap { it.runs }
        val captionRun = runs.firstOrNull { it.text.contains("cap") }
        assertTrue("caption run missing: ${runs.map { it.text }}", captionRun != null)
        assertNull(captionRun!!.vertAlign)
        assertNull(captionRun.positionHalfPoints)
        assertTrue(
            "same-baseline caption runs must stay normal",
            runs.all { it.vertAlign == null && it.positionHalfPoints == null }
        )
    }

    @Test
    fun affiliationLineBaselineUsesLargestFontWord() {
        val words = listOf(
            word("Adobe", 100f, 130f, baseline = 214.1f, fontSize = 9f),
            word("Corporation", 133f, 190f, baseline = 214.1f, fontSize = 9f),
            word("#", 191f, 195f, baseline = 210.3f, fontSize = 6f),
            word("email@adobe.com", 100f, 200f, baseline = 230.3f, fontSize = 9f)
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        assertEquals("name and email lines should be separate paragraphs", 2, paragraphs.size)
        val spaceAfter = paragraphs[0].spaceAfterTwips
        assertTrue(
            "space after should reflect 16.18pt baseline gap: $spaceAfter",
            kotlin.math.abs(spaceAfter - 117) <= 4
        )
    }

    @Test
    fun scaledFigureHeightRaisesFollowingRuleSpacing() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (245f * 12700f).toLong(),
            heightEmu = (213f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 54f, top = 120f, right = 299f, bottom = 333f),
            image = image
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 54f, top = 343f, right = 293f, bottom = 344f),
            thicknessPt = 0.5f
        )

        fun ruleSpaceBefore(wordRight: Float): Int {
            val words = listOf(
                word("Above", 54f, wordRight, baseline = 100f, fontSize = 11f),
                word("Below", 54f, wordRight, baseline = 400f, fontSize = 11f)
            )
            val blocks = PdfPageLayout.buildBlocks(
                words,
                listOf(figure),
                pageWidth,
                pageHeight,
                rules = listOf(rule)
            )
            return flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single().spaceBeforeTwips
        }

        val unscaled = ruleSpaceBefore(339f)
        val scaled = ruleSpaceBefore(293f)
        val scaledHeightPt = 213f * 239f / 245f
        val heightLossPt = 213f - scaledHeightPt
        val expectedIncrease = (heightLossPt + 0.5f) * 20f
        assertTrue(
            "scaled figure should push following rule down: $scaled vs $unscaled",
            scaled > unscaled
        )
        assertTrue(
            "spacing increase ${scaled - unscaled} should match ~$expectedIncrease",
            kotlin.math.abs((scaled - unscaled) - expectedIncrease) <= 15f
        )
    }

    @Test
    fun decorativeMarginFigureRightMarginLogoIsAnchored() {
        val rect = PdfRectBox(left = 552.7f, top = 170f, right = 582f, bottom = 286f)
        assertTrue(
            "right-margin logo should be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun decorativeMarginFigureTopLogoIsAnchored() {
        val rect = PdfRectBox(left = 74.4f, top = 70.6f, right = 191.9f, bottom = 104.9f)
        assertTrue(
            "top-margin logo should be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun decorativeMarginFigureBottomFooterLogoIsAnchored() {
        val rect = PdfRectBox(left = 70.9f, top = 815f, right = 124.2f, bottom = 825f)
        assertTrue(
            "bottom footer logo should be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun decorativeMarginFigureBodyFigureIsNotDecorative() {
        val rect = PdfRectBox(left = 100f, top = 200f, right = 400f, bottom = 500f)
        assertFalse(
            "body figure should not be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun decorativeMarginFigureFullWidthCrossingMarginIsNotDecorative() {
        val rect = PdfRectBox(left = 40f, top = 170f, right = 600f, bottom = 286f)
        assertFalse(
            "full-width figure crossing margin should not be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun decorativeMarginFigureLargeMarginImageIsNotDecorative() {
        val rect = PdfRectBox(left = 540f, top = 150f, right = 720f, bottom = 320f)
        assertFalse(
            "large margin image should not be decorative",
            PdfPageLayout.isDecorativeMarginFigure(rect, 595f, 842f)
        )
    }

    @Test
    fun columnCandidateRejectsTableLikePage() {
        val segments = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        for (index in 0 until 10) {
            val baseline = 100f + index * 12f
            // Narrow number column beside a wide description column.
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(50f, 60f, baseline, 9f)
            )
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(200f, 550f, baseline, 9f)
            )
        }
        assertFalse(
            "unbalanced table columns should be rejected",
            PdfPageLayout.isValidColumnCandidate(120f, segments, 10, 10)
        )

        val oneSidedRows = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        for (index in 0 until 10) {
            val baseline = 100f + index * 12f
            oneSidedRows.add(
                PdfPageLayout.ColumnCandidateSegment(50f, 250f, baseline, 9f)
            )
        }
        assertFalse(
            "rows without both columns should be rejected",
            PdfPageLayout.isValidColumnCandidate(150f, oneSidedRows, 10, 10)
        )

        val crossing = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        for (index in 0 until 8) {
            val baseline = 100f + index * 12f
            crossing.add(
                PdfPageLayout.ColumnCandidateSegment(50f, 560f, baseline, 9f)
            )
        }
        assertFalse(
            "segments crossing the split should be rejected",
            PdfPageLayout.isValidColumnCandidate(300f, crossing, 8, 8)
        )
    }

    @Test
    fun columnCandidateAcceptsBalancedTwoColumnPage() {
        val segments = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        segments.add(
            PdfPageLayout.ColumnCandidateSegment(91f, 550f, 60f, 14f)
        )
        for (index in 0 until 10) {
            val baseline = 100f + index * 12f
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(91f, 260f, baseline, 10f)
            )
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(340f, 520f, baseline, 10f)
            )
        }
        assertTrue(
            "balanced two-column page should be accepted",
            PdfPageLayout.isValidColumnCandidate(294.6f, segments, 70, 100)
        )
    }

    @Test
    fun columnCandidateAcceptsAsymmetricSidebarSplit() {
        val segments = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        for (index in 0 until 12) {
            val baseline = 100f + index * 12f
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(36f, 186f, baseline, 9f)
            )
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(200f, 575f, baseline, 9f)
            )
        }
        assertTrue(
            "wide asymmetric sidebar/main split should be accepted",
            PdfPageLayout.isValidColumnCandidate(198.5f, segments, 22, 14)
        )
    }

    @Test
    fun columnCandidateRejectsNarrowSingleColumnBodySplit() {
        val segments = ArrayList<PdfPageLayout.ColumnCandidateSegment>()
        for (index in 0 until 12) {
            val baseline = 100f + index * 12f
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(166f, 420f, baseline, 9f)
            )
            segments.add(
                PdfPageLayout.ColumnCandidateSegment(428f, 545f, baseline, 9f)
            )
        }
        assertFalse(
            "narrow right extent on a single-column body should be rejected",
            PdfPageLayout.isValidColumnCandidate(424f, segments, 18, 10)
        )
    }

    @Test
    fun smallRaisedBulletMarkerGetsPosition() {
        val words = listOf(
            word("\u2022", 54f, 57f, baseline = 96.0f, fontSize = 8f),
            word("Body", 60f, 90f, baseline = 96.9f, fontSize = 9f)
        )
        val paragraphs = PdfPageLayout.buildParagraphs(
            words,
            emptyList(),
            pageWidth,
            pageHeight
        )
        val runs = paragraphs.flatMap { it.runs }
        val bulletRun = runs.firstOrNull { it.text.contains('\u2022') }
        assertTrue("bullet run missing: ${runs.map { it.text }}", bulletRun != null)
        assertEquals(2, bulletRun!!.positionHalfPoints)

        val nonMarkerWords = listOf(
            word("x", 54f, 57f, baseline = 96.0f, fontSize = 8f),
            word("Body", 60f, 90f, baseline = 96.9f, fontSize = 9f)
        )
        val nonMarkerParagraphs = PdfPageLayout.buildParagraphs(
            nonMarkerWords,
            emptyList(),
            pageWidth,
            pageHeight
        )
        val nonMarkerRuns = nonMarkerParagraphs.flatMap { it.runs }
        assertTrue(
            "non-marker small text must stay normal: ${nonMarkerRuns.map { it.positionHalfPoints }}",
            nonMarkerRuns.all { it.positionHalfPoints == null }
        )
    }

    @Test
    fun mergesCollinearAndDuplicateRulesIntoOne() {
        val words = listOf(
            word("Above text", 100f, 300f, 80f),
            word("Below text", 100f, 300f, 310f)
        )
        val rules = listOf(
            PdfRuleBox(
                rect = PdfRectBox(left = 100f, top = 190f, right = 300f, bottom = 190.6f),
                thicknessPt = 0.6f
            ),
            PdfRuleBox(
                rect = PdfRectBox(left = 300.5f, top = 190.1f, right = 500f, bottom = 190.7f),
                thicknessPt = 0.6f
            ),
            PdfRuleBox(
                rect = PdfRectBox(left = 100f, top = 190.05f, right = 500f, bottom = 190.65f),
                thicknessPt = 0.6f
            )
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            rules
        )
        val ruleBlocks = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>()
        assertEquals("collinear duplicate rules should merge into one", 1, ruleBlocks.size)
        assertTrue(
            "merged rule thickness should be preserved",
            kotlin.math.abs(ruleBlocks[0].thicknessPt - 0.6f) <= 0.001f
        )
    }

    @Test
    fun ruleIndentsMatchSourceHorizontalExtent() {
        val words = listOf(
            word("Above text", 72f, 524f, 80f),
            word("Below text", 72f, 524f, 310f)
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 100f, top = 190f, right = 500f, bottom = 191f),
            thicknessPt = 0.6f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(rule)
        )
        val ruleBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single()
        assertEquals(560, ruleBlock.indentLeftTwips)
        assertEquals(480, ruleBlock.indentRightTwips)
    }

    @Test
    fun ruleIndentsAllowNegativeExtensionBeyondTextColumn() {
        val words = listOf(
            word("Above text", 91f, 504f, 80f),
            word("Below text", 91f, 504f, 310f)
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 86f, top = 190f, right = 508.5f, bottom = 191f),
            thicknessPt = 0.6f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(rule)
        )
        val ruleBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single()
        assertEquals(-100, ruleBlock.indentLeftTwips)
        assertEquals(-90, ruleBlock.indentRightTwips)
    }

    @Test
    fun smallRuleIndentsBelowEightPointsTreatedAsFullWidth() {
        val words = listOf(
            word("Above text", 72f, 524f, 80f),
            word("Below text", 72f, 524f, 310f)
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 72.3f, top = 190f, right = 517.5f, bottom = 191f),
            thicknessPt = 0.6f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(rule)
        )
        val ruleBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single()
        assertEquals(0, ruleBlock.indentLeftTwips)
        assertEquals(0, ruleBlock.indentRightTwips)
    }

    @Test
    fun smallRuleIndentOnOneSideIsZeroedIndependently() {
        val words = listOf(
            word("Above text", 72f, 524f, 80f),
            word("Below text", 72f, 524f, 310f)
        )
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 100f, top = 190f, right = 523.7f, bottom = 191f),
            thicknessPt = 0.6f
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            listOf(rule)
        )
        val ruleBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Rule>().single()
        assertEquals(560, ruleBlock.indentLeftTwips)
        assertEquals(0, ruleBlock.indentRightTwips)
    }

    @Test
    fun exclusionRectsDropWordsInsideDecorativeMargins() {
        val banner = PdfRectBox(left = 80f, top = 20f, right = 520f, bottom = 60f)
        val words = listOf(
            word("Working Papers", 100f, 200f, 50f),
            word("Document Title", 150f, 460f, 120f, fontSize = 18f),
            word("Body text here", 72f, 300f, 200f)
        )

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = false,
            exclusionRects = listOf(banner)
        )
        val text = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .joinToString("\n") { paragraphText(it.paragraph) }
        assertFalse("banner words should be dropped", text.contains("Working Papers"))
        assertTrue("document title should remain", text.contains("Document Title"))
        assertTrue("body text should remain", text.contains("Body text here"))
    }

    @Test
    fun preserveColumnsAppliesRightColumnSourceBaselineLeading() {
        val leftLabels = listOf("Left one", "Left two", "Left three", "Left four")
        val rightLabels = listOf("Right one", "Right two", "Right three", "Right four")
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 4) {
            val leftBaseline = 100f + index * 12f
            val rightBaseline = leftBaseline + 3f
            words.add(word(leftLabels[index], 54f, 293f, leftBaseline))
            words.add(word(rightLabels[index], 317f, 556f, rightBaseline))
        }

        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        assertFalse(
            "no column sections should remain",
            blocks.any { it is DocxBlock.ColumnsStart || it is DocxBlock.ColumnBreak }
        )
        val table = firstTable(blocks)
        val rightFirst = table.rows[0].cells[2].blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
            .firstOrNull { paragraphText(it).contains("Right one") }
        assertTrue("right column first paragraph missing", rightFirst != null)
        assertEquals(
            "right column leading should match 3pt source baseline offset",
            60,
            rightFirst!!.spaceBeforeTwips
        )

    }
    @Test
    fun linePitchIgnoresParagraphAndFooterGaps() {
        val baselines = listOf(100f, 112.9f, 125.8f, 243.8f, 318.8f)
        val words = baselines.mapIndexed { index, baseline ->
            word("Line ${index + 1}", 50f, 290f, baseline, fontSize = 11f)
        }
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (100f * 12700f).toLong(),
            heightEmu = (60f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 70f, top = 400f, right = 180f, bottom = 460f),
            image = image
        )

        val blocks = PdfPageLayout.buildBlocks(words, listOf(figure), pageWidth, pageHeight)
        val imageBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>().single()
        val expected = ((400f - 318.8f - 0.2242f * 12.9f) * 20f).roundToInt()
        assertTrue(
            "pitch should come from 12.9pt line diffs: ${imageBlock.image.spaceBeforeTwips} vs $expected",
            kotlin.math.abs(imageBlock.image.spaceBeforeTwips - expected) <= 4
        )
    }

    @Test
    fun linePitchFallsBackToFontPitchForPageNumberAndFooter() {
        val words = listOf(
            word("1", 50f, 60f, 100f, fontSize = 10f),
            word("Footer", 50f, 120f, 175f, fontSize = 10f)
        )
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (100f * 12700f).toLong(),
            heightEmu = (60f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 70f, top = 230f, right = 180f, bottom = 290f),
            image = image
        )

        val blocks = PdfPageLayout.buildBlocks(words, listOf(figure), pageWidth, pageHeight)
        val imageBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>().single()
        val expected = ((230f - 175f - 0.2242f * 10f * 1.107f) * 20f).roundToInt()
        assertTrue(
            "75pt page number/footer gap should fall back to font pitch: " +
                "${imageBlock.image.spaceBeforeTwips} vs $expected",
            kotlin.math.abs(imageBlock.image.spaceBeforeTwips - expected) <= 4
        )
    }

    @Test
    fun inlineFigureIndentMatchesSourceLeftWhenScaled() {
        val words = listOf(word("Body text", 72f, 524f, 100f, fontSize = 11f))
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (500f * 12700f).toLong(),
            heightEmu = (200f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 150f, right = 600f, bottom = 350f),
            image = image
        )

        val blocks = PdfPageLayout.buildBlocks(words, listOf(figure), pageWidth, pageHeight)
        val imageBlock = flattenBlocks(blocks).filterIsInstance<DocxBlock.Image>().single()
        assertEquals(((100f - 72f) * 20f).roundToInt(), imageBlock.image.indentLeftTwips)
        assertEquals(((524f - 72f) * 12700f).toLong(), imageBlock.image.widthEmu)
        assertTrue("figure should be scaled", imageBlock.image.widthEmu < image.widthEmu)
    }

    @Test
    fun furnitureRepeatKeyStripsPageNumbersAndDates() {
        val plosA = PdfFurniture.repeatKey(
            "PLOS ONE | https://doi.org/10.1371/journal.pone.0311248 October 11, 2024 2 / 11"
        )
        val plosB = PdfFurniture.repeatKey(
            "PLOS ONE | https://doi.org/10.1371/journal.pone.0311248 October 12, 2024 3 / 11"
        )
        assertEquals("PLOS footer key should ignore page number and date", plosA, plosB)
        assertTrue(plosA.contains("plosone"))
        assertTrue(PdfFurniture.isValidRepeatKey(plosA))

        val pageA = PdfFurniture.repeatKey("Form W-9 (Rev. 3-2024) Page 2")
        val pageB = PdfFurniture.repeatKey("Form W-9 (Rev. 3-2024) Page 5")
        assertEquals(pageA, pageB)
        assertTrue(pageA.contains("formw9"))

        val ofA = PdfFurniture.repeatKey("2 of 14")
        val ofB = PdfFurniture.repeatKey("3 of 14")
        assertEquals(ofA, ofB)
        assertTrue(PdfFurniture.isValidRepeatKey(ofA))

        val issue = PdfFurniture.repeatKey("Electronics 2024, 13, 1")
        assertTrue(PdfFurniture.isValidRepeatKey(issue))
        assertFalse("single-char footer key must be rejected", PdfFurniture.isValidRepeatKey("a"))
        assertTrue(PdfFurniture.isValidRepeatKey("ab"))
    }

    @Test
    fun furniturePageNumberTokenFindsVariableNumber() {
        val pageN = PdfFurniture.findPageNumberToken(
            "Form W-9 (Rev. 3-2024) Page 2"
        )
        assertTrue(pageN != null)
        assertEquals("2", pageN!!.token)
        assertEquals(PdfFurniture.PageNumberKind.PAGE_N, pageN.kind)

        val ofM = PdfFurniture.findPageNumberToken("Electronics 2024, 13, 1 2 of 14")
        assertTrue(ofM != null)
        assertEquals("2", ofM!!.token)
        assertEquals(PdfFurniture.PageNumberKind.N_OF_M, ofM.kind)

        val slash = PdfFurniture.findPageNumberToken(
            "PLOS ONE ... October 11, 2024 2 / 11"
        )
        assertTrue(slash != null)
        assertEquals("2", slash!!.token)
        assertEquals(PdfFurniture.PageNumberKind.N_SLASH_M, slash.kind)

        assertNull(PdfFurniture.findPageNumberToken("October 11, 2024"))
        assertNull(PdfFurniture.findPageNumberToken("Electronics 2024, 13, 1"))
    }

    @Test
    fun pageNumberValidationAcceptsIncrementingBottomBandSequence() {
        val candidates = (0 until 5).map { index ->
            PdfFurniture.PageNumberCandidate(
                pageIndex = index,
                value = index + 1,
                centerX = 500f,
                band = 1
            )
        }
        val selected = PdfFurniture.selectPageNumberSequence(
            candidates,
            5,
            16f
        )
        assertEquals(5, selected.size)
        assertEquals(listOf(1, 2, 3, 4, 5), selected.map { it.value })
    }

    @Test
    fun pageNumberValidationRejectsIsolatedContentNumbers() {
        val candidates = listOf(
            PdfFurniture.PageNumberCandidate(
                pageIndex = 5,
                value = 2,
                centerX = 520f,
                band = 1
            ),
            PdfFurniture.PageNumberCandidate(
                pageIndex = 7,
                value = 8,
                centerX = 520f,
                band = 1
            )
        )
        val selected = PdfFurniture.selectPageNumberSequence(
            candidates,
            14,
            16f
        )
        assertTrue("isolated content numbers must be rejected", selected.isEmpty())
    }

    @Test
    fun pageNumberValidationRejectsNonSequentialAndOutOfRangeValues() {
        val randomValues = listOf(7, 3, 9, 1, 5, 2)
        val candidates = randomValues.mapIndexed { index, value ->
            PdfFurniture.PageNumberCandidate(
                pageIndex = index,
                value = value,
                centerX = 500f,
                band = 1
            )
        }
        assertTrue(
            PdfFurniture.selectPageNumberSequence(candidates, 6, 16f).isEmpty()
        )

        val outOfRange = (0 until 5).map { index ->
            PdfFurniture.PageNumberCandidate(
                pageIndex = index,
                value = 100 + index,
                centerX = 500f,
                band = 0
            )
        }
        assertTrue(
            "values outside the expected page range must be rejected",
            PdfFurniture.selectPageNumberSequence(outOfRange, 5, 16f).isEmpty()
        )
    }

    @Test
    fun pageNumberValidationRejectsInconsistentXBand() {
        val candidates = (0 until 6).map { index ->
            PdfFurniture.PageNumberCandidate(
                pageIndex = index,
                value = index + 1,
                centerX = 300f + index * 45f,
                band = 1
            )
        }
        assertTrue(
            "varying x positions must be rejected",
            PdfFurniture.selectPageNumberSequence(candidates, 6, 16f).isEmpty()
        )
    }

    @Test
    fun fillWithZeroAlphaIsRejectedAsBackground() {
        assertTrue(PdfFigureRules.isTransparentFill(0f))
        assertTrue(PdfFigureRules.isTransparentFill(0.02f))
        assertTrue(PdfFigureRules.shouldIgnoreFill(0f, floatArrayOf(0f, 0f, 0f)))
        assertFalse(PdfFigureRules.isTransparentFill(1f))
    }

    @Test
    fun fillWithWhiteRgbIsRejectedAsBackground() {
        assertTrue(PdfFigureRules.isWhiteFill(floatArrayOf(1f, 1f, 1f)))
        assertTrue(PdfFigureRules.isWhiteFill(floatArrayOf(0.99f, 0.98f, 1f)))
        assertTrue(PdfFigureRules.shouldIgnoreFill(1f, floatArrayOf(1f, 1f, 1f)))
        assertFalse(PdfFigureRules.isWhiteFill(floatArrayOf(0.2f, 0.4f, 0.8f)))
    }

    @Test
    fun fillWithWhiteGrayOrCmykIsRejectedAsBackground() {
        assertTrue(PdfFigureRules.isWhiteFill(floatArrayOf(1f)))
        assertTrue(PdfFigureRules.isWhiteFill(floatArrayOf(0f, 0f, 0f, 0f)))
        assertFalse(PdfFigureRules.isWhiteFill(floatArrayOf(0f, 0f, 0f, 1f)))
        assertFalse(PdfFigureRules.shouldIgnoreFill(1f, floatArrayOf(0f)))
    }

    @Test
    fun coloredOpaqueFillIsKeptForClassification() {
        assertFalse(PdfFigureRules.shouldIgnoreFill(1f, floatArrayOf(0.1f, 0.5f, 0.9f)))
        assertFalse(PdfFigureRules.shouldIgnoreFill(0.8f, floatArrayOf(0.5f)))
    }

    @Test
    fun simpleAxisAlignedFillRectIsNotArtwork() {
        assertFalse(PdfFigureRules.isArtworkPath(false, false, false, 4))
        assertTrue(
            PdfFigureRules.isSimpleFillRect(
                stroked = false,
                hasCurve = false,
                hasDiagonal = false,
                segmentCount = 4,
                pointCount = 4
            )
        )
    }

    @Test
    fun strokedOrComplexVectorPathIsArtwork() {
        assertTrue(PdfFigureRules.isArtworkPath(true, false, false, 2))
        assertTrue(PdfFigureRules.isArtworkPath(false, hasCurve = true, hasDiagonal = false, 2))
        assertTrue(PdfFigureRules.isArtworkPath(false, hasCurve = false, hasDiagonal = true, 3))
        assertTrue(PdfFigureRules.isArtworkPath(false, hasCurve = false, hasDiagonal = false, 9))
        assertFalse(
            PdfFigureRules.isSimpleFillRect(
                stroked = false,
                hasCurve = false,
                hasDiagonal = true,
                segmentCount = 4,
                pointCount = 4
            )
        )
    }

    @Test
    fun fillOnlyClusterIsRejectedRatherThanRendered() {
        assertTrue(PdfFigureRules.isFillOnlyCluster(hasImage = false, hasArtwork = false))
        assertFalse(PdfFigureRules.isFillOnlyCluster(hasImage = true, hasArtwork = false))
        assertFalse(PdfFigureRules.isFillOnlyCluster(hasImage = false, hasArtwork = true))
    }

    @Test
    fun fillOnlyClusterKeepsTextBecauseTextIsNotDroppedForIt() {
        assertFalse(
            PdfFigureRules.shouldDropTextForCluster(hasImage = false, hasArtwork = false)
        )
        val words = listOf(word("Body text kept", 72f, 220f, 120f))
        val blocks = PdfPageLayout.buildBlocks(words, emptyList(), pageWidth, pageHeight)
        val text = flattenBlocks(blocks).filterIsInstance<DocxBlock.Paragraph>()
            .joinToString(" ") { paragraphText(it.paragraph) }
        assertTrue(text.contains("Body text kept"))
    }

    @Test
    fun imageOrArtworkClusterDropsTextInsideFigure() {
        assertTrue(PdfFigureRules.shouldDropTextForCluster(hasImage = true, hasArtwork = false))
        assertTrue(PdfFigureRules.shouldDropTextForCluster(hasImage = false, hasArtwork = true))
    }

    @Test
    fun largeSimpleFillPanelIsRejected() {
        val pageArea = pageWidth * pageHeight
        assertTrue(PdfFigureRules.isLargeSimpleFillPanel(pageArea * 0.3f, pageArea))
        assertFalse(PdfFigureRules.isLargeSimpleFillPanel(pageArea * 0.05f, pageArea))
        assertTrue(PdfFigureRules.isLargeWhiteBackplate(pageArea * 0.4f, pageArea))
        assertFalse(PdfFigureRules.isLargeWhiteBackplate(pageArea * 0.1f, pageArea))
    }

    @Test
    fun oversizedNonImageFillPanelClusterIsRejected() {
        assertTrue(
            PdfFigureRules.isOversizedNonImageCluster(
                areaFraction = 0.62f,
                boxCount = 2,
                artworkBoxes = 0,
                strokeBoxes = 0,
                complexBoxes = 0
            )
        )
        assertFalse(
            PdfFigureRules.isOversizedNonImageCluster(
                areaFraction = 0.20f,
                boxCount = 2,
                artworkBoxes = 0,
                strokeBoxes = 0,
                complexBoxes = 0
            )
        )
    }

    @Test
    fun largeClusterWithClearVectorArtworkIsKept() {
        assertTrue(
            PdfFigureRules.isClearlyArtworkCluster(
                boxCount = 12,
                artworkBoxes = 10,
                strokeBoxes = 4,
                complexBoxes = 6
            )
        )
        assertFalse(
            PdfFigureRules.isOversizedNonImageCluster(
                areaFraction = 0.5f,
                boxCount = 12,
                artworkBoxes = 10,
                strokeBoxes = 4,
                complexBoxes = 6
            )
        )
    }

    @Test
    fun fillOnlyPanelClusterWithoutImageOrArtworkIsOversized() {
        assertTrue(
            PdfFigureRules.isOversizedNonImageCluster(
                areaFraction = 0.5f,
                boxCount = 10,
                artworkBoxes = 0,
                strokeBoxes = 0,
                complexBoxes = 0
            )
        )
    }

    @Test
    fun captionOutsideTightFigureBoundsIsNotSwallowed() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (200f * 12700f).toLong(),
            heightEmu = (100f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 100f, right = 300f, bottom = 200f),
            image = image
        )
        val words = listOf(
            word("Figure label inside", 120f, 220f, 150f),
            word("Figure 1. Caption below the figure", 100f, 320f, 230f)
        )
        val blocks = PdfPageLayout.buildBlocks(words, listOf(figure), pageWidth, pageHeight)
        val text = flattenBlocks(blocks).filterIsInstance<DocxBlock.Paragraph>()
            .joinToString(" ") { paragraphText(it.paragraph) }
        assertFalse("label inside real figure should be dropped", text.contains("inside"))
        assertTrue("caption below figure must be kept", text.contains("Caption"))
    }

    @Test
    fun captionInsideFigureBoundsIsDroppedForRealArtwork() {
        val image = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = (200f * 12700f).toLong(),
            heightEmu = (100f * 12700f).toLong()
        )
        val figure = PdfFigureBox(
            rect = PdfRectBox(left = 100f, top = 100f, right = 300f, bottom = 200f),
            image = image
        )
        val words = listOf(word("X", 150f, 170f, 150f))
        val blocks = PdfPageLayout.buildBlocks(words, listOf(figure), pageWidth, pageHeight)
        val paragraphs = flattenBlocks(blocks).filterIsInstance<DocxBlock.Paragraph>()
        assertTrue(
            paragraphs.none { paragraphText(it.paragraph).contains("X") }
        )
    }

    @Test
    fun whiteFillOnlyFigureBoxTextIsKeptWhenNoArtworkExists() {
        assertFalse(
            PdfFigureRules.shouldDropTextForCluster(
                hasImage = false,
                hasArtwork = false
            )
        )
        val words = listOf(word("Visible caption", 72f, 220f, 150f))
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            exclusionRects = emptyList()
        )
        val text = flattenBlocks(blocks).filterIsInstance<DocxBlock.Paragraph>()
            .joinToString(" ") { paragraphText(it.paragraph) }
        assertTrue(text.contains("Visible caption"))
    }

    @Test
    fun mixedClusterContentBoundsIgnoreBackgroundOnlyBoxes() {
        assertFalse(
            PdfFigureRules.isClearlyArtworkCluster(
                boxCount = 2,
                artworkBoxes = 1,
                strokeBoxes = 1,
                complexBoxes = 0
            )
        )
        assertFalse(
            PdfFigureRules.isOversizedNonImageCluster(
                areaFraction = 0.1f,
                boxCount = 2,
                artworkBoxes = 1,
                strokeBoxes = 1,
                complexBoxes = 0
            )
        )
    }
    private fun flowParagraph(
        text: String,
        lineTwips: Int,
        beforeTwips: Int = 0,
        afterTwips: Int = 0,
        sizePt: Float = 10f
    ): DocxBlock.Paragraph {
        return DocxBlock.Paragraph(
            DocxParagraph(
                runs = if (text.isEmpty()) {
                    emptyList()
                } else {
                    listOf(DocxRun(text = text, sizePt = sizePt, fontFamily = "Times New Roman"))
                },
                spaceBeforeTwips = beforeTwips,
                spaceAfterTwips = afterTwips,
                lineSpacingTwips = lineTwips,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
    }

    @Test
    fun pageHeightFitterPreservesPageThatFitsWithinThreshold() {
        val blocks = listOf(
            flowParagraph("Hello", lineTwips = 200, beforeTwips = 100, afterTwips = 100),
            flowParagraph("World", lineTwips = 200, beforeTwips = 100, afterTwips = 100)
        )
        val usable = 800
        val estimated = PageHeightFitter.estimateBlocksHeightTwips(blocks, 6000)
        assertTrue("precondition: page should be within trigger threshold: $estimated", estimated - usable <= 40)
        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        assertTrue("fitting page must return the same block list", fitted === blocks)
        assertEquals(blocks, fitted)
    }

    @Test
    fun pageHeightFitterCompressesLargestSpacingToFit() {
        val p1 = flowParagraph("A", lineTwips = 200, beforeTwips = 300, afterTwips = 50)
        val p2 = flowParagraph("B", lineTwips = 200, beforeTwips = 100, afterTwips = 0)
        val blocks = listOf<DocxBlock>(p1, p2)
        val usable = 640
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(blocks, 6000)
        assertTrue("precondition overflow: $beforeHeight", beforeHeight - usable > 40)

        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        val fittedHeight = PageHeightFitter.estimateBlocksHeightTwips(fitted, 6000)
        assertTrue("fitted page must fit: $fittedHeight > $usable", fittedHeight <= usable)
        val paragraphs = fitted.filterIsInstance<DocxBlock.Paragraph>().map { it.paragraph }
        assertEquals(2, paragraphs.size)
        assertEquals("A", paragraphText(paragraphs[0]))
        assertEquals("B", paragraphText(paragraphs[1]))
        assertEquals("largest spaceBefore should be fully consumed", 0, paragraphs[0].spaceBeforeTwips)
        assertEquals("smaller spaceAfter should be untouched", 50, paragraphs[0].spaceAfterTwips)
        assertTrue(
            "second spaceBefore should be partially trimmed, got ${paragraphs[1].spaceBeforeTwips}",
            paragraphs[1].spaceBeforeTwips in 0 until 100
        )
        assertTrue(paragraphs.all { it.spaceBeforeTwips >= 0 && it.spaceAfterTwips >= 0 })
    }

    @Test
    fun pageHeightFitterDropsTrailingEmptySpacerParagraph() {
        val content = flowParagraph("Keep me", lineTwips = 960)
        val trailingEmpty = DocxBlock.Paragraph(
            DocxParagraph(
                runs = emptyList(),
                lineSpacingTwips = 100,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
        val blocks = listOf<DocxBlock>(content, trailingEmpty)
        val usable = 1000
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(blocks, 6000)
        assertTrue("precondition overflow: $beforeHeight", beforeHeight - usable > 40)

        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        assertEquals("trailing empty spacer should be dropped", 1, fitted.size)
        val paragraph = (fitted.single() as DocxBlock.Paragraph).paragraph
        assertEquals("Keep me", paragraphText(paragraph))
        assertTrue(PageHeightFitter.estimateBlocksHeightTwips(fitted, 6000) <= usable)
    }

    @Test
    fun pageHeightFitterDropsTrailingBorderOnlyRule() {
        val content = flowParagraph("Keep me", lineTwips = 960)
        val trailingRule = DocxBlock.Rule(
            thicknessPt = 0.5f,
            spaceBeforeTwips = 200
        )
        val blocks = listOf<DocxBlock>(content, trailingRule)
        val usable = 1000
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(blocks, 6000)
        assertTrue("precondition overflow: $beforeHeight", beforeHeight - usable > 40)

        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        assertEquals("trailing border-only rule should be dropped", 1, fitted.size)
        val paragraph = (fitted.single() as DocxBlock.Paragraph).paragraph
        assertEquals("Keep me", paragraphText(paragraph))
        assertTrue(PageHeightFitter.estimateBlocksHeightTwips(fitted, 6000) <= usable)
    }

    @Test
    fun pageHeightFitterTrimsRuleOnlySpacerSpaceBefore() {
        val spacer = DocxBlock.Rule(
            thicknessPt = 0.5f,
            spaceBeforeTwips = 300
        )
        val content = flowParagraph("Keep me", lineTwips = 960)
        val blocks = listOf<DocxBlock>(spacer, content)
        val usable = 1000
        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        assertEquals(2, fitted.size)
        val fittedRule = fitted.first() as DocxBlock.Rule
        assertEquals("rule-only spacer spaceBefore should be trimmed", 0, fittedRule.spaceBeforeTwips)
        assertTrue(PageHeightFitter.estimateBlocksHeightTwips(fitted, 6000) <= usable)
    }

    @Test
    fun gdTighteningTrimsSpacingBeforePitch() {
        val blocks = listOf(
            flowParagraph("A", lineTwips = 250, beforeTwips = 300, afterTwips = 0),
            flowParagraph("B", lineTwips = 250, beforeTwips = 0, afterTwips = 0)
        )
        val usable = 900
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(
            blocks, 6000, ignoreStoredLines = true
        )
        assertTrue("precondition over trigger: $beforeHeight", beforeHeight == 800)
        val fitted = PageHeightFitter.tightenBlocksForGd(
            blocks, usable, 6000, triggerMarginTwips = 150, targetMarginTwips = 300
        )
        val fittedHeight = PageHeightFitter.estimateBlocksHeightTwips(
            fitted, 6000, ignoreStoredLines = true
        )
        assertTrue("tightened page must fit target: $fittedHeight", fittedHeight <= usable - 300)
        assertEquals(
            "spacing should be consumed before pitch",
            250,
            (fitted[0] as DocxBlock.Paragraph).paragraph.lineSpacingTwips
        )
    }

    @Test
    fun gdTighteningCompactsLooseTabbedTablePages() {
        val rows = (0 until 10).map { index ->
            DocxBlock.Paragraph(
                DocxParagraph(
                    runs = listOf(
                        DocxRun(text = "Row $index", sizePt = 9f, fontFamily = "Times New Roman")
                    ),
                    lineSpacingTwips = 256,
                    lineSpacingRule = DocxLineRule.EXACT,
                    tabStopsTwips = listOf(2400, 4800)
                )
            )
        }
        val blocks = (0 until 8).map { DocxBlock.Rule(thicknessPt = 0.5f) } +
            rows
        val usable = 3800
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(
            blocks, 6000, ignoreStoredLines = true
        )
        assertTrue("precondition over loose trigger: $beforeHeight", beforeHeight > usable - 2800)
        assertTrue("precondition below regular trigger: $beforeHeight", beforeHeight <= usable - 800 + 40)
        val fitted = PageHeightFitter.tightenBlocksForGd(
            blocks, usable, 6000, triggerMarginTwips = 550, targetMarginTwips = 800
        )
        val paragraphs = fitted.filterIsInstance<DocxBlock.Paragraph>().map { it.paragraph }
        assertEquals(10, paragraphs.size)
        assertTrue(
            "loose tabbed table rows should tighten to the Gd pitch floor",
            paragraphs.all { it.lineSpacingTwips == 207 }
        )
        val afterHeight = PageHeightFitter.estimateBlocksHeightTwips(
            fitted, 6000, ignoreStoredLines = true
        )
        assertTrue("loose table page should shrink: $afterHeight < $beforeHeight", afterHeight < beforeHeight)
    }

    @Test
    fun gdTighteningLeavesPlainPageInsideRegularMarginAlone() {
        val blocks = (0 until 10).map { index ->
            flowParagraph("Paragraph $index", lineTwips = 256, sizePt = 9f)
        }
        val beforeHeight = PageHeightFitter.estimateBlocksHeightTwips(
            blocks, 6000, ignoreStoredLines = true
        )
        assertTrue("precondition below regular trigger: $beforeHeight", beforeHeight <= 3800 - 800 + 40)
        val fitted = PageHeightFitter.tightenBlocksForGd(
            blocks, 3800, 6000, triggerMarginTwips = 550, targetMarginTwips = 800
        )
        assertTrue("plain page should not be touched", fitted === blocks)
    }

    @Test
    fun gdTighteningReducesExactPitchToGdFloor() {
        val blocks = (0 until 4).map {
            flowParagraph("line $it", lineTwips = 260, sizePt = 10f)
        }
        val usable = 1000
        val fitted = PageHeightFitter.tightenBlocksForGd(
            blocks, usable, 6000, triggerMarginTwips = 150, targetMarginTwips = 200
        )
        val paragraphs = fitted.filterIsInstance<DocxBlock.Paragraph>().map { it.paragraph }
        assertTrue(
            "exact pitch should be reduced toward the 1.15x floor",
            paragraphs.all { it.lineSpacingTwips in 230..259 }
        )
    }

    @Test
    fun gdInteriorTableSpacingTrimRemovesCellSpacingOnly() {
        val grid = listOf(2000, 200, 2000)
        val cellParagraph = DocxBlock.Paragraph(
            DocxParagraph(
                runs = listOf(
                    DocxRun(text = "Cell text", sizePt = 10f, fontFamily = "Times New Roman")
                ),
                spaceBeforeTwips = 120,
                spaceAfterTwips = 168,
                lineSpacingTwips = 230,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
        val outerParagraph = flowParagraph(
            "Outside",
            lineTwips = 230,
            beforeTwips = 60,
            afterTwips = 60
        )
        val table = DocxBlock.Table(
            columnWidthsTwips = grid,
            rows = listOf(
                DocxTableRow(
                    cells = listOf(
                        DocxTableCell(blocks = listOf(cellParagraph), widthTwips = 2000),
                        DocxTableCell(blocks = emptyList(), widthTwips = 200),
                        DocxTableCell(blocks = listOf(cellParagraph), widthTwips = 2000)
                    )
                )
            )
        )
        val trimmed = PageHeightFitter.trimInteriorTableSpacingForGd(
            listOf<DocxBlock>(outerParagraph, table)
        )
        val trimmedOuter = (trimmed[0] as DocxBlock.Paragraph).paragraph
        assertEquals("outer paragraph spacing must stay", 60, trimmedOuter.spaceBeforeTwips)
        assertEquals("outer paragraph spacing must stay", 60, trimmedOuter.spaceAfterTwips)
        val trimmedTable = trimmed[1] as DocxBlock.Table
        val trimmedCell = trimmedTable.rows.single().cells[0]
        val cell = (trimmedCell.blocks.single() as DocxBlock.Paragraph).paragraph
        assertEquals(0, cell.spaceBeforeTwips)
        assertEquals(0, cell.spaceAfterTwips)
        assertEquals(230, cell.lineSpacingTwips)
    }

    @Test
    fun gdTighteningCompactsEmptyTableCellsOnMultiTablePages() {
        val grid = listOf(1200, 200, 1200)
        val blankParagraph = DocxBlock.Paragraph(
            DocxParagraph(
                runs = emptyList(),
                lineSpacingTwips = 253,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
        val tables = (0 until 4).map { index ->
            DocxBlock.Table(
                columnWidthsTwips = grid,
                rows = listOf(
                    DocxTableRow(
                        cells = listOf(
                            DocxTableCell(blocks = listOf(blankParagraph), widthTwips = 1200),
                            DocxTableCell(blocks = emptyList(), widthTwips = 200),
                            DocxTableCell(
                                blocks = listOf(
                                    DocxBlock.Paragraph(
                                        DocxParagraph(
                                            runs = listOf(
                                                DocxRun(
                                                    text = "Label $index",
                                                    sizePt = 9f,
                                                    fontFamily = "Times New Roman"
                                                )
                                            ),
                                            lineSpacingTwips = 207,
                                            lineSpacingRule = DocxLineRule.EXACT
                                        )
                                    )
                                ),
                                widthTwips = 1200
                            )
                        )
                    )
                )
            )
        }
        val fitted = PageHeightFitter.tightenBlocksForGd(
            tables,
            usableHeightTwips = 1000,
            contentWidthTwips = 2600,
            triggerMarginTwips = 550,
            targetMarginTwips = 800
        )
        val firstTable = fitted.first() as DocxBlock.Table
        val firstCell = firstTable.rows.first().cells[0]
        val compact = firstCell.blocks.single() as DocxBlock.Paragraph
        assertEquals(1, compact.paragraph.lineSpacingTwips)
        assertEquals(" ", paragraphText(compact.paragraph))
        val middleCell = firstTable.rows.first().cells[1]
        val middleCompact = middleCell.blocks.single() as DocxBlock.Paragraph
        assertEquals(1, middleCompact.paragraph.lineSpacingTwips)
    }

    @Test
    fun sideBySideFigureCollapseAnchorsSharedBand() {
        val image1 = DocxImage(
            bytes = byteArrayOf(1),
            extension = "jpg",
            widthEmu = 1_905_000L,
            heightEmu = 1_524_000L
        )
        val image2 = DocxImage(
            bytes = byteArrayOf(2),
            extension = "jpg",
            widthEmu = 1_905_000L,
            heightEmu = 1_524_000L
        )
        val figures = listOf(
            PdfFigureBox(PdfRectBox(100f, 100f, 250f, 220f), image1),
            PdfFigureBox(PdfRectBox(300f, 100f, 450f, 220f), image2)
        )
        val words = listOf(word("Caption", 100f, 180f, 300f))
        val blocks = PdfPageLayout.buildBlocks(
            words,
            figures,
            600f,
            800f,
            collapseSideBySideFigures = true
        )
        val images = blocks.filterIsInstance<DocxBlock.Image>()
        assertEquals(2, images.size)
        assertTrue("collapsed figures should be anchored", images.all {
            it.image.anchorXTwips != null && it.image.anchorYTwips != null
        })
        assertTrue(
            "shared band should be reserved by a spacer paragraph",
            blocks.filterIsInstance<DocxBlock.Paragraph>().any {
                it.paragraph.runs.isEmpty() &&
                    it.paragraph.lineSpacingTwips == 2400
            }
        )
    }

    @Test
    fun pageHeightFitterKeepsNonEmptyTrailingParagraph() {
        val content = flowParagraph("First", lineTwips = 400)
        val last = flowParagraph("Last", lineTwips = 800)
        val blocks = listOf<DocxBlock>(content, last)
        val usable = 1000
        val fitted = PageHeightFitter.fitBlocksToPageHeight(blocks, usable, 6000)
        assertEquals(2, fitted.size)
        val paragraphs = fitted.filterIsInstance<DocxBlock.Paragraph>().map { it.paragraph }
        assertEquals("First", paragraphText(paragraphs[0]))
        assertEquals("Last", paragraphText(paragraphs[1]))
    }

    private fun wordWithTop(
        text: String,
        left: Float,
        right: Float,
        baseline: Float,
        top: Float,
        fontSize: Float = 9f,
        fontFamily: String = "Times New Roman"
    ): PdfWord {
        return PdfWord(
            run = DocxRun(text = text, sizePt = fontSize, fontFamily = fontFamily),
            leftPt = left,
            rightPt = right,
            baselineY = baseline,
            topY = top,
            bottomY = baseline,
            fontSizePt = fontSize
        )
    }

    @Test
    fun sameBaselineTallGlyphKeepsLeftToRightRow() {
        val words = listOf(
            wordWithTop(
                "Age (years), mean (SD)",
                50f,
                150f,
                100f,
                top = 91f
            ),
            wordWithTop(
                "39.43 (\u00B1 13.04)",
                220f,
                300f,
                100f,
                top = 88f
            ),
            wordWithTop(
                "38.5 (\u00B1 12.16)",
                320f,
                400f,
                100f,
                top = 88f
            ),
            wordWithTop(
                "0.573",
                420f,
                450f,
                100f,
                top = 88f
            )
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            allowColumns = false
        )
        val paragraphs = blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertEquals("expected one tabbed table row", 1, paragraphs.size)
        assertEquals(
            "Age (years), mean (SD)\t39.43 (\u00B1 13.04)\t38.5 (\u00B1 12.16)\t0.573",
            paragraphText(paragraphs[0])
        )
    }

    @Test
    fun sameBaselineLargerFontOnRightStaysAfterLeftSegment() {
        val words = listOf(
            wordWithTop("Label", 50f, 100f, 100f, top = 90f, fontSize = 10f),
            wordWithTop("Value", 150f, 220f, 100f, top = 84f, fontSize = 16f)
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            allowColumns = false
        )
        val paragraphs = blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        assertEquals(1, paragraphs.size)
        assertEquals("Label\tValue", paragraphText(paragraphs[0]))
    }

    @Test
    fun spanningTableBandEmitsRowsInSourceOrder() {
        val columns = listOf(
            54f to 92f,
            110f to 140f,
            165f to 195f,
            220f to 250f,
            275f to 300f,
            330f to 360f,
            385f to 415f,
            440f to 470f,
            495f to 525f,
            535f to 560f
        )
        val words = mutableListOf<PdfWord>()
        val headerCells = listOf("C1", "C2", "C3", "C4", "C5", "C6", "C7", "C8", "C9")
        for (index in headerCells.indices) {
            val (left, right) = columns[index + 1]
            words.add(word(headerCells[index], left, right, 100f, fontSize = 9f))
        }
        val rowData = listOf(
            listOf("3d-cube", "25", "27", "29", "3", "0", "1.1", "1.1", "1.2", "2.20x"),
            listOf("3d-morph", "5", "8", "8", "2", "0", "1.6", "1.0", "1.6", "2.86x"),
            listOf("3d-raytrace", "10", "25", "100", "10", "1", "2.5", "4.0", "10.0", "1.18x")
        )
        for ((rowIndex, row) in rowData.withIndex()) {
            val baseline = 112f + rowIndex * 12f
            for (cellIndex in row.indices) {
                val (left, right) = columns[cellIndex]
                words.add(word(row[cellIndex], left, right, baseline, fontSize = 9f))
            }
        }
        val rule = PdfRuleBox(
            rect = PdfRectBox(left = 54f, top = 100.8f, right = 560f, bottom = 101.6f),
            thicknessPt = 0.5f
        )
        for (index in 0 until 4) {
            val baseline = 190f + index * 12f
            words.add(word("Left body $index", 54f, 290f, baseline, fontSize = 9f))
            words.add(word("Right body $index", 330f, 556f, baseline, fontSize = 9f))
        }
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            rules = listOf(rule),
            preserveColumns = true
        )
        val paragraphs = flattenBlocks(blocks)
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val texts = paragraphs.map { paragraphText(it) }
        val headerIndex = texts.indexOfFirst { it.contains("C1") && it.contains("C9") }
        assertTrue("header row should stay on one line: $texts", headerIndex >= 0)
        val expectedRows = rowData.map { it.joinToString("\t") }
        val rowIndices = expectedRows.map { expected ->
            texts.indexOfFirst { it == expected }
        }
        for ((index, expected) in expectedRows.withIndex()) {
            assertTrue(
                "table row should be emitted full-width row-wise: $expected in $texts",
                rowIndices[index] >= 0
            )
        }
        assertTrue(
            "rows should stay in source order: $rowIndices",
            rowIndices[0] < rowIndices[1] && rowIndices[1] < rowIndices[2]
        )
        val ruleIndex = blocks.indexOfFirst { it is DocxBlock.Rule }
        val headerBlockIndex = blocks.indexOfFirst {
            it is DocxBlock.Paragraph && paragraphText(it.paragraph).contains("C1")
        }
        assertTrue("rule missing", ruleIndex >= 0)
        assertTrue("header block missing", headerBlockIndex >= 0)
        assertTrue("header should precede separator rule", headerBlockIndex < ruleIndex)
        val firstRowBlockIndex = blocks.indexOfFirst {
            it is DocxBlock.Paragraph &&
                paragraphText(it.paragraph).startsWith("3d-cube\t")
        }
        assertTrue("first data row block missing", firstRowBlockIndex >= 0)
        assertTrue("rule should separate header from data rows", ruleIndex < firstRowBlockIndex)
        assertFalse(
            "spanning table rows should not be trapped in split column cells",
            blocks.filterIsInstance<DocxBlock.Table>().any { table ->
                table.rows.any { row ->
                    row.cells.any { cell ->
                        cell.blocks.filterIsInstance<DocxBlock.Paragraph>().any {
                            paragraphText(it.paragraph).startsWith("3d-cube")
                        }
                    }
                }
            }
        )
    }

    @Test
    fun wideLowComplexityNonImageVectorBandIsRejected() {
        assertTrue(
            PdfFigureRules.isWideLowComplexityNonImageCluster(
                hasImage = false,
                widthFraction = 540f / 612f,
                boxCount = 6,
                artworkBoxes = 3,
                strokeBoxes = 0,
                complexBoxes = 3
            )
        )
        assertFalse(
            PdfFigureRules.isWideLowComplexityNonImageCluster(
                hasImage = true,
                widthFraction = 540f / 612f,
                boxCount = 6,
                artworkBoxes = 3,
                strokeBoxes = 0,
                complexBoxes = 3
            )
        )
        assertFalse(
            PdfFigureRules.isWideLowComplexityNonImageCluster(
                hasImage = false,
                widthFraction = 0.5f,
                boxCount = 6,
                artworkBoxes = 3,
                strokeBoxes = 0,
                complexBoxes = 3
            )
        )
        assertFalse(
            PdfFigureRules.isWideLowComplexityNonImageCluster(
                hasImage = false,
                widthFraction = 0.9f,
                boxCount = 20,
                artworkBoxes = 10,
                strokeBoxes = 6,
                complexBoxes = 4
            )
        )
    }

    @Test
    fun tinyStrokeOnlyFormGridIsRejected() {
        assertTrue(
            PdfFigureRules.isTinyStrokeOnlyFormGrid(
                hasImage = false,
                areaFraction = 0.0119f,
                boxCount = 10,
                artworkBoxes = 10,
                strokeBoxes = 10,
                complexBoxes = 0
            )
        )
        assertFalse(
            PdfFigureRules.isTinyStrokeOnlyFormGrid(
                hasImage = true,
                areaFraction = 0.0119f,
                boxCount = 10,
                artworkBoxes = 10,
                strokeBoxes = 10,
                complexBoxes = 0
            )
        )
        assertFalse(
            PdfFigureRules.isTinyStrokeOnlyFormGrid(
                hasImage = false,
                areaFraction = 0.0119f,
                boxCount = 2,
                artworkBoxes = 1,
                strokeBoxes = 1,
                complexBoxes = 0
            )
        )
        assertFalse(
            PdfFigureRules.isTinyStrokeOnlyFormGrid(
                hasImage = false,
                areaFraction = 0.03f,
                boxCount = 10,
                artworkBoxes = 10,
                strokeBoxes = 10,
                complexBoxes = 0
            )
        )
    }

    @Test
    fun largeDisplayFontDoesNotInflateRowTolerance() {
        val words = listOf(
            wordWithTop(
                "Form",
                36f,
                52.34f,
                53.14f,
                top = 49.06f,
                fontSize = 7f
            ),
            wordWithTop(
                "W-9",
                56.23f,
                96.21f,
                53.14f,
                top = 38.71f,
                fontSize = 24f,
                fontFamily = "Arial"
            ),
            wordWithTop(
                "(Rev. March 2024)",
                36f,
                92.92f,
                62.56f,
                top = 58.48f,
                fontSize = 7f
            )
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            allowColumns = false
        )
        val paragraphs = blocks
            .filterIsInstance<DocxBlock.Paragraph>()
            .map { it.paragraph }
        val texts = paragraphs.map { paragraphText(it) }
        assertTrue("Form W-9 row missing: $texts", texts.any { it.contains("Form W-9") })
        assertTrue(
            "revision line must not join the display word: $texts",
            texts.any { it.contains("(Rev. March 2024)") && !it.contains("W-9") }
        )
        assertFalse(
            "display word must not become a subscript: $texts",
            texts.any { it.contains("Form(Rev") || it.contains("W-9(Rev") }
        )
        val revisionRun = paragraphs.flatMap { it.runs }
            .firstOrNull { it.text.contains("Rev. March") }
        assertTrue("revision run missing", revisionRun != null)
        assertNull(revisionRun!!.positionHalfPoints)
    }

    @Test
    fun overlappingWordsFromDistinctBaselinesGetSeparator() {
        val words = listOf(
            wordWithTop("there", 50f, 80f, 100f, top = 91f),
            wordWithTop("quester", 50f, 90f, 108f, top = 99f)
        )
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            allowColumns = false
        )
        val text = blocks.filterIsInstance<DocxBlock.Paragraph>()
            .joinToString(" ") { paragraphText(it.paragraph) }
        assertTrue("distinct source lines need a separator: $text", text.contains("there quester"))
        assertFalse("overlapping source lines must not concatenate: $text", text.contains("therequester"))
    }

    @Test
    fun rotatedTextIsSeparatedFromHorizontalSentence() {
        val horizontal = wordWithTop("Give form to the", 100f, 200f, 100f, top = 91f)
        val rotated = PdfWord(
            run = DocxRun(
                text = "See Specific Instructions on page 3.",
                sizePt = 8f,
                fontFamily = "Times New Roman"
            ),
            leftPt = 105f,
            rightPt = 113f,
            baselineY = 135f,
            topY = 90f,
            bottomY = 135f,
            fontSizePt = 8f,
            rotated = true
        )
        val blocks = PdfPageLayout.buildBlocks(
            listOf(horizontal, rotated),
            emptyList(),
            pageWidth,
            pageHeight,
            allowColumns = false
        )
        val texts = blocks.filterIsInstance<DocxBlock.Paragraph>()
            .map { paragraphText(it.paragraph) }
        assertTrue("horizontal line missing: $texts", texts.any { it == "Give form to the" })
        assertTrue(
            "rotated text missing: $texts",
            texts.any { it.contains("See Specific Instructions on page 3.") }
        )
        assertFalse(
            "rotated text must not inline into horizontal sentence: $texts",
            texts.any { it.contains("theSee") || it.contains("the See Specific") }
        )
    }

    @Test
    fun rotatedWordInsideExclusionRectIsDropped() {
        val rotated = PdfWord(
            run = DocxRun(text = "Red Sea", sizePt = 8f, fontFamily = "Times New Roman"),
            leftPt = 250f,
            rightPt = 270f,
            baselineY = 240f,
            topY = 220f,
            bottomY = 240f,
            fontSizePt = 8f,
            rotated = true
        )
        val exclusion = PdfRectBox(left = 200f, top = 200f, right = 300f, bottom = 300f)
        val blocks = PdfPageLayout.buildBlocks(
            listOf(rotated),
            emptyList(),
            pageWidth,
            pageHeight,
            exclusionRects = listOf(exclusion),
            allowColumns = false
        )
        assertTrue(
            "rotated map label inside figure rect must be dropped",
            blocks.isEmpty()
        )
    }

    @Test
    fun sidebarGutterOutsideCenterSearchRangeIsDetected() {
        val words = mutableListOf<PdfWord>()
        for (index in 0 until 12) {
            val baseline = 100f + index * 12f
            words.add(
                word(
                    "Sidebar $index",
                    36f,
                    154f,
                    baseline,
                    fontSize = 9f
                )
            )
            words.add(
                word(
                    "Main body text $index",
                    166f,
                    560f,
                    baseline,
                    fontSize = 9f
                )
            )
        }
        val blocks = PdfPageLayout.buildBlocks(
            words,
            emptyList(),
            pageWidth,
            pageHeight,
            preserveColumns = true
        )
        val tables = blocks.filterIsInstance<DocxBlock.Table>()
        assertTrue("expected preserved sidebar/main column table", tables.isNotEmpty())
        val table = tables.first()
        assertEquals(3, table.columnWidthsTwips.size)
        assertTrue(
            "sidebar column should be narrower than main: ${table.columnWidthsTwips}",
            table.columnWidthsTwips[0] < table.columnWidthsTwips[2]
        )
    }

    @Test
    fun firstPageOnlyHeaderDecorationBelowTopMarginUsesFirstPageHeader() {
        assertTrue(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 1,
                documentPageCount = 14,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = false,
                decorationBottomPt = 82f,
                topMarginPt = 38f
            )
        )
    }

    @Test
    fun headerDecorationWithNextSectionHeaderStaysInSectionHeader() {
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 1,
                documentPageCount = 23,
                nextSectionDefinesHeader = true,
                repeatsOnOtherPages = false,
                decorationBottomPt = 120f,
                topMarginPt = 40f
            )
        )
    }

    @Test
    fun repeatingHeaderDecorationStaysInSectionHeader() {
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 1,
                documentPageCount = 23,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = true,
                decorationBottomPt = 120f,
                topMarginPt = 40f
            )
        )
    }

    @Test
    fun headerMarginConfinedLogoKeepsExistingHeaderPlacement() {
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 1,
                documentPageCount = 6,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = false,
                decorationBottomPt = 60f,
                topMarginPt = 80f
            )
        )
    }

    @Test
    fun singlePageDocumentHeaderDecorationKeepsExistingPlacement() {
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 1,
                documentPageCount = 1,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = false,
                decorationBottomPt = 120f,
                topMarginPt = 40f
            )
        )
    }

    @Test
    fun multiPageOrLaterSectionDecorationsAreNotTreatedAsFirstPageOnly() {
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = true,
                firstSectionPageCount = 2,
                documentPageCount = 14,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = false,
                decorationBottomPt = 120f,
                topMarginPt = 40f
            )
        )
        assertFalse(
            PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                startsOnFirstPage = false,
                firstSectionPageCount = 1,
                documentPageCount = 14,
                nextSectionDefinesHeader = false,
                repeatsOnOtherPages = false,
                decorationBottomPt = 120f,
                topMarginPt = 40f
            )
        )
    }
}

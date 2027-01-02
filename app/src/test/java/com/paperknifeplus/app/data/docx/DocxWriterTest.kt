package com.paperknifeplus.app.data.docx

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class DocxWriterTest {

    @Test
    fun writesLandscapePackageWithStyledTextImagesAndPageBreak() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01
        )

        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(
                                DocxRun(
                                    text = "A & B <tag> \"quote\"",
                                    bold = true,
                                    italic = true,
                                    sizePt = 14f,
                                    fontFamily = "Roboto"
                                )
                            )
                        ),
                        DocxParagraph(runs = listOf(DocxRun(text = ""))),
                        DocxParagraph(runs = emptyList())
                    ),
                    images = listOf(
                        DocxImage(
                            bytes = jpgBytes,
                            extension = "jpg",
                            widthEmu = 914400L,
                            heightEmu = 457200L
                        ),
                        DocxImage(
                            bytes = pngBytes,
                            extension = "png",
                            widthEmu = 1828800L,
                            heightEmu = 914400L
                        )
                    )
                ),
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(runs = listOf(DocxRun(text = "Second page")))
                    )
                )
            ),
            pageWidthTwips = 16838,
            pageHeightTwips = 11906,
            landscape = true
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        val requiredEntries = listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "word/document.xml",
            "word/styles.xml",
            "word/_rels/document.xml.rels",
            "word/media/image1.jpg",
            "word/media/image2.png"
        )
        for (name in requiredEntries) {
            assertTrue("Missing entry: $name", entries.containsKey(name))
            assertNotNull(entries[name])
        }

        val mediaJpg = entries["word/media/image1.jpg"]
        val mediaPng = entries["word/media/image2.png"]
        assertNotNull(mediaJpg)
        assertNotNull(mediaPng)
        assertArrayEquals(jpgBytes, mediaJpg!!)
        assertArrayEquals(pngBytes, mediaPng!!)

        val xmlEntries = listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "word/document.xml",
            "word/styles.xml",
            "word/_rels/document.xml.rels"
        )
        for (name in xmlEntries) {
            val bytes = entries[name]
            assertNotNull("Missing XML entry: $name", bytes)
            parseXml(bytes!!)
        }

        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        assertTrue(documentXml.contains("A &amp; B &lt;tag&gt; &quot;quote&quot;"))
        assertTrue(documentXml.contains("<w:b/>"))
        assertTrue(documentXml.contains("<w:i/>"))
        assertTrue(documentXml.contains("<w:sz w:val=\"28\"/>"))
        assertTrue(documentXml.contains("<w:rFonts w:ascii=\"Roboto\""))
        assertTrue(documentXml.contains("<w:p/>"))
        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr><w:pageBreakBefore/></w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Second page</w:t></w:r></w:p>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<w:pgSz w:w=\"16838\" w:h=\"11906\" w:orient=\"landscape\"/>"
            )
        )
        assertTrue(documentXml.contains("<w:pgMar w:top=\"1440\""))
        assertTrue(documentXml.contains("<a:blip r:embed=\"rId1\"/>"))
        assertTrue(documentXml.contains("<a:blip r:embed=\"rId2\"/>"))
        assertTrue(documentXml.contains("<w:t xml:space=\"preserve\">Second page</w:t>"))

        val relsXml = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        assertTrue(relsXml.contains("Id=\"rId1\""))
        assertTrue(relsXml.contains("Target=\"media/image1.jpg\""))
        assertTrue(relsXml.contains("Id=\"rId2\""))
        assertTrue(relsXml.contains("Target=\"media/image2.png\""))
        assertTrue(relsXml.contains("Target=\"styles.xml\""))

        val contentTypesXml = String(entries["[Content_Types].xml"]!!, Charsets.UTF_8)
        assertTrue(contentTypesXml.contains("Extension=\"jpg\" ContentType=\"image/jpeg\""))
        assertTrue(contentTypesXml.contains("Extension=\"png\" ContentType=\"image/png\""))
        assertTrue(contentTypesXml.contains("PartName=\"/word/document.xml\""))
        assertTrue(contentTypesXml.contains("PartName=\"/word/styles.xml\""))

        val rootRelsXml = String(entries["_rels/.rels"]!!, Charsets.UTF_8)
        assertTrue(rootRelsXml.contains("Target=\"word/document.xml\""))

        val stylesXml = String(entries["word/styles.xml"]!!, Charsets.UTF_8)
        assertTrue(stylesXml.contains("<w:docDefaults>"))
        assertTrue(stylesXml.contains("w:styleId=\"Normal\""))
        assertTrue(stylesXml.contains("w:default=\"1\""))
        assertTrue(stylesXml.contains("<w:name w:val=\"Normal\"/>"))
    }

    @Test
    fun writesPortraitDocumentWithoutImages() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(runs = listOf(DocxRun(text = "Portrait page")))
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        assertTrue(entries.containsKey("word/document.xml"))
        assertTrue(entries.containsKey("word/styles.xml"))
        assertTrue(entries.containsKey("word/_rels/document.xml.rels"))
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertFalse(entries.keys.any { it.startsWith("word/media/") })

        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertFalse(documentXml.contains("w:orient=\"landscape\""))
        assertTrue(documentXml.contains("<w:pgSz w:w=\"11906\" w:h=\"16838\"/>"))
        assertFalse(documentXml.contains("<w:drawing>"))
        assertFalse(documentXml.contains("r:embed="))
        assertFalse(documentXml.contains("w:type=\"page\""))

        val relsXml = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        parseXml(entries["word/_rels/document.xml.rels"]!!)
        assertFalse(relsXml.contains("media/"))
        assertTrue(relsXml.contains("Target=\"styles.xml\""))

        val contentTypesXml = String(entries["[Content_Types].xml"]!!, Charsets.UTF_8)
        parseXml(entries["[Content_Types].xml"]!!)
        assertFalse(contentTypesXml.contains("Extension=\"jpg\""))
        assertFalse(contentTypesXml.contains("Extension=\"png\""))
    }

    @Test
    fun stripsIllegalXmlControlCharacters() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(
                                DocxRun(text = "keep\u0001this\u0002safe")
                            )
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertFalse(documentXml.contains('\u0001'))
        assertFalse(documentXml.contains('\u0002'))
        assertTrue(documentXml.contains("keepthissafe"))
    }

    @Test
    fun writesParagraphAlignmentIndentSpacing() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Centered")),
                            alignment = DocxAlignment.CENTER
                        ),
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Right spaced")),
                            alignment = DocxAlignment.RIGHT,
                            spaceBeforeTwips = 120,
                            spaceAfterTwips = 240
                        ),
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Justified indented")),
                            alignment = DocxAlignment.JUSTIFY,
                            indentLeftTwips = 720,
                            firstLineIndentTwips = 360
                        ),
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Hanging indent")),
                            indentLeftTwips = 720,
                            firstLineIndentTwips = -360
                        ),
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Plain left"))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Centered</w:t></w:r></w:p>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr>" +
                    "<w:spacing w:before=\"120\" w:after=\"240\"/>" +
                    "<w:jc w:val=\"right\"/>" +
                    "</w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Right spaced</w:t></w:r></w:p>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr>" +
                    "<w:ind w:left=\"720\" w:firstLine=\"360\"/>" +
                    "<w:jc w:val=\"both\"/>" +
                    "</w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Justified indented</w:t></w:r></w:p>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr>" +
                    "<w:ind w:left=\"720\" w:hanging=\"360\"/>" +
                    "</w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Hanging indent</w:t></w:r></w:p>"
            )
        )

        val plainParagraph =
            "<w:p><w:r><w:t xml:space=\"preserve\">Plain left</w:t></w:r></w:p>"
        assertTrue(documentXml.contains(plainParagraph))
        // The plain left paragraph must have no paragraph properties and no alignment.
        val plainIndex = documentXml.indexOf("Plain left")
        assertTrue(plainIndex > 0)
        val beforePlain = documentXml.substring(0, plainIndex)
        val lastParagraphStart = beforePlain.lastIndexOf("<w:p>")
        assertTrue(lastParagraphStart >= 0)
        val plainParagraphXml = documentXml.substring(lastParagraphStart).substringBefore("</w:p>")
        assertFalse(plainParagraphXml.contains("<w:pPr>"))
        assertFalse(plainParagraphXml.contains("w:jc"))
    }

    @Test
    fun writesMixedParagraphAndImageBlocksInReadingOrder() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Before image")))
                        ),
                        DocxBlock.Image(image),
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "After image")))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val mediaJpg = entries["word/media/image1.jpg"]
        assertNotNull(mediaJpg)
        assertArrayEquals(jpgBytes, mediaJpg!!)

        val relsXml = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        assertTrue(relsXml.contains("Target=\"media/image1.jpg\""))
        val contentTypesXml = String(entries["[Content_Types].xml"]!!, Charsets.UTF_8)
        assertTrue(contentTypesXml.contains("Extension=\"jpg\" ContentType=\"image/jpeg\""))

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val beforeIndex = documentXml.indexOf("Before image")
        val drawingIndex = documentXml.indexOf("<w:drawing>")
        val afterIndex = documentXml.indexOf("After image")
        assertTrue("before paragraph missing", beforeIndex >= 0)
        assertTrue("drawing missing", drawingIndex >= 0)
        assertTrue("after paragraph missing", afterIndex >= 0)
        assertTrue("before paragraph should precede image", beforeIndex < drawingIndex)
        assertTrue("image should precede after paragraph", drawingIndex < afterIndex)
    }

    @Test
    fun writesPerSideMargins() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(runs = listOf(DocxRun(text = "Margins")))
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false,
            margins = DocxMargins(
                topTwips = 1440,
                rightTwips = 1120,
                bottomTwips = 1320,
                leftTwips = 1080
            )
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(
            documentXml.contains(
                "<w:pgMar w:top=\"1440\" w:right=\"1120\" w:bottom=\"1320\" w:left=\"1080\"" +
                    " w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>"
            )
        )
    }

    @Test
    fun writesParagraphLineSpacing() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Exact spacing")),
                            lineSpacingTwips = 200,
                            lineSpacingRule = DocxLineRule.EXACT
                        ),
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "At least spacing")),
                            lineSpacingTwips = 240,
                            lineSpacingRule = DocxLineRule.AT_LEAST
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(documentXml.contains("w:line=\"200\" w:lineRule=\"exact\""))
        assertTrue(documentXml.contains("w:line=\"240\" w:lineRule=\"atLeast\""))
    }

    @Test
    fun writesRuleBlockInOrder() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Before")))
                        ),
                        DocxBlock.Rule(thicknessPt = 0.7f),
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "After")))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val beforeIndex = documentXml.indexOf("Before")
        val pBdrIndex = documentXml.indexOf("<w:pBdr>")
        val spacingIndex = documentXml.indexOf(
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>"
        )
        val afterIndex = documentXml.indexOf("After")
        assertTrue("Before paragraph missing", beforeIndex >= 0)
        assertTrue("pBdr missing", pBdrIndex >= 0)
        assertTrue("rule spacing missing", spacingIndex >= 0)
        assertTrue("After paragraph missing", afterIndex >= 0)
        assertTrue("Before should precede rule", beforeIndex < pBdrIndex)
        assertTrue("pBdr should precede spacing", pBdrIndex < spacingIndex)
        assertTrue("spacing should precede After", spacingIndex < afterIndex)
        assertTrue(
            documentXml.contains(
                "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" " +
                    "w:color=\"auto\"/></w:pBdr>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr><w:pBdr>"
            )
        )
        assertFalse(documentXml.contains("<w:drawing>"))
    }

    @Test
    fun writesRuleSpaceBefore() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Before spaced rule")))
                        ),
                        DocxBlock.Rule(
                            thicknessPt = 0.8f,
                            indentLeftTwips = 120,
                            indentRightTwips = 240,
                            spaceBeforeTwips = 360
                        ),
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "After spaced rule")))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val beforeIndex = documentXml.indexOf("Before spaced rule")
        val ruleXml = "<w:p><w:pPr><w:pBdr>" +
            "<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"auto\"/>" +
            "</w:pBdr>" +
            "<w:spacing w:before=\"360\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:ind w:left=\"120\" w:right=\"240\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr></w:p>"
        val ruleIndex = documentXml.indexOf(ruleXml)
        val afterIndex = documentXml.indexOf("After spaced rule")
        assertTrue("Before paragraph missing", beforeIndex >= 0)
        assertTrue("spaced rule XML missing", ruleIndex >= 0)
        assertTrue("After paragraph missing", afterIndex >= 0)
        assertTrue("Before should precede rule", beforeIndex < ruleIndex)
        assertTrue("rule should precede After", ruleIndex < afterIndex)
    }

    @Test
    fun writesImageSpaceBeforeAfterKeepNextBeforeJc() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L,
            keepNext = true,
            spaceBeforeTwips = 480
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Caption above image")))
                        ),
                        DocxBlock.Image(image)
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val drawingIndex = documentXml.indexOf("<w:drawing>")
        assertTrue("drawing missing", drawingIndex >= 0)
        val imageParagraphStart = documentXml.lastIndexOf("<w:p>", drawingIndex)
        val imagePPrStart = documentXml.indexOf("<w:pPr>", imageParagraphStart)
        val imagePPrEnd = documentXml.indexOf("</w:pPr>", imagePPrStart)
        assertTrue("image pPr missing", imagePPrStart >= 0 && imagePPrEnd > imagePPrStart)
        val imagePPr = documentXml.substring(imagePPrStart, imagePPrEnd)
        val keepIndex = imagePPr.indexOf("<w:keepNext/>")
        val spacingIndex = imagePPr.indexOf("<w:spacing w:before=\"480\" w:after=\"0\"/>")
        val jcIndex = imagePPr.indexOf("<w:jc w:val=\"center\"/>")
        assertTrue("image keepNext missing: $imagePPr", keepIndex >= 0)
        assertTrue("image spacing missing: $imagePPr", spacingIndex >= 0)
        assertTrue("image jc missing: $imagePPr", jcIndex >= 0)
        assertTrue("image keepNext must precede spacing", keepIndex < spacingIndex)
        assertTrue("image spacing must precede jc", spacingIndex < jcIndex)
    }

    @Test
    fun writesInlineImageLeftIndentAndLeftAlignment() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L,
            keepNext = true,
            spaceBeforeTwips = 120,
            indentLeftTwips = 597
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(DocxBlock.Image(image))
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val drawingIndex = documentXml.indexOf("<w:drawing>")
        assertTrue("drawing missing", drawingIndex >= 0)
        val imageParagraphStart = documentXml.lastIndexOf("<w:p>", drawingIndex)
        val imagePPrStart = documentXml.indexOf("<w:pPr>", imageParagraphStart)
        val imagePPrEnd = documentXml.indexOf("</w:pPr>", imagePPrStart)
        assertTrue("image pPr missing", imagePPrStart >= 0 && imagePPrEnd > imagePPrStart)
        val imagePPr = documentXml.substring(imagePPrStart, imagePPrEnd)
        val keepIndex = imagePPr.indexOf("<w:keepNext/>")
        val spacingIndex = imagePPr.indexOf("<w:spacing w:before=\"120\" w:after=\"0\"/>")
        val indIndex = imagePPr.indexOf("<w:ind w:left=\"597\"/>")
        val jcIndex = imagePPr.indexOf("<w:jc w:val=\"left\"/>")
        assertTrue("image spacing missing: $imagePPr", spacingIndex >= 0)
        assertTrue("image indent missing: $imagePPr", indIndex >= 0)
        assertTrue("image left jc missing: $imagePPr", jcIndex >= 0)
        assertFalse("centered jc unexpected: $imagePPr", imagePPr.contains("w:val=\"center\""))
        assertTrue("keepNext must precede spacing", keepIndex < spacingIndex)
        assertTrue("spacing must precede indent", spacingIndex < indIndex)
        assertTrue("indent must precede jc", indIndex < jcIndex)
    }

    @Test
    fun writesRunLineBreaksAndTabs() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "line1\nline2\tX"))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(
            documentXml.contains(
                "<w:t xml:space=\"preserve\">line1</w:t>" +
                    "<w:br/>" +
                    "<w:t xml:space=\"preserve\">line2</w:t>" +
                    "<w:tab/>" +
                    "<w:t xml:space=\"preserve\">X</w:t>"
            )
        )
        val textNodes = parsed.getElementsByTagNameNS(
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "t"
        )
        for (i in 0 until textNodes.length) {
            val content = textNodes.item(i).textContent ?: ""
            assertFalse("w:t must not contain newline", content.contains('\n'))
            assertFalse("w:t must not contain carriage return", content.contains('\r'))
        }
    }

    @Test
    fun writesColumnSectionsAndColumnBreak() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Title")))
                        ),
                        DocxBlock.ColumnsStart(
                            DocxColumns(count = 2, spaceTwips = 480)
                        ),
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Left column")))
                        ),
                        DocxBlock.ColumnBreak,
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Right column")))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)

        val sectPrNodes = parsed.getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("Expected two sectPr elements", 2, sectPrNodes.length)

        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        assertEquals("Expected exactly four paragraphs", 4, paragraphs.size)
        assertEquals("Title", paragraphs[0].textContent)
        assertEquals("Left column", paragraphs[1].textContent)
        assertEquals("", paragraphs[2].textContent)
        assertEquals("Right column", paragraphs[3].textContent)

        val title = paragraphs[0]
        val titleSectPrs = title.getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("Title paragraph should carry the first sectPr", 1, titleSectPrs.length)
        val titleSectPr = titleSectPrs.item(0) as Element
        assertEquals(0, titleSectPr.getElementsByTagNameNS(NS_W, "type").length)
        assertEquals(0, titleSectPr.getElementsByTagNameNS(NS_W, "cols").length)

        val finalSectPr = directChildren(body, "sectPr").single()
        val type = finalSectPr.getElementsByTagNameNS(NS_W, "type").item(0) as Element
        assertEquals("continuous", type.getAttributeNS(NS_W, "val"))
        val cols = finalSectPr.getElementsByTagNameNS(NS_W, "cols").item(0) as Element
        assertEquals("2", cols.getAttributeNS(NS_W, "num"))
        assertEquals("480", cols.getAttributeNS(NS_W, "space"))

        assertEquals(0, columnBreakCount(paragraphs[1]))
        assertEquals(1, columnBreakCount(paragraphs[2]))
        assertEquals(0, columnBreakCount(paragraphs[3]))
        assertColumnBreakParagraph(paragraphs[2])

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val leftIndex = documentXml.indexOf("Left column")
        val breakIndex = documentXml.indexOf(COLUMN_BREAK_PARAGRAPH)
        val rightIndex = documentXml.indexOf("Right column")
        assertTrue("column break paragraph missing", breakIndex >= 0)
        assertTrue("Left should precede column break", leftIndex >= 0 && leftIndex < breakIndex)
        assertTrue("column break should precede Right", rightIndex > breakIndex)
    }

    @Test
    fun writesExplicitColumnWidths() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "A")))
                        ),
                        DocxBlock.ColumnsStart(
                            DocxColumns(
                                count = 2,
                                spaceTwips = 480,
                                columnWidthsTwips = listOf(4200, 4200)
                            )
                        ),
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "B")))
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)

        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val finalSectPr = directChildren(body, "sectPr").single()
        val cols = finalSectPr.getElementsByTagNameNS(NS_W, "cols").item(0) as Element
        assertEquals("0", cols.getAttributeNS(NS_W, "equalWidth"))
        assertEquals("2", cols.getAttributeNS(NS_W, "num"))
        val colElements = cols.getElementsByTagNameNS(NS_W, "col")
        assertEquals(2, colElements.length)
        for (i in 0 until colElements.length) {
            val col = colElements.item(i) as Element
            assertEquals("4200", col.getAttributeNS(NS_W, "w"))
            assertEquals("480", col.getAttributeNS(NS_W, "space"))
        }
        assertEquals(2, Regex("<w:col w:w=\"4200\" w:space=\"480\"/>").findAll(documentXml).count())
    }

    @Test
    fun writesColumnBreakBeforeImage() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Left of image")))
                        ),
                        DocxBlock.ColumnBreak,
                        DocxBlock.Image(image)
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        assertNotNull(entries["word/media/image1.jpg"])
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)

        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        assertEquals(3, paragraphs.size)
        val leftParagraph = paragraphs[0]
        val breakParagraph = paragraphs[1]
        val imageParagraph = paragraphs[2]
        assertEquals("Left of image", leftParagraph.textContent)
        assertEquals("", breakParagraph.textContent)
        assertEquals(0, columnBreakCount(leftParagraph))
        assertEquals(1, columnBreakCount(breakParagraph))
        assertColumnBreakParagraph(breakParagraph)
        assertEquals(0, columnBreakCount(imageParagraph))
        assertEquals(1, imageParagraph.getElementsByTagNameNS(NS_W, "drawing").length)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val leftIndex = documentXml.indexOf("Left of image")
        val breakIndex = documentXml.indexOf(COLUMN_BREAK_PARAGRAPH)
        val drawingIndex = documentXml.indexOf("<w:drawing>")
        assertTrue("column break paragraph missing", breakIndex >= 0)
        assertTrue("Left should precede column break", leftIndex < breakIndex)
        assertTrue("column break should precede image", breakIndex < drawingIndex)
    }

    @Test
    fun columnBreakStaysOutOfNextParagraphWithSpaceBefore() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Left")))
                        ),
                        DocxBlock.ColumnBreak,
                        DocxBlock.Paragraph(
                            DocxParagraph(
                                runs = listOf(DocxRun(text = "Right")),
                                spaceBeforeTwips = 1200
                            )
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)

        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        assertEquals(3, paragraphs.size)
        assertEquals("Left", paragraphs[0].textContent)
        assertEquals("", paragraphs[1].textContent)
        assertEquals("Right", paragraphs[2].textContent)
        assertEquals(0, columnBreakCount(paragraphs[0]))
        assertEquals(1, columnBreakCount(paragraphs[1]))
        assertEquals(0, columnBreakCount(paragraphs[2]))
        assertEquals(1, columnBreakCount(body))
        assertColumnBreakParagraph(paragraphs[1])

        val leftIndex = documentXml.indexOf("Left")
        val breakIndex = documentXml.indexOf(COLUMN_BREAK_PARAGRAPH)
        val rightIndex = documentXml.indexOf("Right")
        assertTrue("column break paragraph missing", breakIndex >= 0)
        assertTrue("Left should precede column break", leftIndex < breakIndex)
        assertTrue("column break should precede Right", breakIndex < rightIndex)

        val rightStart = documentXml.lastIndexOf("<w:p>", rightIndex)
        val rightEnd = documentXml.indexOf("</w:p>", rightIndex) + "</w:p>".length
        val rightXml = documentXml.substring(rightStart, rightEnd)
        assertTrue(
            "Right paragraph should keep spaceBefore: $rightXml",
            rightXml.contains("<w:spacing w:before=\"1200\"")
        )
        assertFalse(
            "Right paragraph must not contain column break: $rightXml",
            rightXml.contains("w:type=\"column\"")
        )
    }

    @Test
    fun writesRunCharacterSpacingInOrder() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(
                                DocxRun(
                                    text = "tight",
                                    sizePt = 9f,
                                    fontFamily = "Times New Roman",
                                    charSpacingTwips = -2
                                )
                            )
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val rPrStart = documentXml.indexOf("<w:rPr>")
        val rPrEnd = documentXml.indexOf("</w:rPr>")
        assertTrue("rPr missing", rPrStart >= 0 && rPrEnd > rPrStart)
        val rPr = documentXml.substring(rPrStart, rPrEnd)
        val spacingIndex = rPr.indexOf("<w:spacing w:val=\"-2\"/>")
        val sizeIndex = rPr.indexOf("<w:sz ")
        assertTrue("spacing missing: $rPr", spacingIndex >= 0)
        assertTrue("sz missing: $rPr", sizeIndex >= 0)
        assertTrue("spacing must precede sz", spacingIndex < sizeIndex)
        assertTrue(
            documentXml.contains(
                "<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\"/>" +
                    "<w:spacing w:val=\"-2\"/><w:sz w:val=\"18\"/><w:szCs w:val=\"18\"/></w:rPr>"
            )
        )
    }

    @Test
    fun writesSuperscriptAndSubscriptRuns() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(
                                DocxRun(
                                    text = "2",
                                    bold = true,
                                    sizePt = 6f,
                                    vertAlign = DocxVertAlign.SUPERSCRIPT
                                ),
                                DocxRun(
                                    text = "n",
                                    sizePt = 6f,
                                    vertAlign = DocxVertAlign.SUBSCRIPT
                                ),
                                DocxRun(text = "plain", sizePt = 11f)
                            )
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val superscript = "<w:vertAlign w:val=\"superscript\"/>"
        val subscript = "<w:vertAlign w:val=\"subscript\"/>"
        assertTrue(
            "superscript must follow szCs: $documentXml",
            documentXml.contains(
                "<w:b/><w:sz w:val=\"12\"/><w:szCs w:val=\"12\"/>" +
                    "$superscript</w:rPr>"
            )
        )
        assertTrue(
            "subscript must follow szCs: $documentXml",
            documentXml.contains(
                "<w:sz w:val=\"12\"/><w:szCs w:val=\"12\"/>" +
                    "$subscript</w:rPr>"
            )
        )
        assertTrue(
            "plain run must not carry vertAlign: $documentXml",
            documentXml.contains(
                "<w:rPr><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr>" +
                    "<w:t xml:space=\"preserve\">plain</w:t>"
            )
        )
        assertEquals(
            2,
            Regex("<w:vertAlign ").findAll(documentXml).count()
        )
    }

    @Test
    fun writesPositionHalfPointsBeforeSize() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(
                                DocxRun(
                                    text = "2",
                                    sizePt = 6f,
                                    positionHalfPoints = 8
                                ),
                                DocxRun(text = "plain", sizePt = 11f)
                            )
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val positionIndex = documentXml.indexOf("<w:position w:val=\"8\"/>")
        val sizeIndex = documentXml.indexOf("<w:sz w:val=\"12\"/>")
        assertTrue("position missing: $documentXml", positionIndex >= 0)
        assertTrue("sz missing: $documentXml", sizeIndex >= 0)
        assertTrue("position must precede sz", positionIndex < sizeIndex)
        assertTrue(
            "position must be emitted before size: $documentXml",
            documentXml.contains(
                "<w:rPr><w:position w:val=\"8\"/>" +
                    "<w:sz w:val=\"12\"/><w:szCs w:val=\"12\"/></w:rPr>"
            )
        )
        assertTrue(
            "plain run must not carry position: $documentXml",
            documentXml.contains(
                "<w:rPr><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr>" +
                    "<w:t xml:space=\"preserve\">plain</w:t>"
            )
        )
        assertEquals(
            1,
            Regex("<w:position ").findAll(documentXml).count()
        )
    }

    @Test
    fun writesKeepNextAndKeepLinesBeforeOtherPPrProperties() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L,
            keepNext = true
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(
                                runs = listOf(DocxRun(text = "Caption")),
                                alignment = DocxAlignment.CENTER,
                                keepLines = true
                            )
                        ),
                        DocxBlock.Paragraph(
                            DocxParagraph(
                                runs = listOf(DocxRun(text = "Heading")),
                                alignment = DocxAlignment.CENTER,
                                spaceBeforeTwips = 120,
                                indentLeftTwips = 720,
                                keepNext = true,
                                keepLines = true
                            )
                        ),
                        DocxBlock.Paragraph(
                            DocxParagraph(
                                runs = emptyList(),
                                keepNext = true
                            )
                        ),
                        DocxBlock.Image(image)
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)

        val captionPPr = pPrXml(documentXml, "Caption")
        assertTrue("keepLines missing: $captionPPr", captionPPr.contains("<w:keepLines/>"))
        assertFalse("keepNext unexpected: $captionPPr", captionPPr.contains("<w:keepNext/>"))
        val captionKeep = captionPPr.indexOf("<w:keepLines/>")
        val captionJc = captionPPr.indexOf("<w:jc")
        assertTrue("keepLines must precede jc", captionKeep >= 0 && captionJc > captionKeep)

        val headingPPr = pPrXml(documentXml, "Heading")
        assertTrue(
            "keep flags missing: $headingPPr",
            headingPPr.contains("<w:keepNext/><w:keepLines/>")
        )
        val keepNextIndex = headingPPr.indexOf("<w:keepNext/>")
        val keepLinesIndex = headingPPr.indexOf("<w:keepLines/>")
        val spacingIndex = headingPPr.indexOf("<w:spacing")
        val indIndex = headingPPr.indexOf("<w:ind")
        val jcIndex = headingPPr.indexOf("<w:jc")
        assertTrue("spacing missing: $headingPPr", spacingIndex >= 0)
        assertTrue("ind missing: $headingPPr", indIndex >= 0)
        assertTrue("jc missing: $headingPPr", jcIndex >= 0)
        assertTrue("keepNext must precede spacing", keepNextIndex < spacingIndex)
        assertTrue("keepLines must precede spacing", keepLinesIndex < spacingIndex)
        assertTrue("keepNext must precede ind", keepNextIndex < indIndex)
        assertTrue("keepLines must precede ind", keepLinesIndex < indIndex)
        assertTrue("keepNext must precede jc", keepNextIndex < jcIndex)
        assertTrue("keepLines must precede jc", keepLinesIndex < jcIndex)

        assertTrue(
            documentXml.contains("<w:p><w:pPr><w:keepNext/></w:pPr></w:p>")
        )

        val drawingIndex = documentXml.indexOf("<w:drawing>")
        assertTrue("drawing missing", drawingIndex >= 0)
        val imageParagraphStart = documentXml.lastIndexOf("<w:p>", drawingIndex)
        val imagePPrStart = documentXml.indexOf("<w:pPr>", imageParagraphStart)
        val imagePPrEnd = documentXml.indexOf("</w:pPr>", imagePPrStart)
        assertTrue("image pPr missing", imagePPrStart >= 0 && imagePPrEnd > imagePPrStart)
        val imagePPr = documentXml.substring(imagePPrStart, imagePPrEnd)
        val imageKeep = imagePPr.indexOf("<w:keepNext/>")
        val imageJc = imagePPr.indexOf("<w:jc w:val=\"center\"/>")
        assertTrue("image keepNext missing: $imagePPr", imageKeep >= 0)
        assertTrue("image jc missing: $imagePPr", imageJc >= 0)
        assertTrue("image keepNext must precede jc", imageKeep < imageJc)
    }

    @Test
    fun writesAnchoredImageWithPageOffsets() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 1_270_000L,
            heightEmu = 635_000L,
            anchorXTwips = 1000,
            anchorYTwips = 2000
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "P")))
                        ),
                        DocxBlock.Image(image)
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(documentXml.contains("<wp:anchor"))
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr>" +
                    "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
                    "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
                    "</w:pPr><w:r><w:drawing><wp:anchor"
            )
        )
        assertTrue(
            documentXml.contains(
                "<wp:positionH relativeFrom=\"page\"><wp:posOffset>635000</wp:posOffset></wp:positionH>"
            )
        )
        assertTrue(
            documentXml.contains(
                "<wp:positionV relativeFrom=\"page\"><wp:posOffset>1270000</wp:posOffset></wp:positionV>"
            )
        )
        assertTrue(documentXml.contains("<wp:wrapNone/>"))
        assertFalse(documentXml.contains("<wp:inline"))

        val mediaJpg = entries["word/media/image1.jpg"]
        assertNotNull(mediaJpg)
        assertArrayEquals(jpgBytes, mediaJpg!!)
        val relsXml = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        parseXml(entries["word/_rels/document.xml.rels"]!!)
        assertTrue(relsXml.contains("Target=\"media/image1.jpg\""))
    }

    @Test
    fun writesPerPageSetupSectionsForMixedOrientation() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Portrait page")))
                        )
                    ),
                    pageSetup = DocxPageSetup(
                        pageWidthTwips = 12240,
                        pageHeightTwips = 15840,
                        landscape = false,
                        margins = DocxMargins(1440, 1080, 1440, 1440)
                    )
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Landscape page")))
                        )
                    ),
                    pageSetup = DocxPageSetup(
                        pageWidthTwips = 15840,
                        pageHeightTwips = 12240,
                        landscape = true,
                        margins = DocxMargins(1200, 1300, 1400, 1500)
                    )
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val parsed = parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)

        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
        assertTrue(documentXml.contains("Portrait page"))
        assertTrue(documentXml.contains("Landscape page"))
        val portraitIndex = documentXml.indexOf("Portrait page")
        val landscapeIndex = documentXml.indexOf("Landscape page")
        assertTrue(portraitIndex >= 0 && landscapeIndex > portraitIndex)

        val sectPrNodes = parsed.getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("Expected two sectPr elements", 2, sectPrNodes.length)

        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        assertEquals(2, paragraphs.size)
        assertEquals("Portrait page", paragraphs[0].textContent)
        assertEquals("Landscape page", paragraphs[1].textContent)

        val page1SectPrs = paragraphs[0].getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("First paragraph should carry the first sectPr", 1, page1SectPrs.length)
        val page1SectPr = page1SectPrs.item(0) as Element
        assertEquals(0, page1SectPr.getElementsByTagNameNS(NS_W, "type").length)
        val page1PgSz = page1SectPr.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("12240", page1PgSz.getAttributeNS(NS_W, "w"))
        assertEquals("15840", page1PgSz.getAttributeNS(NS_W, "h"))
        assertEquals("", page1PgSz.getAttributeNS(NS_W, "orient"))

        val finalSectPr = directChildren(body, "sectPr").single()
        val type = finalSectPr.getElementsByTagNameNS(NS_W, "type").item(0) as Element
        assertEquals("nextPage", type.getAttributeNS(NS_W, "val"))
        val finalPgSz = finalSectPr.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("15840", finalPgSz.getAttributeNS(NS_W, "w"))
        assertEquals("12240", finalPgSz.getAttributeNS(NS_W, "h"))
        assertEquals("landscape", finalPgSz.getAttributeNS(NS_W, "orient"))
        val finalPgMar = finalSectPr.getElementsByTagNameNS(NS_W, "pgMar").item(0) as Element
        assertEquals("1200", finalPgMar.getAttributeNS(NS_W, "top"))
        assertEquals("1300", finalPgMar.getAttributeNS(NS_W, "right"))
        assertEquals("1400", finalPgMar.getAttributeNS(NS_W, "bottom"))
        assertEquals("1500", finalPgMar.getAttributeNS(NS_W, "left"))
    }

    @Test
    fun keepsEmptyPageWithDistinctSetup() {
        val portraitSetup = DocxPageSetup(
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false,
            margins = DocxMargins(1440, 1080, 1440, 1440)
        )
        val landscapeSetup = DocxPageSetup(
            pageWidthTwips = 15840,
            pageHeightTwips = 12240,
            landscape = true,
            margins = DocxMargins(1200, 1300, 1400, 1500)
        )

        val middleBlankDocument = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Portrait before")))
                        )
                    ),
                    pageSetup = portraitSetup
                ),
                DocxPage(
                    blocks = emptyList(),
                    pageSetup = landscapeSetup
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Portrait after")))
                        )
                    ),
                    pageSetup = portraitSetup
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )

        val middleOut = ByteArrayOutputStream()
        DocxWriter.write(middleBlankDocument, middleOut)
        val middleEntries = unzip(middleOut.toByteArray())
        val middleBytes = middleEntries["word/document.xml"]
        assertNotNull(middleBytes)
        val middleParsed = parseXml(middleBytes!!)
        val middleSectPrs = middleParsed.getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("Expected three sectPr elements", 3, middleSectPrs.length)

        val middleBody = middleParsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val middleParagraphs = directChildren(middleBody, "p")
        assertEquals(3, middleParagraphs.size)
        assertEquals("Portrait before", middleParagraphs[0].textContent)
        assertEquals("", middleParagraphs[1].textContent)
        assertEquals("Portrait after", middleParagraphs[2].textContent)

        val firstSectPr = middleSectPrs.item(0) as Element
        assertEquals(0, firstSectPr.getElementsByTagNameNS(NS_W, "type").length)
        val firstPgSz = firstSectPr.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("12240", firstPgSz.getAttributeNS(NS_W, "w"))
        assertEquals("15840", firstPgSz.getAttributeNS(NS_W, "h"))
        assertEquals("", firstPgSz.getAttributeNS(NS_W, "orient"))

        val landscapeSectPr = middleSectPrs.item(1) as Element
        val landscapeType = landscapeSectPr.getElementsByTagNameNS(NS_W, "type").item(0) as Element
        assertEquals("nextPage", landscapeType.getAttributeNS(NS_W, "val"))
        val landscapePgSz = landscapeSectPr.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("15840", landscapePgSz.getAttributeNS(NS_W, "w"))
        assertEquals("12240", landscapePgSz.getAttributeNS(NS_W, "h"))
        assertEquals("landscape", landscapePgSz.getAttributeNS(NS_W, "orient"))

        val lastSectPr = middleSectPrs.item(2) as Element
        val lastType = lastSectPr.getElementsByTagNameNS(NS_W, "type").item(0) as Element
        assertEquals("nextPage", lastType.getAttributeNS(NS_W, "val"))
        val lastPgSz = lastSectPr.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("12240", lastPgSz.getAttributeNS(NS_W, "w"))
        assertEquals("15840", lastPgSz.getAttributeNS(NS_W, "h"))

        val trailingBlankDocument = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Portrait only")))
                        )
                    ),
                    pageSetup = portraitSetup
                ),
                DocxPage(
                    blocks = emptyList(),
                    pageSetup = landscapeSetup
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )

        val trailingOut = ByteArrayOutputStream()
        DocxWriter.write(trailingBlankDocument, trailingOut)
        val trailingEntries = unzip(trailingOut.toByteArray())
        val trailingBytes = trailingEntries["word/document.xml"]
        assertNotNull(trailingBytes)
        val trailingParsed = parseXml(trailingBytes!!)
        val trailingSectPrs = trailingParsed.getElementsByTagNameNS(NS_W, "sectPr")
        assertEquals("Expected two sectPr elements", 2, trailingSectPrs.length)
        val trailingBody = trailingParsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val trailingParagraphs = directChildren(trailingBody, "p")
        assertEquals(1, trailingParagraphs.size)
        assertEquals("Portrait only", trailingParagraphs[0].textContent)
        val trailingLandscape = trailingSectPrs.item(1) as Element
        val trailingType = trailingLandscape.getElementsByTagNameNS(NS_W, "type").item(0) as Element
        assertEquals("nextPage", trailingType.getAttributeNS(NS_W, "val"))
        val trailingPgSz = trailingLandscape.getElementsByTagNameNS(NS_W, "pgSz").item(0) as Element
        assertEquals("15840", trailingPgSz.getAttributeNS(NS_W, "w"))
        assertEquals("12240", trailingPgSz.getAttributeNS(NS_W, "h"))
        assertEquals("landscape", trailingPgSz.getAttributeNS(NS_W, "orient"))
    }

    @Test
    fun writesParagraphTabStopsBeforeSpacing() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "A\tB")),
                            tabStopsTwips = listOf(1920, 3840),
                            spaceBeforeTwips = 120,
                            spaceAfterTwips = 240
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)

        val documentXml = String(documentBytes, Charsets.UTF_8)
        val pPr = pPrXml(documentXml, "A</w:t>")
        val tabsIndex = pPr.indexOf("<w:tabs>")
        val spacingIndex = pPr.indexOf("<w:spacing")
        assertTrue("tabs missing: $pPr", tabsIndex >= 0)
        assertTrue("spacing missing: $pPr", spacingIndex >= 0)
        assertTrue("tabs must precede spacing", tabsIndex < spacingIndex)
        val firstTab = pPr.indexOf("<w:tab w:val=\"left\" w:pos=\"1920\"/>")
        val secondTab = pPr.indexOf("<w:tab w:val=\"left\" w:pos=\"3840\"/>")
        assertTrue("first tab stop missing: $pPr", firstTab >= 0)
        assertTrue("second tab stop missing: $pPr", secondTab >= 0)
        assertTrue("tab stops must be sorted", firstTab < secondTab)
        assertEquals(
            2,
            Regex("<w:tab w:val=\"left\"").findAll(pPr).count()
        )
        val runsXml = documentXml.substringAfter("</w:pPr>").substringBefore("</w:p>")
        assertTrue("run tab missing: $runsXml", runsXml.contains("<w:tab/>"))
    }

    @Test
    fun writesNegativeIndentLeftTwips() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Offset cell")),
                            indentLeftTwips = -240
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        val documentXml = String(documentBytes!!, Charsets.UTF_8)
        val pPr = pPrXml(documentXml, "Offset cell</w:t>")
        assertTrue(
            "negative indent missing: $pPr",
            pPr.contains("<w:ind w:left=\"-240\"/>")
        )
    }

    @Test
    fun writesHangingIndentForNegativeFirstLine() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    paragraphs = listOf(
                        DocxParagraph(
                            runs = listOf(DocxRun(text = "Reference entry")),
                            indentLeftTwips = 335,
                            firstLineIndentTwips = -256
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(
            "hanging indent missing: $documentXml",
            documentXml.contains("<w:ind w:left=\"335\" w:hanging=\"256\"/>")
        )
        assertFalse(
            "negative firstLine must not be emitted: $documentXml",
            documentXml.contains("w:firstLine=\"-")
        )
        assertFalse(
            "firstLine attribute must not coexist with hanging: $documentXml",
            documentXml.contains("w:firstLine=")
        )
    }

    @Test
    fun writesNegativeRuleIndents() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Rule(
                            thicknessPt = 0.6f,
                            indentLeftTwips = -102,
                            indentRightTwips = -90
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)
        assertTrue(
            "negative rule indents missing: $documentXml",
            documentXml.contains("<w:ind w:left=\"-102\" w:right=\"-90\"/>")
        )
    }

    @Test
    fun writesCompactRuleParagraph() {
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Rule(
                            thicknessPt = 0.375f,
                            spaceBeforeTwips = 10,
                            compact = true
                        ),
                        DocxBlock.Rule(
                            thicknessPt = 0.7f,
                            spaceBeforeTwips = 120
                        )
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentBytes = entries["word/document.xml"]
        assertNotNull(documentBytes)
        parseXml(documentBytes!!)
        val documentXml = String(documentBytes, Charsets.UTF_8)
        val compactXml = "<w:p><w:pPr><w:pBdr>" +
            "<w:bottom w:val=\"single\" w:sz=\"3\" w:space=\"0\" w:color=\"auto\"/>" +
            "</w:pBdr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr></w:p>"
        assertTrue(
            "compact rule XML missing: $documentXml",
            documentXml.contains(compactXml)
        )
        val defaultXml = "<w:p><w:pPr><w:pBdr>" +
            "<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"auto\"/>" +
            "</w:pBdr>" +
            "<w:spacing w:before=\"120\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr></w:p>"
        assertTrue(
            "default rule XML missing: $documentXml",
            documentXml.contains(defaultXml)
        )
    }

    @Test
    fun writesHeaderFooterPartsWithPageFieldsAnchorsAndDistances() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val headerImage = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 1_270_000L,
            heightEmu = 635_000L,
            anchorXTwips = 11045,
            anchorYTwips = 11120
        )
        val footerImage = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 635_000L,
            heightEmu = 254_000L,
            anchorXTwips = 1417,
            anchorYTwips = 16300
        )
        val header = DocxHeaderFooter(
            paragraphs = listOf(
                DocxParagraph(
                    runs = listOf(
                        DocxRun(
                            text = "Running Header\tRight",
                            sizePt = 8.5f,
                            fontFamily = "Times New Roman",
                            charSpacingTwips = 2
                        )
                    ),
                    lineSpacingTwips = 199,
                    lineSpacingRule = DocxLineRule.EXACT,
                    tabStopsTwips = listOf(7245)
                )
            ),
            images = listOf(headerImage),
            distanceTwips = 1382
        )
        val footer = DocxHeaderFooter(
            paragraphs = listOf(
                DocxParagraph(
                    runs = listOf(
                        DocxRun(
                            text = "1",
                            sizePt = 10f,
                            fontFamily = "Arial",
                            fieldCode = " PAGE "
                        )
                    ),
                    alignment = DocxAlignment.RIGHT,
                    lineSpacingTwips = 240,
                    lineSpacingRule = DocxLineRule.EXACT,
                    spaceAfterTwips = 1260
                ),
                DocxParagraph(
                    runs = listOf(
                        DocxRun(
                            text = "Sprouts - http://sprouts.aisnet.org/9-37",
                            sizePt = 10f,
                            fontFamily = "Times New Roman"
                        )
                    ),
                    indentLeftTwips = 760,
                    lineSpacingTwips = 240,
                    lineSpacingRule = DocxLineRule.EXACT
                )
            ),
            images = listOf(footerImage),
            distanceTwips = 334,
            pageNumberStart = 1
        )
        val setup = DocxPageSetup(
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false,
            margins = DocxMargins(2049, 1822, 177, 1822)
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Body"))))
                    ),
                    pageSetup = setup,
                    header = header,
                    footer = footer
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())

        val headerXml = String(entries["word/header1.xml"]!!, Charsets.UTF_8)
        val footerXml = String(entries["word/footer1.xml"]!!, Charsets.UTF_8)
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        val documentRels = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        val headerRels = String(entries["word/_rels/header1.xml.rels"]!!, Charsets.UTF_8)
        val footerRels = String(entries["word/_rels/footer1.xml.rels"]!!, Charsets.UTF_8)
        val contentTypes = String(entries["[Content_Types].xml"]!!, Charsets.UTF_8)

        parseXml(entries["word/header1.xml"]!!)
        parseXml(entries["word/footer1.xml"]!!)
        parseXml(entries["word/document.xml"]!!)
        parseXml(entries["word/_rels/document.xml.rels"]!!)
        parseXml(entries["word/_rels/header1.xml.rels"]!!)
        parseXml(entries["word/_rels/footer1.xml.rels"]!!)
        parseXml(entries["[Content_Types].xml"]!!)

        assertTrue(headerXml.contains("<w:hdr "))
        assertTrue(headerXml.contains("<w:tab w:val=\"left\" w:pos=\"7245\"/>"))
        assertTrue(headerXml.contains("<w:spacing w:val=\"2\"/>"))
        assertTrue(headerXml.contains("<w:tab/>"))
        assertTrue(headerXml.contains("<wp:positionH relativeFrom=\"page\">"))
        assertTrue(headerXml.contains("<wp:posOffset>7013575</wp:posOffset>"))
        assertTrue(headerXml.contains("<wp:posOffset>7061200</wp:posOffset>"))
        assertFalse(headerXml.contains("<w:p/>"))

        assertTrue(footerXml.contains("<w:ftr "))
        assertTrue(footerXml.contains("<w:fldChar w:fldCharType=\"begin\"/>"))
        assertTrue(footerXml.contains("<w:instrText xml:space=\"preserve\"> PAGE </w:instrText>"))
        assertTrue(footerXml.contains("<w:fldChar w:fldCharType=\"separate\"/>"))
        assertTrue(footerXml.contains("<w:fldChar w:fldCharType=\"end\"/>"))
        assertTrue(footerXml.contains("<w:t xml:space=\"preserve\">1</w:t>"))
        assertTrue(footerXml.contains("<w:jc w:val=\"right\"/>"))
        assertTrue(footerXml.contains("<w:ind w:left=\"760\"/>"))
        assertTrue(footerXml.contains("<w:spacing w:after=\"1260\" w:line=\"240\" w:lineRule=\"exact\"/>"))
        assertTrue(footerXml.contains("<wp:posOffset>899795</wp:posOffset>"))
        assertTrue(footerXml.contains("<wp:posOffset>10350500</wp:posOffset>"))

        val headerRefIndex = documentXml.indexOf("<w:headerReference")
        val footerRefIndex = documentXml.indexOf("<w:footerReference")
        val pgSzIndex = documentXml.indexOf("<w:pgSz")
        assertTrue(headerRefIndex >= 0 && footerRefIndex > headerRefIndex)
        assertTrue(pgSzIndex > footerRefIndex)
        assertTrue(documentXml.contains("w:type=\"default\" r:id=\"rId2\""))
        assertTrue(documentXml.contains("w:type=\"default\" r:id=\"rId3\""))
        assertTrue(documentXml.contains("w:header=\"1382\""))
        assertTrue(documentXml.contains("w:footer=\"334\""))
        assertTrue(documentXml.contains("<w:pgNumType w:start=\"1\"/>"))
        assertFalse(documentXml.contains("<w:drawing>"))

        assertTrue(documentRels.contains("Target=\"header1.xml\""))
        assertTrue(documentRels.contains("Target=\"footer1.xml\""))
        assertTrue(documentRels.contains("relationships/header"))
        assertTrue(documentRels.contains("relationships/footer"))
        assertFalse(documentRels.contains("media/"))
        assertTrue(headerRels.contains("Target=\"media/image1.jpg\""))
        assertTrue(footerRels.contains("Target=\"media/image2.jpg\""))
        assertTrue(contentTypes.contains(
            "PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\""
        ))
        assertTrue(contentTypes.contains(
            "PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\""
        ))

        val docPrIds = Regex("<wp:docPr id=\"([0-9]+)\"").findAll(headerXml + footerXml)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(2, docPrIds.size)
        assertEquals(docPrIds.toSet().size, docPrIds.size)
    }

    @Test
    fun writesSeparateHeaderPartsWhenPagesCarryDifferentHeaderObjects() {
        val headerA = DocxHeaderFooter(
            paragraphs = listOf(DocxParagraph(runs = listOf(DocxRun(text = "Header A"))))
        )
        val headerB = DocxHeaderFooter(
            paragraphs = listOf(DocxParagraph(runs = listOf(DocxRun(text = "Header B"))))
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page 1"))))
                    ),
                    header = headerA
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page 2"))))
                    ),
                    header = headerB
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val header1 = String(entries["word/header1.xml"]!!, Charsets.UTF_8)
        val header2 = String(entries["word/header2.xml"]!!, Charsets.UTF_8)
        assertTrue(header1.contains("Header A"))
        assertTrue(header2.contains("Header B"))
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        assertEquals(2, Regex("<w:headerReference ").findAll(documentXml).count())
        val parsed = parseXml(entries["word/document.xml"]!!)
        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        assertEquals(2, directChildren(body, "p").size)
        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
    }

    @Test
    fun writesPageBreakBeforeOnImageAndRuleAtPageStarts() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val image = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "One"))))
                    )
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Image(image)
                    )
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Rule(thicknessPt = 0.5f),
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Three"))))
                    )
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 16838,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertEquals(2, Regex("<w:pageBreakBefore/>").findAll(documentXml).count())
        assertTrue(
            documentXml.contains(
                "<w:p><w:pPr><w:pageBreakBefore/><w:jc w:val=\"center\"/></w:pPr>"
            ) ||
                Regex("<w:p><w:pPr><w:pageBreakBefore/><w:spacing[^>]*/><w:jc w:val=\"center\"/></w:pPr>")
                    .containsMatchIn(documentXml)
        )
        assertTrue(
            Regex("<w:p><w:pPr><w:pageBreakBefore/><w:pBdr>").containsMatchIn(documentXml)
        )
        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
        val threeStart = documentXml.indexOf("Three")
        val threeParagraphStart = documentXml.lastIndexOf("<w:p>", threeStart)
        val threeXml = documentXml.substring(threeParagraphStart, threeStart)
        assertFalse(threeXml.contains("<w:pageBreakBefore/>"))
    }

    @Test
    fun writesRightTabRaisedPageFieldAndImageOnlyHeaderParagraph() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val header = DocxHeaderFooter(
            images = listOf(
                DocxImage(
                    bytes = jpgBytes,
                    extension = "jpg",
                    widthEmu = 635_000L,
                    heightEmu = 635_000L,
                    anchorXTwips = 100,
                    anchorYTwips = 200
                )
            )
        )
        val footer = DocxHeaderFooter(
            paragraphs = listOf(
                DocxParagraph(
                    runs = listOf(
                        DocxRun(text = "\t"),
                        DocxRun(text = "Footer text", sizePt = 10f, fontFamily = "Times New Roman"),
                        DocxRun(text = "\t"),
                        DocxRun(
                            text = "1",
                            sizePt = 10f,
                            fontFamily = "Arial",
                            fieldCode = " PAGE ",
                            positionHalfPoints = 150
                        )
                    ),
                    tabStopsTwips = listOf(760),
                    rightTabStopsTwips = listOf(8260),
                    lineSpacingTwips = 240,
                    lineSpacingRule = DocxLineRule.EXACT
                )
            )
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Body")))
                        )
                    ),
                    header = header,
                    footer = footer
                )
            ),
            pageWidthTwips = 11904,
            pageHeightTwips = 16840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val headerXml = String(entries["word/header1.xml"]!!, Charsets.UTF_8)
        val footerXml = String(entries["word/footer1.xml"]!!, Charsets.UTF_8)
        assertTrue(headerXml.contains("w:line=\"20\" w:lineRule=\"exact\""))
        assertFalse(headerXml.contains("w:line=\"1\""))
        assertTrue(footerXml.contains("<w:tab w:val=\"left\" w:pos=\"760\"/>"))
        assertTrue(footerXml.contains("<w:tab w:val=\"right\" w:pos=\"8260\"/>"))
        val fieldIndex = footerXml.indexOf("<w:fldChar w:fldCharType=\"begin\"/>")
        val instrIndex = footerXml.indexOf("<w:instrText xml:space=\"preserve\"> PAGE </w:instrText>")
        val posIndex = footerXml.indexOf("<w:position w:val=\"150\"/>")
        val sizeIndex = footerXml.indexOf("<w:sz w:val=\"20\"/>", fieldIndex)
        assertTrue(fieldIndex >= 0 && instrIndex > fieldIndex)
        assertTrue(posIndex > instrIndex && sizeIndex > posIndex)
    }

    @Test
    fun writesBorderlessFixedWidthTableWithNestedBlocks() {
        val jpgBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val table = DocxBlock.Table(
            columnWidthsTwips = listOf(4800, 460, 4800),
            rows = listOf(
                DocxTableRow(
                    cells = listOf(
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(
                                        runs = listOf(DocxRun(text = "Left cell")),
                                        spaceBeforeTwips = 120
                                    )
                                ),
                                DocxBlock.Image(
                                    DocxImage(
                                        bytes = jpgBytes,
                                        extension = "jpg",
                                        widthEmu = 914400L,
                                        heightEmu = 457200L
                                    )
                                ),
                                DocxBlock.Rule(thicknessPt = 0.5f)
                            ),
                            widthTwips = 4800
                        ),
                        DocxTableCell(blocks = emptyList(), widthTwips = 460),
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Right cell")))
                                )
                            ),
                            widthTwips = 4800
                        )
                    )
                )
            )
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(blocks = listOf(table))
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        val parsed = parseXml(entries["word/document.xml"]!!)
        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val tables = directChildren(body, "tbl")
        assertEquals("expected one table", 1, tables.size)
        val tbl = tables[0]
        val tblPr = directChildren(tbl, "tblPr").single()
        val tblW = directChildren(tblPr, "tblW").single()
        assertEquals("10060", tblW.getAttributeNS(NS_W, "w"))
        assertEquals("dxa", tblW.getAttributeNS(NS_W, "type"))
        assertEquals("fixed", directChildren(tblPr, "tblLayout").single().getAttributeNS(NS_W, "type"))
        val borders = directChildren(tblPr, "tblBorders").single()
        for (edge in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            assertEquals(
                "border $edge should be nil",
                "nil",
                directChildren(borders, edge).single().getAttributeNS(NS_W, "val")
            )
        }
        val cellMar = directChildren(tblPr, "tblCellMar").single()
        for (edge in listOf("top", "left", "bottom", "right")) {
            val margin = directChildren(cellMar, edge).single()
            assertEquals("cell margin $edge width", "0", margin.getAttributeNS(NS_W, "w"))
            assertEquals("cell margin $edge type", "dxa", margin.getAttributeNS(NS_W, "type"))
        }
        val gridCols = directChildren(directChildren(tbl, "tblGrid").single(), "gridCol")
        assertEquals(listOf("4800", "460", "4800"), gridCols.map { it.getAttributeNS(NS_W, "w") })
        val rows = directChildren(tbl, "tr")
        assertEquals(1, rows.size)
        val trPr = directChildren(rows[0], "trPr").single()
        assertEquals(1, directChildren(trPr, "cantSplit").size)
        val cells = directChildren(rows[0], "tc")
        assertEquals(3, cells.size)
        val expectedWidths = listOf("4800", "460", "4800")
        for ((index, tc) in cells.withIndex()) {
            val tcPr = directChildren(tc, "tcPr").single()
            val tcW = directChildren(tcPr, "tcW").single()
            assertEquals(expectedWidths[index], tcW.getAttributeNS(NS_W, "w"))
            assertEquals("dxa", tcW.getAttributeNS(NS_W, "type"))
            val cellMargins = directChildren(tcPr, "tcMar").single()
            for (edge in listOf("top", "left", "bottom", "right")) {
                val margin = directChildren(cellMargins, edge).single()
                assertEquals("cell tcMar $edge width", "0", margin.getAttributeNS(NS_W, "w"))
                assertEquals("cell tcMar $edge type", "dxa", margin.getAttributeNS(NS_W, "type"))
            }
            assertEquals("top", directChildren(tcPr, "vAlign").single().getAttributeNS(NS_W, "val"))
        }
        assertTrue("left cell paragraph missing", documentXml.contains("Left cell"))
        assertTrue("right cell paragraph missing", documentXml.contains("Right cell"))
        assertTrue("nested image drawing missing", documentXml.contains("<w:drawing>"))
        assertTrue("nested rule missing", documentXml.contains("<w:pBdr>"))
        assertTrue("table paragraph spacing missing", documentXml.contains("w:before=\"120\""))
        val relsXml = String(entries["word/_rels/document.xml.rels"]!!, Charsets.UTF_8)
        assertTrue("nested table image relationship missing", relsXml.contains("media/image1.jpg"))
        assertTrue("nested table media file missing", entries.containsKey("word/media/image1.jpg"))
        assertFalse(documentXml.contains("w:type=\"column\""))
    }

    @Test
    fun writesPageBreakBeforeOnFirstTableFirstCellParagraph() {
        val table = DocxBlock.Table(
            columnWidthsTwips = listOf(4800, 460, 4800),
            rows = listOf(
                DocxTableRow(
                    cells = listOf(
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Left page two")))
                                )
                            ),
                            widthTwips = 4800
                        ),
                        DocxTableCell(blocks = emptyList(), widthTwips = 460),
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Right page two")))
                                )
                            ),
                            widthTwips = 4800
                        )
                    )
                )
            )
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Page one")))
                        )
                    )
                ),
                DocxPage(blocks = listOf(table))
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertEquals(
            "expected one pageBreakBefore",
            1,
            Regex("<w:pageBreakBefore/>").findAll(documentXml).count()
        )
        assertTrue(
            "first paragraph in first cell should carry pageBreakBefore",
            Regex(
                "<w:tc><w:tcPr>.*?</w:tcPr>" +
                    "<w:p><w:pPr><w:pageBreakBefore/></w:pPr>" +
                    "<w:r><w:t xml:space=\"preserve\">Left page two</w:t></w:r></w:p>"
            ).containsMatchIn(documentXml)
        )
        val rightIndex = documentXml.indexOf("Right page two")
        val rightParagraphStart = documentXml.lastIndexOf("<w:p>", rightIndex)
        assertFalse(
            "right cell paragraph should not carry pageBreakBefore",
            documentXml.substring(rightParagraphStart, rightIndex).contains("<w:pageBreakBefore/>")
        )
        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
    }

    @Test
    fun doesNotMergeTablesAcrossPageBreak() {
        fun pageTable(leftText: String): DocxBlock.Table {
            return DocxBlock.Table(
                columnWidthsTwips = listOf(4800, 460, 4800),
                rows = listOf(
                    DocxTableRow(
                        cells = listOf(
                            DocxTableCell(
                                blocks = listOf(
                                    DocxBlock.Paragraph(
                                        DocxParagraph(runs = listOf(DocxRun(text = leftText)))
                                    )
                                ),
                                widthTwips = 4800
                            ),
                            DocxTableCell(blocks = emptyList(), widthTwips = 460),
                            DocxTableCell(
                                blocks = listOf(
                                    DocxBlock.Paragraph(
                                        DocxParagraph(runs = listOf(DocxRun(text = "Right $leftText")))
                                    )
                                ),
                                widthTwips = 4800
                            )
                        )
                    )
                )
            )
        }
        val document = DocxDocument(
            pages = listOf(
                DocxPage(blocks = listOf(pageTable("Page one"))),
                DocxPage(blocks = listOf(pageTable("Page two")))
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertEquals(
            "tables across a page break must stay separate",
            2,
            Regex("<w:tbl>").findAll(documentXml).count()
        )
        assertEquals("each table should keep its row", 2, Regex("<w:tr>").findAll(documentXml).count())
        assertEquals(
            "second page table should start on a new page",
            1,
            Regex("<w:pageBreakBefore/>").findAll(documentXml).count()
        )
        assertFalse(documentXml.contains("<w:br w:type=\"page\"/>"))
        assertEquals(
            "small rows should keep cantSplit",
            2,
            Regex("<w:cantSplit/>").findAll(documentXml).count()
        )
    }

    @Test
    fun omitsCantSplitForRowTallerThanPage() {
        val tallParagraph = DocxParagraph(
            runs = listOf(DocxRun(text = "Tall content", sizePt = 11f)),
            lineSpacingTwips = 240,
            wrappedLineCount = 80
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Table(
                            columnWidthsTwips = listOf(5000, 5000),
                            rows = listOf(
                                DocxTableRow(
                                    cells = listOf(
                                        DocxTableCell(
                                            blocks = listOf(
                                                DocxBlock.Paragraph(tallParagraph)
                                            ),
                                            widthTwips = 5000
                                        ),
                                        DocxTableCell(
                                            blocks = listOf(
                                                DocxBlock.Paragraph(
                                                    DocxParagraph(
                                                        runs = listOf(DocxRun(text = "Short"))
                                                    )
                                                )
                                            ),
                                            widthTwips = 5000
                                        )
                                    )
                                )
                            )
                        )
                    ),
                    pageSetup = DocxPageSetup(
                        pageWidthTwips = 12240,
                        pageHeightTwips = 15840,
                        landscape = false,
                        margins = DocxMargins(1440, 1440, 1440, 1440)
                    )
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertEquals(
            "row taller than usable page height must be allowed to split",
            0,
            Regex("<w:cantSplit/>").findAll(documentXml).count()
        )
    }

    @Test
    fun emitsPageNumberStartOnlyOnceForSameNumberingRun() {
        val sharedFooter = DocxHeaderFooter(
            paragraphs = listOf(
                DocxParagraph(
                    runs = listOf(DocxRun(text = "1", fieldCode = " PAGE "))
                )
            ),
            pageNumberStart = 1
        )
        val portrait = DocxPageSetup(
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false,
            margins = DocxMargins(1440, 1440, 1440, 1440)
        )
        val landscapeSetup = DocxPageSetup(
            pageWidthTwips = 15840,
            pageHeightTwips = 12240,
            landscape = true,
            margins = DocxMargins(1440, 1440, 1440, 1440)
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Portrait")))
                        )
                    ),
                    pageSetup = portrait,
                    footer = sharedFooter
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Landscape")))
                        )
                    ),
                    pageSetup = landscapeSetup,
                    footer = sharedFooter
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertEquals(
            "shared numbering run should emit pgNumType start only on first section",
            1,
            Regex("<w:pgNumType w:start=\"1\"/>").findAll(documentXml).count()
        )
        val firstSectIndex = documentXml.indexOf("<w:sectPr>")
        val firstPgNumIndex = documentXml.indexOf("<w:pgNumType ")
        assertTrue(firstSectIndex >= 0 && firstPgNumIndex > firstSectIndex)
    }

    @Test
    fun sectionEndingWithTableUsesMinimalSpacerParagraph() {
        val table = DocxBlock.Table(
            columnWidthsTwips = listOf(4000),
            rows = listOf(
                DocxTableRow(
                    cells = listOf(
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Cell")))
                                )
                            ),
                            widthTwips = 4000
                        )
                    )
                )
            )
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(blocks = listOf(table)),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(
                            DocxParagraph(runs = listOf(DocxRun(text = "Second")))
                        )
                    ),
                    pageSetup = DocxPageSetup(
                        pageWidthTwips = 12240,
                        pageHeightTwips = 15840,
                        landscape = false,
                        margins = DocxMargins(topTwips = 1000)
                    )
                )
            ),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val xml = String(entries["word/document.xml"] ?: ByteArray(0))
        val parsed = parseXml(entries["word/document.xml"] ?: ByteArray(0))
        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        val sectionParagraph = paragraphs.firstOrNull {
            it.getElementsByTagNameNS(NS_W, "sectPr").length > 0
        }
        assertNotNull("section paragraph after table missing", sectionParagraph)
        val spacing = sectionParagraph!!
            .getElementsByTagNameNS(NS_W, "spacing").item(0) as Element
        assertEquals("1", spacing.getAttributeNS(NS_W, "line"))
        assertEquals("exact", spacing.getAttributeNS(NS_W, "lineRule"))
        val sz = sectionParagraph.getElementsByTagNameNS(NS_W, "sz").item(0) as Element
        assertEquals("2", sz.getAttributeNS(NS_W, "val"))
        assertTrue(xml.contains("<w:tbl>"))
    }

    @Test
    fun slideSectionCoalescesConsecutiveAnchoredImages() {
        val image = DocxImage(
            bytes = byteArrayOf(1, 2, 3),
            extension = "jpg",
            widthEmu = 914400L,
            heightEmu = 457200L,
            anchorXTwips = 100,
            anchorYTwips = 200
        )
        val slidePage = DocxPage(
            blocks = listOf(
                DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Slide")))),
                DocxBlock.Image(image),
                DocxBlock.Image(image.copy(anchorXTwips = 300)),
                DocxBlock.Image(image.copy(anchorXTwips = 500))
            ),
            pageSetup = DocxPageSetup(
                pageWidthTwips = 14400,
                pageHeightTwips = 8100,
                landscape = true,
                margins = DocxMargins()
            )
        )
        val document = DocxDocument(
            pages = listOf(
                slidePage,
                DocxPage(
                    paragraphs = listOf(DocxParagraph(runs = listOf(DocxRun(text = "Next"))))
                )
            ),
            pageWidthTwips = 14400,
            pageHeightTwips = 8100,
            landscape = true
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val parsed = parseXml(entries["word/document.xml"] ?: ByteArray(0))
        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        val nsWp = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
        val slideParagraphs = paragraphs.filter {
            it.getElementsByTagNameNS(nsWp, "anchor").length > 0
        }
        assertEquals("anchored images should share one slide paragraph", 1, slideParagraphs.size)
        assertEquals(
            3,
            slideParagraphs.single().getElementsByTagNameNS(nsWp, "anchor").length
        )
    }

    @Test
    fun groupsAnchoredImagesOnManySymmetricColumnTableSection() {
        val image = DocxImage(
            bytes = byteArrayOf(1, 2, 3),
            extension = "jpg",
            widthEmu = 1_000_000L,
            heightEmu = 500_000L,
            anchorXTwips = 500,
            anchorYTwips = 800
        )
        val table = DocxBlock.Table(
            columnWidthsTwips = listOf(4000, 400, 4000),
            rows = listOf(
                DocxTableRow(
                    cells = listOf(
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Left")))
                                )
                            ),
                            widthTwips = 4000
                        ),
                        DocxTableCell(blocks = emptyList(), widthTwips = 400),
                        DocxTableCell(
                            blocks = listOf(
                                DocxBlock.Paragraph(
                                    DocxParagraph(runs = listOf(DocxRun(text = "Right")))
                                )
                            ),
                            widthTwips = 4000
                        )
                    )
                )
            )
        )
        val separator = DocxBlock.Rule(thicknessPt = 0.5f)
        val blocks = (0 until 8).flatMap { listOf(table, separator) } + listOf(
            DocxBlock.Image(image),
            DocxBlock.Image(image.copy(anchorXTwips = 900))
        )
        val page = DocxPage(
            blocks = blocks,
            pageSetup = DocxPageSetup(
                pageWidthTwips = 12240,
                pageHeightTwips = 15840,
                landscape = false,
                margins = DocxMargins()
            )
        )
        val document = DocxDocument(
            pages = listOf(page),
            pageWidthTwips = 12240,
            pageHeightTwips = 15840,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val parsed = parseXml(entries["word/document.xml"] ?: ByteArray(0))
        val body = parsed.getElementsByTagNameNS(NS_W, "body").item(0) as Element
        val paragraphs = directChildren(body, "p")
        val nsWp = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
        val anchoredParagraphs = paragraphs.filter {
            it.getElementsByTagNameNS(nsWp, "anchor").length > 0
        }
        assertEquals(
            "anchored images should share one paragraph on form-like sections",
            1,
            anchoredParagraphs.size
        )
        assertEquals(
            2,
            anchoredParagraphs.single().getElementsByTagNameNS(nsWp, "anchor").length
        )
    }

    @Test
    fun pageOneBodyAnchoredDecorationStaysOutOfHeadersAndLaterPages() {
        val image = DocxImage(
            bytes = byteArrayOf(1, 2, 3),
            extension = "jpg",
            widthEmu = 1_000_000L,
            heightEmu = 500_000L,
            anchorXTwips = 1000,
            anchorYTwips = 800
        )
        val firstSetup = DocxPageSetup(
            pageWidthTwips = 11906,
            pageHeightTwips = 15704,
            landscape = false,
            margins = DocxMargins(topTwips = 760, rightTwips = 360, bottomTwips = 112, leftTwips = 930)
        )
        val secondSetup = firstSetup.copy(margins = DocxMargins(topTwips = 210, rightTwips = 641, bottomTwips = 0, leftTwips = 630))
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page one")))),
                        DocxBlock.Image(image)
                    ),
                    pageSetup = firstSetup
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page two"))))
                    ),
                    pageSetup = secondSetup
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 15704,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertTrue(entries.keys.none { it.startsWith("word/header") })
        assertFalse(documentXml.contains("<w:headerReference"))
        assertEquals(1, Regex("<wp:anchor ").findAll(documentXml).count())
    }

    @Test
    fun pageOneHeaderImagesEmitTitlePageAndFirstHeaderReference() {
        val jpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val firstImage = DocxImage(
            bytes = jpgBytes,
            extension = "jpg",
            widthEmu = 815472L,
            heightEmu = 546100L,
            anchorXTwips = 9669,
            anchorYTwips = 774
        )
        val firstHeader = DocxHeaderFooter(images = listOf(firstImage), distanceTwips = 708)
        val firstSetup = DocxPageSetup(
            pageWidthTwips = 11906,
            pageHeightTwips = 15704,
            landscape = false,
            margins = DocxMargins(topTwips = 760, rightTwips = 360, bottomTwips = 112, leftTwips = 930)
        )
        val secondSetup = firstSetup.copy(
            margins = DocxMargins(topTwips = 210, rightTwips = 641, bottomTwips = 0, leftTwips = 630)
        )
        val document = DocxDocument(
            pages = listOf(
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page one"))))
                    ),
                    pageSetup = firstSetup,
                    firstHeader = firstHeader
                ),
                DocxPage(
                    blocks = listOf(
                        DocxBlock.Paragraph(DocxParagraph(runs = listOf(DocxRun(text = "Page two"))))
                    ),
                    pageSetup = secondSetup
                )
            ),
            pageWidthTwips = 11906,
            pageHeightTwips = 15704,
            landscape = false
        )
        val out = ByteArrayOutputStream()
        DocxWriter.write(document, out)
        val entries = unzip(out.toByteArray())
        val documentXml = String(entries["word/document.xml"]!!, Charsets.UTF_8)
        parseXml(entries["word/document.xml"]!!)
        assertTrue(entries.containsKey("word/header1.xml"))
        parseXml(entries["word/header1.xml"]!!)
        assertTrue(documentXml.contains("<w:headerReference w:type=\"first\" "))
        assertFalse(documentXml.contains("<w:headerReference w:type=\"default\" "))
        assertTrue(documentXml.contains("<w:titlePg/>"))
        val firstSect = documentXml.indexOf("<w:sectPr>")
        val titlePg = documentXml.indexOf("<w:titlePg/>")
        assertTrue(firstSect >= 0 && titlePg > firstSect)
        assertEquals(1, Regex("<w:titlePg/>").findAll(documentXml).count())
    }

    private fun pPrXml(documentXml: String, marker: String): String {
        val markerIndex = documentXml.indexOf(marker)
        assertTrue("marker missing: $marker", markerIndex >= 0)
        val paragraphStart = documentXml.lastIndexOf("<w:p>", markerIndex)
        assertTrue("paragraph start missing: $marker", paragraphStart >= 0)
        val pPrStart = documentXml.indexOf("<w:pPr>", paragraphStart)
        val pPrEnd = documentXml.indexOf("</w:pPr>", pPrStart)
        assertTrue(
            "pPr missing: $marker",
            pPrStart in paragraphStart until markerIndex && pPrEnd > pPrStart
        )
        return documentXml.substring(pPrStart, pPrEnd + "</w:pPr>".length)
    }

    private val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    private val COLUMN_BREAK_PARAGRAPH =
        "<w:p><w:pPr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr><w:r><w:br w:type=\"column\"/></w:r></w:p>"

    private fun assertColumnBreakParagraph(paragraph: Element) {
        val spacingNodes = paragraph.getElementsByTagNameNS(NS_W, "spacing")
        assertEquals("column break paragraph should have one spacing", 1, spacingNodes.length)
        val spacing = spacingNodes.item(0) as Element
        assertEquals("0", spacing.getAttributeNS(NS_W, "before"))
        assertEquals("0", spacing.getAttributeNS(NS_W, "after"))
        assertEquals("1", spacing.getAttributeNS(NS_W, "line"))
        assertEquals("exact", spacing.getAttributeNS(NS_W, "lineRule"))
        val szNodes = paragraph.getElementsByTagNameNS(NS_W, "sz")
        assertEquals("column break paragraph should carry a tiny run size", 1, szNodes.length)
        assertEquals("2", (szNodes.item(0) as Element).getAttributeNS(NS_W, "val"))
        assertEquals(1, columnBreakCount(paragraph))
    }

    private fun directChildren(parent: Element, localName: String): List<Element> {
        val result = ArrayList<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && node.localName == localName) {
                result.add(node)
            }
        }
        return result
    }

    private fun columnBreakCount(element: Element): Int {
        val brs = element.getElementsByTagNameNS(NS_W, "br")
        var count = 0
        for (i in 0 until brs.length) {
            val br = brs.item(i) as Element
            if (br.getAttributeNS(NS_W, "type") == "column") count++
        }
        return count
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                if (!entry.isDirectory) {
                    entries[entry.name] = stream.readBytes()
                }
                stream.closeEntry()
            }
        }
        return entries
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val builder = factory.newDocumentBuilder()
        return builder.parse(ByteArrayInputStream(bytes))
    }
}

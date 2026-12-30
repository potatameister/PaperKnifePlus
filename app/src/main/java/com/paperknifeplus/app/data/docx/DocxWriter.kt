package com.paperknifeplus.app.data.docx

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

data class DocxRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val sizePt: Float? = null,
    val fontFamily: String? = null,
    val charSpacingTwips: Int = 0
)

enum class DocxAlignment { LEFT, CENTER, RIGHT, JUSTIFY }

enum class DocxLineRule { EXACT, AT_LEAST, AUTO }

data class DocxParagraph(
    val runs: List<DocxRun>,
    val alignment: DocxAlignment = DocxAlignment.LEFT,
    val spaceBeforeTwips: Int = 0,
    val spaceAfterTwips: Int = 0,
    val indentLeftTwips: Int = 0,
    val firstLineIndentTwips: Int = 0,
    val lineSpacingTwips: Int = 0,
    val lineSpacingRule: DocxLineRule = DocxLineRule.EXACT,
    val keepNext: Boolean = false,
    val keepLines: Boolean = false,
    val tabStopsTwips: List<Int> = emptyList()
)

data class DocxImage(
    val bytes: ByteArray,
    val extension: String,
    val widthEmu: Long,
    val heightEmu: Long,
    val keepNext: Boolean = false,
    val spaceBeforeTwips: Int = 0,
    val anchorXTwips: Int? = null,
    val anchorYTwips: Int? = null
)

data class DocxColumns(
    val count: Int = 1,
    val spaceTwips: Int = 720,
    val columnWidthsTwips: List<Int>? = null
)

sealed class DocxBlock {
    data class Paragraph(val paragraph: DocxParagraph) : DocxBlock()
    data class Image(val image: DocxImage) : DocxBlock()
    data class Rule(
        val thicknessPt: Float = 0.75f,
        val indentLeftTwips: Int = 0,
        val indentRightTwips: Int = 0,
        val spaceBeforeTwips: Int = 0
    ) : DocxBlock()
    data class ColumnsStart(
        val columns: DocxColumns = DocxColumns(),
        val continuous: Boolean = true
    ) : DocxBlock()
    object ColumnBreak : DocxBlock()
}

data class DocxPage(
    val blocks: List<DocxBlock>,
    val pageSetup: DocxPageSetup? = null
) {
    constructor(
        paragraphs: List<DocxParagraph>,
        images: List<DocxImage> = emptyList()
    ) : this(
        paragraphs.map { DocxBlock.Paragraph(it) } + images.map { DocxBlock.Image(it) },
        null
    )
}

data class DocxMargins(
    val topTwips: Int = 1440,
    val rightTwips: Int = 1440,
    val bottomTwips: Int = 1440,
    val leftTwips: Int = 1440
)

data class DocxPageSetup(
    val pageWidthTwips: Int,
    val pageHeightTwips: Int,
    val landscape: Boolean,
    val margins: DocxMargins
)

data class DocxDocument(
    val pages: List<DocxPage>,
    val pageWidthTwips: Int,
    val pageHeightTwips: Int,
    val landscape: Boolean,
    val margins: DocxMargins = DocxMargins()
)

/**
 * Minimal pure-JVM OOXML (.docx) writer.
 *
 * Produces a valid WordprocessingML package with paragraphs, basic run styling,
 * inline JPEG/PNG images and a single section. No Android dependencies so it can
 * be exercised from plain JVM unit tests.
 */
object DocxWriter {

    private const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

    private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
    private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val NS_PIC = "http://schemas.openxmlformats.org/drawingml/2006/picture"

    private const val REL_OFFICE_DOCUMENT =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
    private const val REL_IMAGE =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"
    private const val REL_STYLES =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"

    private const val CONTENT_TYPE_RELS = "application/vnd.openxmlformats-package.relationships+xml"
    private const val CONTENT_TYPE_XML = "application/xml"
    private const val CONTENT_TYPE_DOCUMENT =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
    private const val CONTENT_TYPE_STYLES =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"

    private const val PAGE_BREAK_PARAGRAPH =
        "<w:p><w:pPr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr><w:r><w:br w:type=\"page\"/></w:r></w:p>"
    private const val COLUMN_BREAK_RUN =
        "<w:r><w:br w:type=\"column\"/></w:r>"
    private const val COLUMN_BREAK_PARAGRAPH =
        "<w:p>" + COLUMN_BREAK_RUN + "</w:p>"

    private data class ImageEntry(
        val relId: String,
        val documentPrId: Int,
        val fileName: String,
        val extension: String,
        val image: DocxImage
    )

    private sealed class SectionAtom {
        data class Paragraph(val paragraph: DocxParagraph) : SectionAtom()
        data class Image(val image: DocxImage) : SectionAtom()
        data class Rule(val rule: DocxBlock.Rule) : SectionAtom()
        object PageBreak : SectionAtom()
        object ColumnBreak : SectionAtom()
    }

    private data class DocumentSection(
        val columns: DocxColumns,
        val continuous: Boolean,
        val pageSetup: DocxPageSetup,
        val atoms: MutableList<SectionAtom> = ArrayList()
    )

    fun write(document: DocxDocument, outputStream: OutputStream) {
        val images = ArrayList<ImageEntry>()
        var nextRelId = 1
        var nextDocPrId = 1
        var nextImageNumber = 1

        for (page in document.pages) {
            for (block in page.blocks) {
                if (block is DocxBlock.Image) {
                    val image = block.image
                    val extension = normalizeExtension(image.extension)
                    images.add(
                        ImageEntry(
                            relId = "rId${nextRelId++}",
                            documentPrId = nextDocPrId++,
                            fileName = "image${nextImageNumber++}.$extension",
                            extension = extension,
                            image = image
                        )
                    )
                }
            }
        }
        val stylesRelId = "rId${nextRelId++}"

        val zip = ZipOutputStream(outputStream)
        writeEntry(zip, "[Content_Types].xml", buildContentTypesXml(images))
        writeEntry(zip, "_rels/.rels", buildRootRelsXml())
        writeEntry(zip, "word/document.xml", buildDocumentXml(document, images))
        writeEntry(zip, "word/styles.xml", buildStylesXml())
        writeEntry(zip, "word/_rels/document.xml.rels", buildDocumentRelsXml(images, stylesRelId))

        for (entry in images) {
            zip.putNextEntry(ZipEntry("word/media/${entry.fileName}"))
            zip.write(entry.image.bytes)
            zip.closeEntry()
        }

        zip.finish()
        zip.flush()
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, xml: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(xml.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun normalizeExtension(extension: String): String {
        return when (extension.trim().lowercase().removePrefix(".")) {
            "png" -> "png"
            "jpeg", "jpg" -> "jpg"
            else -> "jpg"
        }
    }

    private fun contentTypesFor(extension: String): String {
        return if (extension == "png") "image/png" else "image/jpeg"
    }

    private fun buildContentTypesXml(images: List<ImageEntry>): String {
        val extensions = LinkedHashSet<String>()
        for (entry in images) extensions.add(entry.extension)

        return buildString {
            append(XML_HEADER)
            append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
            append("<Default Extension=\"rels\" ContentType=\"").append(CONTENT_TYPE_RELS).append("\"/>")
            append("<Default Extension=\"xml\" ContentType=\"").append(CONTENT_TYPE_XML).append("\"/>")
            for (extension in extensions) {
                append("<Default Extension=\"").append(extension)
                    .append("\" ContentType=\"").append(contentTypesFor(extension)).append("\"/>")
            }
            append("<Override PartName=\"/word/document.xml\" ContentType=\"")
                .append(CONTENT_TYPE_DOCUMENT).append("\"/>")
            append("<Override PartName=\"/word/styles.xml\" ContentType=\"")
                .append(CONTENT_TYPE_STYLES).append("\"/>")
            append("</Types>")
        }
    }

    private fun buildRootRelsXml(): String {
        return buildString {
            append(XML_HEADER)
            append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            append("<Relationship Id=\"rId1\" Type=\"").append(REL_OFFICE_DOCUMENT)
                .append("\" Target=\"word/document.xml\"/>")
            append("</Relationships>")
        }
    }

    private fun buildDocumentRelsXml(images: List<ImageEntry>, stylesRelId: String): String {
        return buildString {
            append(XML_HEADER)
            append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            for (entry in images) {
                append("<Relationship Id=\"").append(entry.relId)
                    .append("\" Type=\"").append(REL_IMAGE)
                    .append("\" Target=\"media/").append(entry.fileName).append("\"/>")
            }
            append("<Relationship Id=\"").append(stylesRelId)
                .append("\" Type=\"").append(REL_STYLES)
                .append("\" Target=\"styles.xml\"/>")
            append("</Relationships>")
        }
    }

    private fun buildStylesXml(): String {
        return buildString {
            append(XML_HEADER)
            append("<w:styles xmlns:w=\"").append(NS_W).append("\">")
            append("<w:docDefaults>")
            append("<w:rPrDefault><w:rPr>")
            append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>")
            append("<w:sz w:val=\"22\"/>")
            append("<w:szCs w:val=\"22\"/>")
            append("</w:rPr></w:rPrDefault>")
            append("<w:pPrDefault/>")
            append("</w:docDefaults>")
            append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">")
            append("<w:name w:val=\"Normal\"/>")
            append("<w:qFormat/>")
            append("</w:style>")
            append("</w:styles>")
        }
    }

    private fun buildDocumentXml(document: DocxDocument, images: List<ImageEntry>): String {
        val sections = parseSections(document)
        return buildString {
            append(XML_HEADER)
            append("<w:document xmlns:w=\"").append(NS_W)
                .append("\" xmlns:r=\"").append(NS_R)
                .append("\" xmlns:wp=\"").append(NS_WP)
                .append("\" xmlns:a=\"").append(NS_A)
                .append("\" xmlns:pic=\"").append(NS_PIC).append("\">")
            append("<w:body>")

            var imageIndex = 0
            val lastSectionIndex = sections.lastIndex
            for ((sectionIndex, section) in sections.withIndex()) {
                val emitted = ArrayList<String>()
                var pendingColumnBreak = false
                var previousAtomWasColumnBreak = false
                for (atom in section.atoms) {
                    if (atom is SectionAtom.ColumnBreak) {
                        if (!previousAtomWasColumnBreak && !pendingColumnBreak) {
                            val lastIndex = emitted.lastIndex
                            if (lastIndex >= 0 && isColumnBreakAttachable(emitted[lastIndex])) {
                                emitted[lastIndex] = appendColumnBreakAtEnd(emitted[lastIndex])
                            } else {
                                pendingColumnBreak = true
                            }
                        }
                        previousAtomWasColumnBreak = true
                        continue
                    }
                    previousAtomWasColumnBreak = false
                    when (atom) {
                        is SectionAtom.Paragraph -> {
                            var xml = buildParagraph(atom.paragraph)
                            if (pendingColumnBreak) {
                                xml = insertColumnBreak(xml)
                                pendingColumnBreak = false
                            }
                            emitted.add(xml)
                        }
                        is SectionAtom.Image -> {
                            if (imageIndex < images.size) {
                                var xml = buildImageParagraph(images[imageIndex++])
                                if (pendingColumnBreak) {
                                    xml = insertColumnBreak(xml)
                                    pendingColumnBreak = false
                                }
                                emitted.add(xml)
                            }
                        }
                        is SectionAtom.Rule -> {
                            var xml = buildRule(atom.rule)
                            if (pendingColumnBreak) {
                                xml = insertColumnBreak(xml)
                                pendingColumnBreak = false
                            }
                            emitted.add(xml)
                        }
                        SectionAtom.PageBreak -> {
                            if (pendingColumnBreak) {
                                emitted.add(COLUMN_BREAK_PARAGRAPH)
                                pendingColumnBreak = false
                            }
                            emitted.add(PAGE_BREAK_PARAGRAPH)
                        }
                        SectionAtom.ColumnBreak -> Unit
                    }
                }
                if (pendingColumnBreak) {
                    emitted.add(COLUMN_BREAK_PARAGRAPH)
                }
                if (sectionIndex < lastSectionIndex) {
                    val sectPr = buildSectPr(
                        section.pageSetup,
                        section.columns,
                        sectionType(sectionIndex, section)
                    )
                    if (emitted.isEmpty()) {
                        emitted.add("<w:p><w:pPr>" + sectPr + "</w:pPr></w:p>")
                    } else {
                        val lastIndex = emitted.lastIndex
                        emitted[lastIndex] = attachSectPr(emitted[lastIndex], sectPr)
                    }
                }
                for (xml in emitted) append(xml)
                if (sectionIndex == lastSectionIndex) {
                    append(
                        buildSectPr(
                            section.pageSetup,
                            section.columns,
                            sectionType(sectionIndex, section)
                        )
                    )
                }
            }

            append("</w:body></w:document>")
        }
    }

    private fun parseSections(document: DocxDocument): List<DocumentSection> {
        val defaultSetup = DocxPageSetup(
            pageWidthTwips = document.pageWidthTwips,
            pageHeightTwips = document.pageHeightTwips,
            landscape = document.landscape,
            margins = document.margins
        )
        val sections = ArrayList<DocumentSection>()
        val firstSetup = document.pages.firstOrNull()?.pageSetup ?: defaultSetup
        var current = DocumentSection(DocxColumns(), continuous = false, pageSetup = firstSetup)
        var currentFromDistinctPageSetup = false
        var previousSetup = firstSetup
        document.pages.forEachIndexed { pageIndex, page ->
            val effectiveSetup = page.pageSetup ?: defaultSetup
            var pageStartsWithNewSetup = false
            if (pageIndex > 0) {
                if (effectiveSetup != previousSetup) {
                    sections.add(current)
                    current = DocumentSection(
                        DocxColumns(),
                        continuous = false,
                        pageSetup = effectiveSetup
                    )
                    currentFromDistinctPageSetup = true
                    pageStartsWithNewSetup = true
                } else {
                    current.atoms.add(SectionAtom.PageBreak)
                }
            }
            for (block in page.blocks) {
                when (block) {
                    is DocxBlock.ColumnsStart -> {
                        if (current.atoms.isEmpty() &&
                            pageStartsWithNewSetup &&
                            current.pageSetup == effectiveSetup
                        ) {
                            current = DocumentSection(
                                block.columns,
                                continuous = false,
                                pageSetup = current.pageSetup
                            )
                        } else if (current.atoms.isEmpty() && sections.isEmpty()) {
                            current = DocumentSection(
                                block.columns,
                                block.continuous,
                                pageSetup = current.pageSetup
                            )
                        } else {
                            if (current.atoms.isNotEmpty()) sections.add(current)
                            pageStartsWithNewSetup = false
                            current = DocumentSection(
                                block.columns,
                                block.continuous,
                                pageSetup = current.pageSetup
                            )
                            currentFromDistinctPageSetup = false
                        }
                    }
                    is DocxBlock.ColumnBreak -> current.atoms.add(SectionAtom.ColumnBreak)
                    is DocxBlock.Paragraph ->
                        current.atoms.add(SectionAtom.Paragraph(block.paragraph))
                    is DocxBlock.Image -> current.atoms.add(SectionAtom.Image(block.image))
                    is DocxBlock.Rule -> current.atoms.add(SectionAtom.Rule(block))
                }
            }
            previousSetup = effectiveSetup
        }
        if (current.atoms.isNotEmpty() || sections.isEmpty() || currentFromDistinctPageSetup) {
            sections.add(current)
        }
        return sections
    }

    private fun sectionType(sectionIndex: Int, section: DocumentSection): String? {
        if (sectionIndex == 0) return null
        return if (section.continuous) "continuous" else "nextPage"
    }

    private fun buildSectPr(
        pageSetup: DocxPageSetup,
        columns: DocxColumns,
        sectionType: String?
    ): String {
        val width = pageSetup.pageWidthTwips.coerceAtLeast(1)
        val height = pageSetup.pageHeightTwips.coerceAtLeast(1)
        val margins = pageSetup.margins
        val marginTop = margins.topTwips.coerceAtLeast(0)
        val marginRight = margins.rightTwips.coerceAtLeast(0)
        val marginBottom = margins.bottomTwips.coerceAtLeast(0)
        val marginLeft = margins.leftTwips.coerceAtLeast(0)
        return buildString {
            append("<w:sectPr>")
            if (sectionType != null) {
                append("<w:type w:val=\"").append(sectionType).append("\"/>")
            }
            append("<w:pgSz w:w=\"").append(width).append("\" w:h=\"").append(height).append("\"")
            if (pageSetup.landscape) append(" w:orient=\"landscape\"")
            append("/>")
            append("<w:pgMar w:top=\"").append(marginTop)
                .append("\" w:right=\"").append(marginRight)
                .append("\" w:bottom=\"").append(marginBottom)
                .append("\" w:left=\"").append(marginLeft)
                .append("\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>")
            val count = columns.count.coerceAtLeast(1)
            if (count > 1) {
                val space = columns.spaceTwips.coerceAtLeast(0)
                val widths = columns.columnWidthsTwips
                if (widths != null && widths.size == count) {
                    append("<w:cols w:num=\"").append(count)
                        .append("\" w:equalWidth=\"0\" w:space=\"").append(space).append("\">")
                    for (w in widths) {
                        append("<w:col w:w=\"").append(w.coerceAtLeast(1))
                            .append("\" w:space=\"").append(space).append("\"/>")
                    }
                    append("</w:cols>")
                } else {
                    append("<w:cols w:num=\"").append(count)
                        .append("\" w:space=\"").append(space).append("\"/>")
                }
            }
            append("</w:sectPr>")
        }
    }

    private fun isColumnBreakAttachable(paragraphXml: String): Boolean {
        if (paragraphXml == PAGE_BREAK_PARAGRAPH || paragraphXml == COLUMN_BREAK_PARAGRAPH) {
            return false
        }
        return paragraphXml.startsWith("<w:p")
    }

    private fun appendColumnBreakAtEnd(paragraphXml: String): String {
        if (paragraphXml == "<w:p/>") {
            return "<w:p>" + COLUMN_BREAK_RUN + "</w:p>"
        }
        val closingIndex = paragraphXml.lastIndexOf("</w:p>")
        if (closingIndex >= 0) {
            return paragraphXml.substring(0, closingIndex) +
                COLUMN_BREAK_RUN +
                paragraphXml.substring(closingIndex)
        }
        return paragraphXml + COLUMN_BREAK_PARAGRAPH
    }

    private fun insertColumnBreak(paragraphXml: String): String {
        if (paragraphXml == "<w:p/>") {
            return "<w:p>" + COLUMN_BREAK_RUN + "</w:p>"
        }
        val pPrEnd = paragraphXml.indexOf("</w:pPr>")
        if (pPrEnd >= 0) {
            val insertAt = pPrEnd + "</w:pPr>".length
            return paragraphXml.substring(0, insertAt) +
                COLUMN_BREAK_RUN +
                paragraphXml.substring(insertAt)
        }
        if (paragraphXml.startsWith("<w:p>")) {
            return "<w:p>" + COLUMN_BREAK_RUN + paragraphXml.substring("<w:p>".length)
        }
        return COLUMN_BREAK_RUN + paragraphXml
    }

    private fun attachSectPr(paragraphXml: String, sectPr: String): String {
        if (paragraphXml == "<w:p/>") {
            return "<w:p><w:pPr>" + sectPr + "</w:pPr></w:p>"
        }
        val pPrEnd = paragraphXml.indexOf("</w:pPr>")
        if (pPrEnd >= 0) {
            return paragraphXml.substring(0, pPrEnd) + sectPr + paragraphXml.substring(pPrEnd)
        }
        if (paragraphXml.startsWith("<w:p>")) {
            return "<w:p><w:pPr>" + sectPr + "</w:pPr>" +
                paragraphXml.substring("<w:p>".length)
        }
        return paragraphXml
    }

    private fun buildParagraph(paragraph: DocxParagraph): String {
        val hasProps = paragraph.alignment != DocxAlignment.LEFT ||
            paragraph.spaceBeforeTwips > 0 ||
            paragraph.spaceAfterTwips > 0 ||
            paragraph.indentLeftTwips > 0 ||
            paragraph.firstLineIndentTwips != 0 ||
            paragraph.lineSpacingTwips > 0 ||
            paragraph.keepNext ||
            paragraph.keepLines ||
            paragraph.tabStopsTwips.isNotEmpty()
        if (paragraph.runs.isEmpty() && !hasProps) {
            return "<w:p/>"
        }
        return buildString {
            append("<w:p>")
            if (hasProps) {
                append("<w:pPr>")
                if (paragraph.keepNext) append("<w:keepNext/>")
                if (paragraph.keepLines) append("<w:keepLines/>")
                val tabStops = paragraph.tabStopsTwips
                    .filter { it > 0 }
                    .map { it.coerceAtMost(31680) }
                    .distinct()
                    .sorted()
                if (tabStops.isNotEmpty()) {
                    append("<w:tabs>")
                    for (pos in tabStops) {
                        append("<w:tab w:val=\"left\" w:pos=\"")
                            .append(pos)
                            .append("\"/>")
                    }
                    append("</w:tabs>")
                }
                val before = paragraph.spaceBeforeTwips.coerceAtLeast(0)
                val after = paragraph.spaceAfterTwips.coerceAtLeast(0)
                val line = paragraph.lineSpacingTwips.coerceAtLeast(0)
                if (before > 0 || after > 0 || line > 0) {
                    append("<w:spacing")
                    if (before > 0) {
                        append(" w:before=\"").append(before).append("\"")
                    }
                    if (after > 0) {
                        append(" w:after=\"").append(after).append("\"")
                    }
                    if (line > 0) {
                        val ruleValue = when (paragraph.lineSpacingRule) {
                            DocxLineRule.EXACT -> "exact"
                            DocxLineRule.AT_LEAST -> "atLeast"
                            DocxLineRule.AUTO -> "auto"
                        }
                        append(" w:line=\"").append(line)
                            .append("\" w:lineRule=\"").append(ruleValue).append("\"")
                    }
                    append("/>")
                }
                if (paragraph.indentLeftTwips > 0 || paragraph.firstLineIndentTwips != 0) {
                    append("<w:ind")
                    if (paragraph.indentLeftTwips > 0) {
                        append(" w:left=\"").append(paragraph.indentLeftTwips).append("\"")
                    }
                    if (paragraph.firstLineIndentTwips > 0) {
                        append(" w:firstLine=\"").append(paragraph.firstLineIndentTwips).append("\"")
                    } else if (paragraph.firstLineIndentTwips < 0) {
                        append(" w:hanging=\"").append(-paragraph.firstLineIndentTwips).append("\"")
                    }
                    append("/>")
                }
                val jcValue = when (paragraph.alignment) {
                    DocxAlignment.LEFT -> null
                    DocxAlignment.CENTER -> "center"
                    DocxAlignment.RIGHT -> "right"
                    DocxAlignment.JUSTIFY -> "both"
                }
                if (jcValue != null) {
                    append("<w:jc w:val=\"").append(jcValue).append("\"/>")
                }
                append("</w:pPr>")
            }
            for (run in paragraph.runs) {
                append(buildRun(run))
            }
            append("</w:p>")
        }
    }

    private fun buildRule(rule: DocxBlock.Rule): String {
        val thickness = rule.thicknessPt
        val lineSize = if (thickness.isFinite()) {
            (thickness * 8f).roundToInt().coerceIn(2, 96)
        } else {
            6
        }
        val indentLeft = rule.indentLeftTwips.coerceAtLeast(0)
        val indentRight = rule.indentRightTwips.coerceAtLeast(0)
        val before = rule.spaceBeforeTwips.coerceAtLeast(0)
        return buildString {
            append("<w:p><w:pPr>")
            append("<w:pBdr><w:bottom w:val=\"single\" w:sz=\"").append(lineSize)
                .append("\" w:space=\"0\" w:color=\"auto\"/></w:pBdr>")
            append("<w:spacing w:before=\"").append(before)
                .append("\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/>")
            if (indentLeft > 0 || indentRight > 0) {
                append("<w:ind")
                if (indentLeft > 0) {
                    append(" w:left=\"").append(indentLeft).append("\"")
                }
                if (indentRight > 0) {
                    append(" w:right=\"").append(indentRight).append("\"")
                }
                append("/>")
            }
            append("<w:rPr><w:sz w:val=\"2\"/></w:rPr>")
            append("</w:pPr></w:p>")
        }
    }

    private fun buildRun(run: DocxRun): String {
        val family = run.fontFamily?.trim()
        val hasProps = run.bold || run.italic || run.sizePt != null ||
            !family.isNullOrEmpty() || run.charSpacingTwips != 0
        return buildString {
            append("<w:r>")
            if (hasProps) {
                append("<w:rPr>")
                if (!family.isNullOrEmpty()) {
                    val escapedFamily = escapeXml(family)
                    append("<w:rFonts w:ascii=\"").append(escapedFamily)
                        .append("\" w:hAnsi=\"").append(escapedFamily).append("\"/>")
                }
                if (run.bold) append("<w:b/>")
                if (run.italic) append("<w:i/>")
                if (run.charSpacingTwips != 0) {
                    append("<w:spacing w:val=\"").append(run.charSpacingTwips).append("\"/>")
                }
                val size = run.sizePt
                if (size != null && size > 0f) {
                    val halfPoints = (size * 2f).roundToInt().coerceAtLeast(1)
                    append("<w:sz w:val=\"").append(halfPoints).append("\"/>")
                    append("<w:szCs w:val=\"").append(halfPoints).append("\"/>")
                }
                append("</w:rPr>")
            }
            appendRunContent(run.text)
            append("</w:r>")
        }
    }

    private fun StringBuilder.appendRunContent(rawText: String) {
        val text = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val hasBreak = text.indexOf('\n') >= 0 || text.indexOf('\t') >= 0
        if (!hasBreak) {
            append("<w:t xml:space=\"preserve\">").append(escapeXml(text)).append("</w:t>")
            return
        }
        val segment = StringBuilder()
        for (c in text) {
            when (c) {
                '\n' -> {
                    appendTextSegment(segment)
                    append("<w:br/>")
                }
                '\t' -> {
                    appendTextSegment(segment)
                    append("<w:tab/>")
                }
                else -> segment.append(c)
            }
        }
        appendTextSegment(segment)
    }

    private fun StringBuilder.appendTextSegment(segment: StringBuilder) {
        if (segment.isEmpty()) return
        append("<w:t xml:space=\"preserve\">")
            .append(escapeXml(segment.toString()))
            .append("</w:t>")
        segment.setLength(0)
    }

    private fun buildImageParagraph(entry: ImageEntry): String {
        val anchorX = entry.image.anchorXTwips
        val anchorY = entry.image.anchorYTwips
        if (anchorX != null && anchorY != null) {
            return buildAnchoredImageParagraph(entry, anchorX, anchorY)
        }
        val cx = entry.image.widthEmu.coerceAtLeast(1L)
        val cy = entry.image.heightEmu.coerceAtLeast(1L)
        val id = entry.documentPrId
        return buildString {
            append("<w:p><w:pPr>")
            if (entry.image.keepNext) append("<w:keepNext/>")
            val before = entry.image.spaceBeforeTwips.coerceAtLeast(0)
            if (before > 0) {
                append("<w:spacing w:before=\"").append(before).append("\" w:after=\"0\"/>")
            }
            append("<w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing>")
            append("<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
            append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
            append("<wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/>")
            append("<wp:docPr id=\"").append(id).append("\" name=\"Picture ").append(id).append("\"/>")
            append("<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>")
            append("<a:graphic>")
            append("<a:graphicData uri=\"").append(NS_PIC).append("\">")
            append("<pic:pic>")
            append("<pic:nvPicPr><pic:cNvPr id=\"").append(id)
                .append("\" name=\"").append(escapeXml(entry.fileName)).append("\"/>")
            append("<pic:cNvPicPr/></pic:nvPicPr>")
            append("<pic:blipFill><a:blip r:embed=\"").append(entry.relId)
                .append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
            append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>")
            append("<a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
            append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
            append("</pic:pic>")
            append("</a:graphicData>")
            append("</a:graphic>")
            append("</wp:inline>")
            append("</w:drawing></w:r></w:p>")
        }
    }

    private fun buildAnchoredImageParagraph(
        entry: ImageEntry,
        anchorXTwips: Int,
        anchorYTwips: Int
    ): String {
        val cx = entry.image.widthEmu.coerceAtLeast(1L)
        val cy = entry.image.heightEmu.coerceAtLeast(1L)
        val id = entry.documentPrId
        val offsetX = anchorXTwips.toLong() * 635L
        val offsetY = anchorYTwips.toLong() * 635L
        val relativeHeight = 251659264L + id
        return buildString {
            append("<w:p><w:pPr>")
            append("<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/>")
            append("<w:rPr><w:sz w:val=\"2\"/></w:rPr>")
            append("</w:pPr><w:r><w:drawing>")
            append("<wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"")
                .append(" simplePos=\"0\" relativeHeight=\"").append(relativeHeight)
                .append("\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">")
            append("<wp:simplePos x=\"0\" y=\"0\"/>")
            append("<wp:positionH relativeFrom=\"page\"><wp:posOffset>").append(offsetX)
                .append("</wp:posOffset></wp:positionH>")
            append("<wp:positionV relativeFrom=\"page\"><wp:posOffset>").append(offsetY)
                .append("</wp:posOffset></wp:positionV>")
            append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
            append("<wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/>")
            append("<wp:wrapNone/>")
            append("<wp:docPr id=\"").append(id).append("\" name=\"Picture ").append(id).append("\"/>")
            append("<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>")
            append("<a:graphic>")
            append("<a:graphicData uri=\"").append(NS_PIC).append("\">")
            append("<pic:pic>")
            append("<pic:nvPicPr><pic:cNvPr id=\"").append(id)
                .append("\" name=\"").append(escapeXml(entry.fileName)).append("\"/>")
            append("<pic:cNvPicPr/></pic:nvPicPr>")
            append("<pic:blipFill><a:blip r:embed=\"").append(entry.relId)
                .append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
            append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>")
            append("<a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
            append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
            append("</pic:pic>")
            append("</a:graphicData>")
            append("</a:graphic>")
            append("</wp:anchor>")
            append("</w:drawing></w:r></w:p>")
        }
    }

    private fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\'' -> sb.append("&apos;")
                c == '\t' || c == '\n' || c == '\r' -> sb.append(c)
                c.code < 0x20 || c.code == 0x7F || c.code == 0xFFFE || c.code == 0xFFFF -> {
                    // Illegal XML 1.0 control character: drop it.
                }
                Character.isHighSurrogate(c) -> {
                    if (i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                        sb.append(c).append(text[i + 1])
                        i++
                    }
                    // Lone high surrogate is dropped.
                }
                Character.isLowSurrogate(c) -> {
                    // Lone low surrogate is dropped.
                }
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}

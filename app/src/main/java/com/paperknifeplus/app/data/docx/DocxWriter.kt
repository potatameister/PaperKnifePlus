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
    val charSpacingTwips: Int = 0,
    val vertAlign: DocxVertAlign? = null,
    val positionHalfPoints: Int? = null,
    val fieldCode: String? = null
)

enum class DocxVertAlign { SUPERSCRIPT, SUBSCRIPT }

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
    val tabStopsTwips: List<Int> = emptyList(),
    val pageBreakBefore: Boolean = false,
    val rightTabStopsTwips: List<Int> = emptyList(),
    /**
     * Estimated wrapped line count for prose paragraphs whose hard line breaks
     * were removed (0 when the paragraph keeps explicit breaks). Used only for
     * table/page height fitting, never serialized.
     */
    val wrappedLineCount: Int = 0,
    /**
     * Optional run properties for the paragraph mark. Google Docs uses the
     * paragraph mark size to clamp tiny exact line pitches, so scan OCR pages
     * set it to the text size.
     */
    val markRun: DocxRun? = null
)

data class DocxImage(
    val bytes: ByteArray,
    val extension: String,
    val widthEmu: Long,
    val heightEmu: Long,
    val keepNext: Boolean = false,
    val spaceBeforeTwips: Int = 0,
    val anchorXTwips: Int? = null,
    val anchorYTwips: Int? = null,
    val indentLeftTwips: Int? = null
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
        val spaceBeforeTwips: Int = 0,
        val compact: Boolean = false
    ) : DocxBlock()
    data class ColumnsStart(
        val columns: DocxColumns = DocxColumns(),
        val continuous: Boolean = true
    ) : DocxBlock()
    object ColumnBreak : DocxBlock()
    data class Table(
        val columnWidthsTwips: List<Int>,
        val rows: List<DocxTableRow>
    ) : DocxBlock()
}

data class DocxTableRow(
    val cells: List<DocxTableCell>,
    val pageBreakBefore: Boolean = false
)

data class DocxTableCell(
    val blocks: List<DocxBlock>,
    val widthTwips: Int = 0
)

data class DocxHeaderFooter(
    val paragraphs: List<DocxParagraph> = emptyList(),
    val images: List<DocxImage> = emptyList(),
    val distanceTwips: Int = 708,
    val pageNumberStart: Int? = null
)

data class DocxPage(
    val blocks: List<DocxBlock>,
    val pageSetup: DocxPageSetup? = null,
    val header: DocxHeaderFooter? = null,
    val footer: DocxHeaderFooter? = null,
    val firstHeader: DocxHeaderFooter? = null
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
    private const val REL_HEADER =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/header"
    private const val REL_FOOTER =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer"

    private const val CONTENT_TYPE_RELS = "application/vnd.openxmlformats-package.relationships+xml"
    private const val CONTENT_TYPE_XML = "application/xml"
    private const val CONTENT_TYPE_DOCUMENT =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
    private const val CONTENT_TYPE_STYLES =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"
    private const val CONTENT_TYPE_HEADER =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"
    private const val CONTENT_TYPE_FOOTER =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"

    // Break paragraphs keep a 0.05pt exact line so the break's own empty line
    // does not offset the next column/page content downward.
    private const val PAGE_BREAK_PARAGRAPH =
        "<w:p><w:pPr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr><w:r><w:br w:type=\"page\"/></w:r></w:p>"
    private const val COLUMN_BREAK_PARAGRAPH =
        "<w:p><w:pPr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            "</w:pPr><w:r><w:br w:type=\"column\"/></w:r></w:p>"

    private data class ImageEntry(
        val relId: String,
        val documentPrId: Int,
        val fileName: String,
        val extension: String,
        val image: DocxImage
    )

    private enum class HeaderFooterKind(val rootTag: String, val contentType: String) {
        HEADER("w:hdr", CONTENT_TYPE_HEADER),
        FOOTER("w:ftr", CONTENT_TYPE_FOOTER)
    }

    private data class HeaderFooterPart(
        val kind: HeaderFooterKind,
        val partName: String,
        val documentRelId: String,
        val headerFooter: DocxHeaderFooter,
        val images: List<ImageEntry>
    )

    private sealed class SectionAtom {
        data class Paragraph(val paragraph: DocxParagraph) : SectionAtom()
        data class Image(val image: DocxImage) : SectionAtom()
        data class Rule(val rule: DocxBlock.Rule) : SectionAtom()
        data class Table(val table: DocxBlock.Table) : SectionAtom()
        object PageBreak : SectionAtom()
        object ColumnBreak : SectionAtom()
    }

    private data class DocumentSection(
        val columns: DocxColumns,
        val continuous: Boolean,
        val pageSetup: DocxPageSetup,
        val header: DocxHeaderFooter? = null,
        val footer: DocxHeaderFooter? = null,
        val firstHeader: DocxHeaderFooter? = null,
        val atoms: MutableList<SectionAtom> = ArrayList()
    )

    private data class SectionParts(
        val header: HeaderFooterPart? = null,
        val firstHeader: HeaderFooterPart? = null,
        val footer: HeaderFooterPart? = null,
        val footerPageNumberStart: Int? = null
    )

    fun write(document: DocxDocument, outputStream: OutputStream) {
        val sections = parseSections(document)
        val images = ArrayList<ImageEntry>()
        var nextRelId = 1
        var nextDocPrId = 1
        var nextImageNumber = 1
        var nextHeaderNumber = 1
        var nextFooterNumber = 1

        val imageBlocks = ArrayList<DocxBlock.Image>()
        for (page in document.pages) {
            collectImageBlocks(page.blocks, imageBlocks)
        }
        for (block in imageBlocks) {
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
        val stylesRelId = "rId${nextRelId++}"

        val headerFooterParts = ArrayList<HeaderFooterPart>()
        val sectionParts = ArrayList<SectionParts>(sections.size)
        for (section in sections) {
            val headerSpec = section.header?.takeIf {
                it.paragraphs.isNotEmpty() || it.images.isNotEmpty()
            }
            val firstHeaderSpec = section.firstHeader?.takeIf {
                it.paragraphs.isNotEmpty() || it.images.isNotEmpty()
            }
            val footerSpec = section.footer?.takeIf {
                it.paragraphs.isNotEmpty() || it.images.isNotEmpty()
            }
            val headerPart = headerSpec?.let { headerFooter ->
                val partNumber = nextHeaderNumber++
                val partImages = ArrayList<ImageEntry>()
                var localRelId = 1
                for (image in headerFooter.images) {
                    val extension = normalizeExtension(image.extension)
                    partImages.add(
                        ImageEntry(
                            relId = "rId${localRelId++}",
                            documentPrId = nextDocPrId++,
                            fileName = "image${nextImageNumber++}.$extension",
                            extension = extension,
                            image = image
                        )
                    )
                }
                val part = HeaderFooterPart(
                    kind = HeaderFooterKind.HEADER,
                    partName = "header$partNumber.xml",
                    documentRelId = "rId${nextRelId++}",
                    headerFooter = headerFooter,
                    images = partImages
                )
                headerFooterParts.add(part)
                part
            }
            val firstHeaderPart = firstHeaderSpec?.let { headerFooter ->
                val partNumber = nextHeaderNumber++
                val partImages = ArrayList<ImageEntry>()
                var localRelId = 1
                for (image in headerFooter.images) {
                    val extension = normalizeExtension(image.extension)
                    partImages.add(
                        ImageEntry(
                            relId = "rId${localRelId++}",
                            documentPrId = nextDocPrId++,
                            fileName = "image${nextImageNumber++}.$extension",
                            extension = extension,
                            image = image
                        )
                    )
                }
                val part = HeaderFooterPart(
                    kind = HeaderFooterKind.HEADER,
                    partName = "header$partNumber.xml",
                    documentRelId = "rId${nextRelId++}",
                    headerFooter = headerFooter,
                    images = partImages
                )
                headerFooterParts.add(part)
                part
            }
            val footerPart = footerSpec?.let { headerFooter ->
                val partNumber = nextFooterNumber++
                val partImages = ArrayList<ImageEntry>()
                var localRelId = 1
                for (image in headerFooter.images) {
                    val extension = normalizeExtension(image.extension)
                    partImages.add(
                        ImageEntry(
                            relId = "rId${localRelId++}",
                            documentPrId = nextDocPrId++,
                            fileName = "image${nextImageNumber++}.$extension",
                            extension = extension,
                            image = image
                        )
                    )
                }
                val part = HeaderFooterPart(
                    kind = HeaderFooterKind.FOOTER,
                    partName = "footer$partNumber.xml",
                    documentRelId = "rId${nextRelId++}",
                    headerFooter = headerFooter,
                    images = partImages
                )
                headerFooterParts.add(part)
                part
            }
            sectionParts.add(
                SectionParts(
                    header = headerPart,
                    firstHeader = firstHeaderPart,
                    footer = footerPart,
                    footerPageNumberStart = section.footer?.pageNumberStart
                )
            )
        }

        val zip = ZipOutputStream(outputStream)
        writeEntry(
            zip,
            "[Content_Types].xml",
            buildContentTypesXml(images + headerFooterParts.flatMap { it.images }, headerFooterParts)
        )
        writeEntry(zip, "_rels/.rels", buildRootRelsXml())
        writeEntry(
            zip,
            "word/document.xml",
            buildDocumentXml(document, sections, images, sectionParts)
        )
        writeEntry(zip, "word/styles.xml", buildStylesXml())
        writeEntry(
            zip,
            "word/_rels/document.xml.rels",
            buildDocumentRelsXml(images, stylesRelId, headerFooterParts)
        )

        for (entry in images) {
            zip.putNextEntry(ZipEntry("word/media/${entry.fileName}"))
            zip.write(entry.image.bytes)
            zip.closeEntry()
        }
        for (part in headerFooterParts) {
            writeEntry(zip, "word/${part.partName}", buildHeaderFooterXml(part))
            if (part.images.isNotEmpty()) {
                writeEntry(
                    zip,
                    "word/_rels/${part.partName}.rels",
                    buildPartRelsXml(part.images)
                )
            }
            for (entry in part.images) {
                zip.putNextEntry(ZipEntry("word/media/${entry.fileName}"))
                zip.write(entry.image.bytes)
                zip.closeEntry()
            }
        }

        zip.finish()
        zip.flush()
    }

    private fun collectImageBlocks(blocks: List<DocxBlock>, out: MutableList<DocxBlock.Image>) {
        for (block in blocks) {
            when (block) {
                is DocxBlock.Image -> out.add(block)
                is DocxBlock.Table -> {
                    for (row in block.rows) {
                        for (cell in row.cells) {
                            collectImageBlocks(cell.blocks, out)
                        }
                    }
                }
                else -> Unit
            }
        }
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

    private fun buildContentTypesXml(
        images: List<ImageEntry>,
        headerFooterParts: List<HeaderFooterPart> = emptyList()
    ): String {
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
            for (part in headerFooterParts) {
                append("<Override PartName=\"/word/").append(part.partName)
                    .append("\" ContentType=\"").append(part.kind.contentType).append("\"/>")
            }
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

    private fun buildDocumentRelsXml(
        images: List<ImageEntry>,
        stylesRelId: String,
        headerFooterParts: List<HeaderFooterPart> = emptyList()
    ): String {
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
            for (part in headerFooterParts) {
                val type = if (part.kind == HeaderFooterKind.HEADER) REL_HEADER else REL_FOOTER
                append("<Relationship Id=\"").append(part.documentRelId)
                    .append("\" Type=\"").append(type)
                    .append("\" Target=\"").append(part.partName).append("\"/>")
            }
            append("</Relationships>")
        }
    }

    private fun buildPartRelsXml(images: List<ImageEntry>): String {
        return buildString {
            append(XML_HEADER)
            append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            for (entry in images) {
                append("<Relationship Id=\"").append(entry.relId)
                    .append("\" Type=\"").append(REL_IMAGE)
                    .append("\" Target=\"media/").append(entry.fileName).append("\"/>")
            }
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

    private fun buildDocumentXml(
        document: DocxDocument,
        sections: List<DocumentSection>,
        images: List<ImageEntry>,
        sectionParts: List<SectionParts>
    ): String {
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
            var pendingPageBreak = false
            var previousFooterSpec: DocxHeaderFooter? = null
            var previousEmittedNumberStart: Int? = null
            for ((sectionIndex, section) in sections.withIndex()) {
                val parts = sectionParts.getOrNull(sectionIndex)
                val sectionFooterSpec = section.footer
                val sectionNumberStart = sectionFooterSpec?.pageNumberStart
                    ?: parts?.footer?.headerFooter?.pageNumberStart
                    ?: parts?.footerPageNumberStart
                val sameFooterSpec = sectionIndex > 0 &&
                    previousFooterSpec == sectionFooterSpec
                val emitPageNumberStart = sectionNumberStart != null &&
                    sectionNumberStart > 0 &&
                    !(sameFooterSpec && sectionNumberStart == previousEmittedNumberStart)
                val sectionUsableHeightTwips = (section.pageSetup.pageHeightTwips -
                    section.pageSetup.margins.topTwips -
                    section.pageSetup.margins.bottomTwips).coerceAtLeast(1)
                val slideSection = section.pageSetup.pageWidthTwips * 10 >
                    section.pageSetup.pageHeightTwips * 13
                val groupAnchoredImages = slideSection ||
                    hasManySymmetricColumnTables(section)
                val emitted = ArrayList<String>()
                var previousAtomWasColumnBreak = false
                var atomIndex = 0
                while (atomIndex < section.atoms.size) {
                    val atom = section.atoms[atomIndex]
                    if (atom is SectionAtom.PageBreak) {
                        pendingPageBreak = true
                        previousAtomWasColumnBreak = false
                        atomIndex++
                        continue
                    }
                    if (atom is SectionAtom.ColumnBreak) {
                        if (!previousAtomWasColumnBreak) {
                            if (pendingPageBreak) {
                                emitted.add(
                                    "<w:p><w:pPr><w:pageBreakBefore/></w:pPr></w:p>"
                                )
                                pendingPageBreak = false
                            }
                            emitted.add(COLUMN_BREAK_PARAGRAPH)
                        }
                        previousAtomWasColumnBreak = true
                        atomIndex++
                        continue
                    }
                    previousAtomWasColumnBreak = false
                    when (atom) {
                        is SectionAtom.Paragraph -> {
                            val paragraph = if (pendingPageBreak) {
                                atom.paragraph.copy(pageBreakBefore = true)
                            } else {
                                atom.paragraph
                            }
                            pendingPageBreak = false
                            emitted.add(buildParagraph(paragraph))
                        }
                        is SectionAtom.Image -> {
                            if (groupAnchoredImages &&
                                isAnchoredImage(atom.image) &&
                                imageIndex < images.size
                            ) {
                                val entries = ArrayList<ImageEntry>()
                                var nextIndex = atomIndex
                                while (nextIndex < section.atoms.size) {
                                    val nextAtom = section.atoms[nextIndex]
                                    if (nextAtom !is SectionAtom.Image ||
                                        !isAnchoredImage(nextAtom.image) ||
                                        imageIndex >= images.size
                                    ) {
                                        break
                                    }
                                    entries.add(images[imageIndex++])
                                    nextIndex++
                                }
                                if (entries.isNotEmpty()) {
                                    emitted.add(
                                        buildAnchoredImageParagraph(
                                            entries,
                                            pageBreakBefore = pendingPageBreak
                                        )
                                    )
                                    pendingPageBreak = false
                                    atomIndex = nextIndex - 1
                                }
                            } else if (imageIndex < images.size) {
                                emitted.add(
                                    buildImageParagraph(
                                        images[imageIndex++],
                                        pageBreakBefore = pendingPageBreak
                                    )
                                )
                                pendingPageBreak = false
                            }
                        }
                        is SectionAtom.Rule -> {
                            emitted.add(
                                buildRule(atom.rule, pageBreakBefore = pendingPageBreak)
                            )
                            pendingPageBreak = false
                        }
                        is SectionAtom.Table -> {
                            emitted.add(
                                buildTable(
                                    atom.table,
                                    pageBreakBefore = pendingPageBreak,
                                    usableHeightTwips = sectionUsableHeightTwips,
                                    nextImage = { pbb, suppressKeepNext ->
                                        if (imageIndex < images.size) {
                                            buildImageParagraph(
                                                images[imageIndex++],
                                                pbb,
                                                suppressKeepNext
                                            )
                                        } else {
                                            null
                                        }
                                    }
                                )
                            )
                            pendingPageBreak = false
                        }
                        SectionAtom.PageBreak, SectionAtom.ColumnBreak -> Unit
                    }
                    atomIndex++
                }
                if (sectionIndex < lastSectionIndex) {
                    val sectPr = buildSectPr(
                        section.pageSetup,
                        section.columns,
                        sectionType(sectionIndex, section),
                        parts,
                        emitPageNumberStart
                    )
                    if (emitted.isEmpty() || emitted.last().startsWith("<w:tbl>")) {
                        emitted.add(buildMinimalSectionParagraph(sectPr))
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
                            sectionType(sectionIndex, section),
                            parts,
                            emitPageNumberStart
                        )
                    )
                }
                previousFooterSpec = sectionFooterSpec
                if (emitPageNumberStart) {
                    previousEmittedNumberStart = sectionNumberStart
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
        val firstPage = document.pages.firstOrNull()
        val firstSetup = firstPage?.pageSetup ?: defaultSetup
        var current = DocumentSection(
            DocxColumns(),
            continuous = false,
            pageSetup = firstSetup,
            header = firstPage?.header,
            footer = firstPage?.footer,
            firstHeader = firstPage?.firstHeader
        )
        var currentFromDistinctPageSetup = false
        var previousSetup = firstSetup
        var previousHeader: DocxHeaderFooter? = firstPage?.header
        var previousFooter: DocxHeaderFooter? = firstPage?.footer
        var previousFirstHeader: DocxHeaderFooter? = firstPage?.firstHeader
        document.pages.forEachIndexed { pageIndex, page ->
            val effectiveSetup = page.pageSetup ?: defaultSetup
            val pageHeader = page.header
            val pageFooter = page.footer
            val pageFirstHeader = page.firstHeader
            var pageStartsWithNewSetup = false
            if (pageIndex > 0) {
                val headerFooterChanged = pageHeader !== previousHeader ||
                    pageFooter !== previousFooter ||
                    pageFirstHeader !== previousFirstHeader
                if (effectiveSetup != previousSetup || headerFooterChanged) {
                    sections.add(current)
                    current = DocumentSection(
                        DocxColumns(),
                        continuous = false,
                        pageSetup = effectiveSetup,
                        header = pageHeader,
                        footer = pageFooter,
                        firstHeader = pageFirstHeader
                    )
                    currentFromDistinctPageSetup = effectiveSetup != previousSetup
                    pageStartsWithNewSetup = true
                } else {
                    current.atoms.add(SectionAtom.PageBreak)
                }
            }
            for (block in page.blocks) {
                when (block) {
                    is DocxBlock.Table -> appendTableAtom(current.atoms, block)
                    is DocxBlock.ColumnsStart -> {
                        if (current.atoms.isEmpty() &&
                            pageStartsWithNewSetup &&
                            current.pageSetup == effectiveSetup
                        ) {
                            current = DocumentSection(
                                block.columns,
                                continuous = false,
                                pageSetup = current.pageSetup,
                                header = pageHeader,
                                footer = pageFooter,
                                firstHeader = pageFirstHeader
                            )
                        } else if (current.atoms.isEmpty() && sections.isEmpty()) {
                            current = DocumentSection(
                                block.columns,
                                block.continuous,
                                pageSetup = current.pageSetup,
                                header = pageHeader,
                                footer = pageFooter,
                                firstHeader = pageFirstHeader
                            )
                        } else {
                            if (current.atoms.isNotEmpty()) sections.add(current)
                            pageStartsWithNewSetup = false
                            current = DocumentSection(
                                block.columns,
                                block.continuous,
                                pageSetup = current.pageSetup,
                                header = pageHeader,
                                footer = pageFooter,
                                firstHeader = pageFirstHeader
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
            previousHeader = pageHeader
            previousFooter = pageFooter
            previousFirstHeader = pageFirstHeader
        }
        if (current.atoms.isNotEmpty() || sections.isEmpty() || currentFromDistinctPageSetup) {
            sections.add(current)
        }
        return sections
    }

    private fun appendTableAtom(
        atoms: MutableList<SectionAtom>,
        table: DocxBlock.Table
    ) {
        if (atoms.isNotEmpty()) {
            val lastIndex = atoms.lastIndex
            val last = atoms[lastIndex]
            if (last is SectionAtom.Table && canMergeTables(last.table, table)) {
                mergeTableInto(atoms, lastIndex, table)
                return
            }
        }
        atoms.add(SectionAtom.Table(table))
    }

    private fun mergeTableInto(
        atoms: MutableList<SectionAtom>,
        tableIndex: Int,
        table: DocxBlock.Table
    ) {
        val existing = (atoms[tableIndex] as SectionAtom.Table).table
        val grid = existing.columnWidthsTwips
        val incomingRows = table.rows.map { row ->
            val cells = row.cells.mapIndexed { cellIndex, cell ->
                val width = grid.getOrNull(cellIndex)
                if (width != null && cell.widthTwips != width) {
                    cell.copy(widthTwips = width)
                } else {
                    cell
                }
            }
            row.copy(cells = cells)
        }
        atoms[tableIndex] = SectionAtom.Table(
            existing.copy(rows = existing.rows + incomingRows)
        )
    }

    private fun canMergeTables(first: DocxBlock.Table, second: DocxBlock.Table): Boolean {
        if (first.columnWidthsTwips.size != second.columnWidthsTwips.size) return false
        val firstCells = first.rows.firstOrNull()?.cells?.size
        if (firstCells == null || firstCells != second.columnWidthsTwips.size) return false
        return second.rows.all { it.cells.size == firstCells }
    }

    private fun sectionType(sectionIndex: Int, section: DocumentSection): String? {
        if (sectionIndex == 0) return null
        return if (section.continuous) "continuous" else "nextPage"
    }

    private fun buildSectPr(
        pageSetup: DocxPageSetup,
        columns: DocxColumns,
        sectionType: String?,
        parts: SectionParts? = null,
        emitPageNumberStart: Boolean = true
    ): String {
        val width = pageSetup.pageWidthTwips.coerceAtLeast(1)
        val height = pageSetup.pageHeightTwips.coerceAtLeast(1)
        val margins = pageSetup.margins
        val marginTop = margins.topTwips.coerceAtLeast(0)
        val marginRight = margins.rightTwips.coerceAtLeast(0)
        val marginBottom = margins.bottomTwips.coerceAtLeast(0)
        val marginLeft = margins.leftTwips.coerceAtLeast(0)
        val headerDistance = parts?.header?.headerFooter?.distanceTwips?.coerceAtLeast(0)
            ?: parts?.firstHeader?.headerFooter?.distanceTwips?.coerceAtLeast(0)
            ?: 708
        val footerDistance = parts?.footer?.headerFooter?.distanceTwips?.coerceAtLeast(0) ?: 708
        val pageNumberStart = parts?.footer?.headerFooter?.pageNumberStart
            ?: parts?.footerPageNumberStart
        return buildString {
            append("<w:sectPr>")
            val headerPart = parts?.header
            if (headerPart != null) {
                append("<w:headerReference w:type=\"default\" r:id=\"")
                    .append(headerPart.documentRelId).append("\"/>")
            }
            val firstHeaderPart = parts?.firstHeader
            if (firstHeaderPart != null) {
                append("<w:headerReference w:type=\"first\" r:id=\"")
                    .append(firstHeaderPart.documentRelId).append("\"/>")
            }
            val footerPart = parts?.footer
            if (footerPart != null) {
                append("<w:footerReference w:type=\"default\" r:id=\"")
                    .append(footerPart.documentRelId).append("\"/>")
            }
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
                .append("\" w:header=\"").append(headerDistance)
                .append("\" w:footer=\"").append(footerDistance)
                .append("\" w:gutter=\"0\"/>")
            if (emitPageNumberStart && pageNumberStart != null && pageNumberStart > 0) {
                append("<w:pgNumType w:start=\"").append(pageNumberStart).append("\"/>")
            }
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
            if (firstHeaderPart != null) {
                append("<w:titlePg/>")
            }
            append("</w:sectPr>")
        }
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
            paragraph.indentLeftTwips != 0 ||
            paragraph.firstLineIndentTwips != 0 ||
            paragraph.lineSpacingTwips > 0 ||
            paragraph.keepNext ||
            paragraph.keepLines ||
            paragraph.tabStopsTwips.isNotEmpty() ||
            paragraph.rightTabStopsTwips.isNotEmpty() ||
            paragraph.pageBreakBefore ||
            paragraph.markRun != null
        if (paragraph.runs.isEmpty() && !hasProps) {
            return "<w:p/>"
        }
        return buildString {
            append("<w:p>")
            if (hasProps) {
                append("<w:pPr>")
                if (paragraph.keepNext) append("<w:keepNext/>")
                if (paragraph.keepLines) append("<w:keepLines/>")
                if (paragraph.pageBreakBefore) append("<w:pageBreakBefore/>")
                val leftTabStops = paragraph.tabStopsTwips
                    .filter { it > 0 }
                    .map { it.coerceAtMost(31680) }
                    .distinct()
                    .sorted()
                    .map { it to "left" }
                val rightTabStops = paragraph.rightTabStopsTwips
                    .filter { it > 0 }
                    .map { it.coerceAtMost(31680) }
                    .distinct()
                    .sorted()
                    .map { it to "right" }
                val tabStops = (leftTabStops + rightTabStops)
                    .distinctBy { it.first }
                    .sortedBy { it.first }
                if (tabStops.isNotEmpty()) {
                    append("<w:tabs>")
                    for ((pos, align) in tabStops) {
                        append("<w:tab w:val=\"").append(align).append("\" w:pos=\"")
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
                if (paragraph.indentLeftTwips != 0 || paragraph.firstLineIndentTwips != 0) {
                    append("<w:ind")
                    if (paragraph.indentLeftTwips != 0) {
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
                val markRun = paragraph.markRun
                if (markRun != null) {
                    append("<w:rPr>")
                    val markFamily = markRun.fontFamily?.trim()
                    if (!markFamily.isNullOrEmpty()) {
                        val escapedFamily = escapeXml(markFamily)
                        append("<w:rFonts w:ascii=\"").append(escapedFamily)
                            .append("\" w:hAnsi=\"").append(escapedFamily).append("\"/>")
                    }
                    if (markRun.bold) append("<w:b/>")
                    if (markRun.italic) append("<w:i/>")
                    val markSize = markRun.sizePt
                    if (markSize != null && markSize > 0f) {
                        val halfPoints = (markSize * 2f).roundToInt().coerceAtLeast(1)
                        append("<w:sz w:val=\"").append(halfPoints).append("\"/>")
                        append("<w:szCs w:val=\"").append(halfPoints).append("\"/>")
                    }
                    append("</w:rPr>")
                }
                append("</w:pPr>")
            }
            for (run in paragraph.runs) {
                val fieldCode = run.fieldCode
                if (!fieldCode.isNullOrBlank()) {
                    appendFieldRun(run, fieldCode)
                } else {
                    append(buildRun(run))
                }
            }
            append("</w:p>")
        }
    }

    private fun StringBuilder.appendFieldRun(run: DocxRun, fieldCode: String) {
        append("<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>")
        append("<w:r><w:instrText xml:space=\"preserve\">")
            .append(escapeXml(fieldCode))
            .append("</w:instrText></w:r>")
        append("<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>")
        append(buildRun(run.copy(fieldCode = null)))
        append("<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>")
    }

    private fun buildRule(rule: DocxBlock.Rule, pageBreakBefore: Boolean = false): String {
        val thickness = rule.thicknessPt
        val lineSize = if (thickness.isFinite()) {
            (thickness * 8f).roundToInt().coerceIn(2, 96)
        } else {
            6
        }
        val indentLeft = rule.indentLeftTwips
        val indentRight = rule.indentRightTwips
        val before = if (rule.compact) 0 else rule.spaceBeforeTwips.coerceAtLeast(0)
        val line = 1
        return buildString {
            append("<w:p><w:pPr>")
            if (pageBreakBefore) append("<w:pageBreakBefore/>")
            append("<w:pBdr><w:bottom w:val=\"single\" w:sz=\"").append(lineSize)
                .append("\" w:space=\"0\" w:color=\"auto\"/></w:pBdr>")
            append("<w:spacing w:before=\"").append(before)
                .append("\" w:after=\"0\" w:line=\"").append(line)
                .append("\" w:lineRule=\"exact\"/>")
            if (indentLeft != 0 || indentRight != 0) {
                append("<w:ind")
                if (indentLeft != 0) {
                    append(" w:left=\"").append(indentLeft).append("\"")
                }
                if (indentRight != 0) {
                    append(" w:right=\"").append(indentRight).append("\"")
                }
                append("/>")
            }
            append("<w:rPr><w:sz w:val=\"2\"/></w:rPr>")
            append("</w:pPr></w:p>")
        }
    }

    private fun buildTable(
        table: DocxBlock.Table,
        pageBreakBefore: Boolean,
        usableHeightTwips: Int,
        nextImage: (Boolean, Boolean) -> String?
    ): String {
        if (table.rows.isEmpty()) return ""
        val grid = table.columnWidthsTwips.map { it.coerceAtLeast(1) }
        val totalWidth = grid.sum().coerceAtLeast(1)
        return buildString {
            append("<w:tbl>")
            append("<w:tblPr>")
            append("<w:tblW w:w=\"").append(totalWidth).append("\" w:type=\"dxa\"/>")
            append("<w:tblInd w:w=\"0\" w:type=\"dxa\"/>")
            append("<w:tblBorders>")
            for (edge in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
                append("<w:").append(edge).append(" w:val=\"nil\"/>")
            }
            append("</w:tblBorders>")
            append("<w:tblLayout w:type=\"fixed\"/>")
            append("<w:tblCellMar>")
            for (edge in listOf("top", "left", "bottom", "right")) {
                append("<w:").append(edge).append(" w:w=\"0\" w:type=\"dxa\"/>")
            }
            append("</w:tblCellMar>")
            append("</w:tblPr>")
            append("<w:tblGrid>")
            for (width in grid) {
                append("<w:gridCol w:w=\"").append(width).append("\"/>")
            }
            append("</w:tblGrid>")
            for ((rowIndex, row) in table.rows.withIndex()) {
                append("<w:tr>")
                val rowHeightTwips = estimateTableRowHeightTwips(row, grid)
                if (usableHeightTwips <= 0 || rowHeightTwips <= usableHeightTwips) {
                    append("<w:trPr><w:cantSplit/></w:trPr>")
                }
                for ((cellIndex, cell) in row.cells.withIndex()) {
                    val cellWidth = tableCellWidthTwips(grid, cell, cellIndex)
                    append("<w:tc>")
                    append("<w:tcPr>")
                    append("<w:tcW w:w=\"").append(cellWidth)
                        .append("\" w:type=\"dxa\"/>")
                    append("<w:tcMar>")
                    for (edge in listOf("top", "left", "bottom", "right")) {
                        append("<w:").append(edge)
                            .append(" w:w=\"0\" w:type=\"dxa\"/>")
                    }
                    append("</w:tcMar>")
                    append("<w:vAlign w:val=\"top\"/>")
                    append("</w:tcPr>")
                    val rowPageBreak = row.pageBreakBefore ||
                        (pageBreakBefore && rowIndex == 0)
                    val cellPageBreak = rowPageBreak && cellIndex == 0
                    append(
                        buildTableCellContent(
                            cell,
                            cellPageBreak,
                            usableHeightTwips,
                            nextImage
                        )
                    )
                    append("</w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl>")
        }
    }

    private fun buildTableCellContent(
        cell: DocxTableCell,
        pageBreakBefore: Boolean,
        usableHeightTwips: Int,
        nextImage: (Boolean, Boolean) -> String?
    ): String {
        val xml = ArrayList<String>()
        var pendingPageBreak = pageBreakBefore
        for (block in cell.blocks) {
            when (block) {
                is DocxBlock.Paragraph -> {
                    val base = if (block.paragraph.keepNext) {
                        block.paragraph.copy(keepNext = false)
                    } else {
                        block.paragraph
                    }
                    val paragraph = if (pendingPageBreak) {
                        base.copy(pageBreakBefore = true)
                    } else {
                        base
                    }
                    pendingPageBreak = false
                    xml.add(buildParagraph(paragraph))
                }
                is DocxBlock.Image -> {
                    val imageXml = nextImage(pendingPageBreak, true)
                    pendingPageBreak = false
                    if (imageXml != null) xml.add(imageXml)
                }
                is DocxBlock.Rule -> {
                    xml.add(buildRule(block, pageBreakBefore = pendingPageBreak))
                    pendingPageBreak = false
                }
                is DocxBlock.Table -> {
                    xml.add(
                        buildTable(
                            block,
                            pageBreakBefore = pendingPageBreak,
                            usableHeightTwips = usableHeightTwips,
                            nextImage = nextImage
                        )
                    )
                    pendingPageBreak = false
                }
                is DocxBlock.ColumnsStart, DocxBlock.ColumnBreak -> Unit
            }
        }
        if (xml.isEmpty()) {
            xml.add(
                if (pendingPageBreak) {
                    "<w:p><w:pPr><w:pageBreakBefore/></w:pPr></w:p>"
                } else {
                    "<w:p/>"
                }
            )
        }
        return xml.joinToString("")
    }

    private fun tableCellWidthTwips(
        grid: List<Int>,
        cell: DocxTableCell,
        cellIndex: Int
    ): Int {
        return when {
            cell.widthTwips > 0 -> cell.widthTwips
            cellIndex < grid.size -> grid[cellIndex]
            else -> grid.lastOrNull() ?: 1
        }.coerceAtLeast(1)
    }

    private fun estimateTableRowHeightTwips(
        row: DocxTableRow,
        grid: List<Int>
    ): Int {
        var maxHeight = 0
        for ((cellIndex, cell) in row.cells.withIndex()) {
            val width = tableCellWidthTwips(grid, cell, cellIndex)
            var cellHeight = 0
            for (block in cell.blocks) {
                cellHeight += estimateBlockHeightTwips(block, width, 0)
            }
            if (cellHeight > maxHeight) maxHeight = cellHeight
        }
        return maxHeight
    }

    private fun estimateBlockHeightTwips(
        block: DocxBlock,
        widthTwips: Int,
        depth: Int
    ): Int {
        if (depth > 4) return 0
        return when (block) {
            is DocxBlock.Paragraph -> estimateParagraphHeightTwips(
                block.paragraph,
                widthTwips
            )
            is DocxBlock.Image -> {
                val image = block.image
                val heightTwips = (image.heightEmu / 635L).toInt()
                    .coerceAtLeast(1)
                    .coerceAtMost(Int.MAX_VALUE / 2)
                heightTwips + image.spaceBeforeTwips.coerceAtLeast(0)
            }
            is DocxBlock.Rule -> block.spaceBeforeTwips.coerceAtLeast(0) + 20
            is DocxBlock.Table -> {
                val grid = block.columnWidthsTwips.map { it.coerceAtLeast(1) }
                var total = 0
                for (row in block.rows) {
                    total += if (grid.isNotEmpty()) {
                        estimateTableRowHeightTwips(row, grid)
                    } else {
                        0
                    }
                }
                total
            }
            is DocxBlock.ColumnsStart, DocxBlock.ColumnBreak -> 0
        }
    }

    private fun estimateParagraphHeightTwips(
        paragraph: DocxParagraph,
        widthTwips: Int
    ): Int {
        val text = paragraph.runs.joinToString("") { it.text }
        val maxFontSize = paragraph.runs.asSequence()
            .mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull() ?: 11f
        val linePitch = if (paragraph.lineSpacingTwips > 0) {
            paragraph.lineSpacingTwips
        } else {
            (maxFontSize * 1.15f * 20f).roundToInt().coerceAtLeast(1)
        }
        val segments = if (text.isEmpty()) listOf("") else text.split('\n')
        var lineCount = 0
        val charsPerLine = if (widthTwips > 0) {
            val usableWidthTwips = (widthTwips - 180).coerceAtLeast(360)
            val charWidthTwips = (maxFontSize * 0.5f * 20f).coerceAtLeast(1f)
            (usableWidthTwips / charWidthTwips).toInt().coerceAtLeast(4)
        } else {
            80
        }
        for (segment in segments) {
            val length = segment.length
            val segmentLines = if (paragraph.wrappedLineCount > 0 && segments.size == 1) {
                paragraph.wrappedLineCount
            } else if (length <= 0) {
                1
            } else {
                (length + charsPerLine - 1) / charsPerLine
            }
            lineCount += segmentLines.coerceAtLeast(1)
        }
        val contentHeight = lineCount.toLong() * linePitch.toLong()
        val clamped = contentHeight.coerceIn(1L, Int.MAX_VALUE.toLong() / 4).toInt()
        return clamped +
            paragraph.spaceBeforeTwips.coerceAtLeast(0) +
            paragraph.spaceAfterTwips.coerceAtLeast(0)
    }

    private fun buildRun(run: DocxRun): String {
        val family = run.fontFamily?.trim()
        val position = run.positionHalfPoints
        val hasPosition = position != null && position != 0
        val hasProps = run.bold || run.italic || run.sizePt != null ||
            !family.isNullOrEmpty() || run.charSpacingTwips != 0 ||
            run.vertAlign != null || hasPosition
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
                if (hasPosition && position != null) {
                    append("<w:position w:val=\"").append(position).append("\"/>")
                }
                val size = run.sizePt
                if (size != null && size > 0f) {
                    val halfPoints = (size * 2f).roundToInt().coerceAtLeast(1)
                    append("<w:sz w:val=\"").append(halfPoints).append("\"/>")
                    append("<w:szCs w:val=\"").append(halfPoints).append("\"/>")
                }
                when (run.vertAlign) {
                    DocxVertAlign.SUPERSCRIPT ->
                        append("<w:vertAlign w:val=\"superscript\"/>")
                    DocxVertAlign.SUBSCRIPT ->
                        append("<w:vertAlign w:val=\"subscript\"/>")
                    null -> Unit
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

    private fun buildImageParagraph(
        entry: ImageEntry,
        pageBreakBefore: Boolean = false,
        suppressKeepNext: Boolean = false
    ): String {
        val anchorX = entry.image.anchorXTwips
        val anchorY = entry.image.anchorYTwips
        if (anchorX != null && anchorY != null) {
            return buildAnchoredImageParagraph(entry, anchorX, anchorY, pageBreakBefore)
        }
        val cx = entry.image.widthEmu.coerceAtLeast(1L)
        val cy = entry.image.heightEmu.coerceAtLeast(1L)
        val id = entry.documentPrId
        return buildString {
            append("<w:p><w:pPr>")
            if (entry.image.keepNext && !suppressKeepNext) append("<w:keepNext/>")
            if (pageBreakBefore) append("<w:pageBreakBefore/>")
            val before = entry.image.spaceBeforeTwips.coerceAtLeast(0)
            if (before > 0) {
                append("<w:spacing w:before=\"").append(before).append("\" w:after=\"0\"/>")
            }
            val indentLeft = entry.image.indentLeftTwips
            if (indentLeft != null) {
                append("<w:ind w:left=\"").append(indentLeft).append("\"/>")
                append("<w:jc w:val=\"left\"/></w:pPr><w:r><w:drawing>")
            } else {
                append("<w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing>")
            }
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

    private fun hasManySymmetricColumnTables(section: DocumentSection): Boolean {
        var count = 0
        for (atom in section.atoms) {
            if (atom !is SectionAtom.Table) continue
            val table = atom.table
            val grid = table.columnWidthsTwips
            if (table.rows.size == 1 && grid.size == 3 &&
                grid[0] == grid[2] && grid[1] > 0
            ) {
                count++
                if (count >= 8) return true
            }
        }
        return false
    }

    private fun isAnchoredImage(image: DocxImage): Boolean {
        return image.anchorXTwips != null && image.anchorYTwips != null
    }

    private fun buildMinimalSectionParagraph(sectPr: String): String {
        return "<w:p><w:pPr>" +
            "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>" +
            "<w:rPr><w:sz w:val=\"2\"/></w:rPr>" +
            sectPr +
            "</w:pPr></w:p>"
    }

    private fun buildAnchoredImageParagraph(
        entry: ImageEntry,
        anchorXTwips: Int,
        anchorYTwips: Int,
        pageBreakBefore: Boolean = false
    ): String {
        return buildAnchoredImageParagraph(
            listOf(entry),
            pageBreakBefore,
            anchorXTwips,
            anchorYTwips
        )
    }

    private fun buildAnchoredImageParagraph(
        entries: List<ImageEntry>,
        pageBreakBefore: Boolean = false,
        overrideAnchorX: Int? = null,
        overrideAnchorY: Int? = null
    ): String {
        return buildString {
            append("<w:p><w:pPr>")
            if (pageBreakBefore) append("<w:pageBreakBefore/>")
            append("<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\"/>")
            append("<w:rPr><w:sz w:val=\"2\"/></w:rPr>")
            append("</w:pPr>")
            for (entry in entries) {
                val anchorX = overrideAnchorX ?: entry.image.anchorXTwips ?: 0
                val anchorY = overrideAnchorY ?: entry.image.anchorYTwips ?: 0
                append(buildAnchoredImageRun(entry, anchorX, anchorY))
            }
            append("</w:p>")
        }
    }

    private fun buildAnchoredImageRun(
        entry: ImageEntry,
        anchorXTwips: Int = entry.image.anchorXTwips ?: 0,
        anchorYTwips: Int = entry.image.anchorYTwips ?: 0
    ): String {
        val cx = entry.image.widthEmu.coerceAtLeast(1L)
        val cy = entry.image.heightEmu.coerceAtLeast(1L)
        val id = entry.documentPrId
        val offsetX = anchorXTwips.toLong() * 635L
        val offsetY = anchorYTwips.toLong() * 635L
        val relativeHeight = 251659264L + id
        return buildString {
            append("<w:r><w:drawing>")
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
            append("</w:drawing></w:r>")
        }
    }

    private fun buildHeaderFooterXml(part: HeaderFooterPart): String {
        val rootTag = part.kind.rootTag
        val imageRuns = part.images.joinToString("") { entry ->
            buildAnchoredImageRun(entry)
        }
        return buildString {
            append(XML_HEADER)
            append("<").append(rootTag)
                .append(" xmlns:w=\"").append(NS_W)
                .append("\" xmlns:r=\"").append(NS_R)
                .append("\" xmlns:wp=\"").append(NS_WP)
                .append("\" xmlns:a=\"").append(NS_A)
                .append("\" xmlns:pic=\"").append(NS_PIC).append("\">")
            val paragraphs = part.headerFooter.paragraphs
            if (paragraphs.isEmpty()) {
                if (imageRuns.isNotEmpty()) {
                    append("<w:p><w:pPr>")
                    append(
                        "<w:spacing w:before=\"0\" w:after=\"0\" " +
                            "w:line=\"20\" w:lineRule=\"exact\"/>"
                    )
                    append("<w:rPr><w:sz w:val=\"2\"/></w:rPr>")
                    append("</w:pPr>").append(imageRuns).append("</w:p>")
                }
            } else {
                for ((index, paragraph) in paragraphs.withIndex()) {
                    val paragraphXml = buildParagraph(paragraph)
                    if (index == paragraphs.lastIndex && imageRuns.isNotEmpty()) {
                        append(appendRunsToParagraph(paragraphXml, imageRuns))
                    } else {
                        append(paragraphXml)
                    }
                }
            }
            append("</").append(rootTag).append(">")
        }
    }

    private fun appendRunsToParagraph(paragraphXml: String, runsXml: String): String {
        return when {
            paragraphXml.endsWith("</w:p>") ->
                paragraphXml.removeSuffix("</w:p>") + runsXml + "</w:p>"
            paragraphXml == "<w:p/>" ->
                "<w:p>" + runsXml + "</w:p>"
            else -> paragraphXml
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

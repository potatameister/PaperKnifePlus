package com.paperknifeplus.app.data.docx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Converts an open PDFBox [PDDocument] into a [DocxDocument] model that
 * [DocxWriter] can serialize.
 *
 * The caller owns [document]; it is never modified or closed here.
 */
object PdfToDocx {

    private const val EMU_PER_PIXEL = 9525L
    private const val EMU_PER_POINT = 12700L
    private const val MIN_IMAGE_EMU = 914400L
    private const val MAX_IMAGE_DIMENSION_PX = 2000
    private const val MIN_IMAGE_DIMENSION_PX = 4
    private const val JPEG_QUALITY = 85
    private const val DEFAULT_PORTRAIT_WIDTH_TWIPS = 12240
    private const val DEFAULT_PORTRAIT_HEIGHT_TWIPS = 15840

    private data class RunStyle(
        val bold: Boolean,
        val italic: Boolean,
        val sizePt: Float?,
        val fontFamily: String
    )

    fun convert(
        document: PDDocument,
        onProgress: ((Int, Int) -> Unit)? = null
    ): DocxDocument {
        val pageCount = try {
            document.numberOfPages
        } catch (e: Exception) {
            0
        }
        if (pageCount <= 0) {
            return DocxDocument(
                pages = emptyList(),
                pageWidthTwips = DEFAULT_PORTRAIT_WIDTH_TWIPS,
                pageHeightTwips = DEFAULT_PORTRAIT_HEIGHT_TWIPS,
                landscape = false
            )
        }

        val firstPage = document.getPage(0)
        val firstSize = displaySize(firstPage)
        var displayWidthPt = firstSize.first
        var displayHeightPt = firstSize.second

        val landscape = displayWidthPt > displayHeightPt
        val pageWidthTwips = (displayWidthPt * 20f).roundToInt().coerceAtLeast(1)
        val pageHeightTwips = (displayHeightPt * 20f).roundToInt().coerceAtLeast(1)

        // Leave 1 inch margins on each side; keep at least a 1 inch usable width/height.
        val usableWidthPt = (displayWidthPt - 144f).coerceAtLeast(72f)
        val usableHeightPt = (displayHeightPt - 144f).coerceAtLeast(72f)
        val maxImageWidthEmu = (usableWidthPt * EMU_PER_POINT.toFloat()).roundToLong()
            .coerceAtLeast(MIN_IMAGE_EMU)
        val maxImageHeightEmu = (usableHeightPt * EMU_PER_POINT.toFloat()).roundToLong()
            .coerceAtLeast(MIN_IMAGE_EMU)

        val pages = ArrayList<DocxPage>(pageCount)
        for (pageIndex in 0 until pageCount) {
            val page = try {
                document.getPage(pageIndex)
            } catch (e: Exception) {
                null
            }
            if (page == null) {
                pages.add(DocxPage(paragraphs = emptyList()))
                onProgress?.invoke(pageIndex + 1, pageCount)
                continue
            }
            val pageSize = displaySize(page)
            val paragraphs = extractParagraphs(
                document,
                pageIndex + 1,
                pageSize.first,
                pageSize.second
            )
            val images = try {
                extractImages(page, maxImageWidthEmu, maxImageHeightEmu)
            } catch (o: OutOfMemoryError) {
                emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            pages.add(DocxPage(paragraphs = paragraphs, images = images))
            onProgress?.invoke(pageIndex + 1, pageCount)
        }

        return DocxDocument(
            pages = pages,
            pageWidthTwips = pageWidthTwips,
            pageHeightTwips = pageHeightTwips,
            landscape = landscape
        )
    }

    private fun displaySize(page: PDPage): Pair<Float, Float> {
        val cropBox = page.cropBox
        val box = if (cropBox != null && cropBox.width > 0f && cropBox.height > 0f) {
            cropBox
        } else {
            page.mediaBox
        }
        var width = box.width
        var height = box.height
        if (width <= 0f || height <= 0f) {
            width = PDRectangle.A4.width
            height = PDRectangle.A4.height
        }
        val rotation = ((page.rotation % 360) + 360) % 360
        if (rotation == 90 || rotation == 270) {
            val swapped = width
            width = height
            height = swapped
        }
        return width to height
    }

    private fun extractParagraphs(
        document: PDDocument,
        pageNumber: Int,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<DocxParagraph> {
        val collector = LineCollector()
        collector.sortByPosition = true
        collector.startPage = pageNumber
        collector.endPage = pageNumber
        try {
            collector.getText(document)
        } catch (e: Exception) {
            // Keep whatever lines were collected before the failure.
        }
        // Flush any pending line if the stripper did not emit a trailing line separator.
        collector.flushLine()
        return PdfTextLayout.buildParagraphs(collector.lines, pageWidthPt, pageHeightPt)
    }

    /**
     * PDFBox's PDFTextStripper invokes writeString() once per word, emits spaces
     * through writeWordSeparator(), and line endings through writeLineSeparator().
     * Accumulate runs and glyph geometry for the current line, then emit a
     * [PdfTextLine] so [PdfTextLayout] can infer paragraphs.
     */
    private class LineCollector : PDFTextStripper() {
        val lines = mutableListOf<PdfTextLine>()
        private val currentLine = mutableListOf<DocxRun>()

        private var lineLeft = Float.POSITIVE_INFINITY
        private var lineRight = Float.NEGATIVE_INFINITY
        private var lineBaseline: Float? = null
        private var lineTop = Float.POSITIVE_INFINITY
        private var lineBottom = Float.NEGATIVE_INFINITY
        private var lineFontSize = 0f
        private var lastBaseline: Float? = null

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val word = text?.replace("\r", "")?.replace("\n", "") ?: return
            if (word.isEmpty()) return
            if (word.isBlank()) {
                appendSpace()
                return
            }
            val style = styleFromPositions(textPositions)
            appendRun(word, style)
            recordGeometry(textPositions, style)
        }

        private fun recordGeometry(textPositions: MutableList<TextPosition>?, style: RunStyle) {
            val positions = textPositions ?: return
            val styleSize = style.sizePt ?: 0f
            for (position in positions) {
                try {
                    val x0 = position.xDirAdj
                    val y = position.yDirAdj
                    if (!x0.isFinite() || !y.isFinite()) continue
                    val width = position.widthDirAdj
                    val x1 = if (width.isFinite() && width >= 0f) x0 + width else x0
                    val rawHeight = position.heightDir
                    val glyphHeight = if (rawHeight.isFinite() && rawHeight > 0f) {
                        rawHeight
                    } else {
                        styleSize
                    }
                    var size = styleSize
                    val positionSize = try {
                        val inPt = position.fontSizeInPt
                        if (inPt > 0f) inPt else position.fontSize
                    } catch (e: Exception) {
                        0f
                    }
                    if (positionSize.isFinite() && positionSize > 0f && positionSize > size) {
                        size = positionSize
                    }
                    if (x0 < lineLeft) lineLeft = x0
                    if (x1 > lineRight) lineRight = x1
                    val topCandidate = y - glyphHeight
                    if (topCandidate < lineTop) lineTop = topCandidate
                    if (y > lineBottom) lineBottom = y
                    if (lineBaseline == null) lineBaseline = y
                    if (size > lineFontSize) lineFontSize = size
                } catch (e: Exception) {
                    // Skip malformed glyph geometry; keep collecting the line.
                }
            }
        }

        override fun writeWordSeparator() {
            appendSpace()
        }

        override fun writeLineSeparator() {
            flushLine()
        }

        private fun appendRun(text: String, style: RunStyle) {
            val last = currentLine.lastOrNull()
            if (last != null &&
                last.bold == style.bold &&
                last.italic == style.italic &&
                last.sizePt == style.sizePt &&
                last.fontFamily == style.fontFamily
            ) {
                currentLine[currentLine.lastIndex] = last.copy(text = last.text + text)
            } else {
                currentLine.add(
                    DocxRun(
                        text = text,
                        bold = style.bold,
                        italic = style.italic,
                        sizePt = style.sizePt,
                        fontFamily = style.fontFamily
                    )
                )
            }
        }

        private fun appendSpace() {
            val last = currentLine.lastOrNull() ?: return
            currentLine[currentLine.lastIndex] = last.copy(text = last.text + " ")
        }

        fun flushLine() {
            if (currentLine.isEmpty()) {
                resetGeometry()
                return
            }
            val runs = currentLine.toMutableList()
            while (runs.isNotEmpty()) {
                val last = runs.last()
                val trimmed = last.text.trimEnd()
                if (trimmed.isEmpty()) {
                    runs.removeAt(runs.lastIndex)
                } else {
                    if (trimmed.length != last.text.length) {
                        runs[runs.lastIndex] = last.copy(text = trimmed)
                    }
                    break
                }
            }
            currentLine.clear()
            if (runs.isEmpty()) {
                resetGeometry()
                return
            }

            val text = runs.joinToString("") { it.text }
            val runFontSize = runs.mapNotNull { it.sizePt }
                .filter { it.isFinite() && it > 0f }
                .maxOrNull() ?: 0f
            val fontSize = when {
                lineFontSize.isFinite() && lineFontSize > 0f -> lineFontSize
                runFontSize > 0f -> runFontSize
                else -> 11f
            }

            val baseline: Float
            val left: Float
            val right: Float
            val hasGeometry = lineLeft.isFinite() &&
                lineRight.isFinite() &&
                lineBaseline != null
            if (hasGeometry) {
                left = lineLeft
                right = lineRight.coerceAtLeast(left)
                baseline = lineBaseline ?: fontSize
            } else {
                val previous = lastBaseline
                baseline = if (previous != null) previous + fontSize * 1.2f else fontSize
                left = 0f
                right = 0f
            }
            val top = if (lineTop.isFinite()) minOf(lineTop, baseline) else baseline - fontSize
            val bottom = if (lineBottom.isFinite()) maxOf(lineBottom, baseline) else baseline

            lines.add(
                PdfTextLine(
                    runs = runs,
                    leftPt = left,
                    rightPt = right,
                    baselineY = baseline,
                    topY = top,
                    bottomY = bottom,
                    fontSizePt = fontSize,
                    text = text
                )
            )
            lastBaseline = baseline
            resetGeometry()
        }

        private fun resetGeometry() {
            lineLeft = Float.POSITIVE_INFINITY
            lineRight = Float.NEGATIVE_INFINITY
            lineBaseline = null
            lineTop = Float.POSITIVE_INFINITY
            lineBottom = Float.NEGATIVE_INFINITY
            lineFontSize = 0f
        }
    }

    private fun styleFromPositions(textPositions: MutableList<TextPosition>?): RunStyle {
        val position = textPositions?.firstOrNull { pos -> !pos.unicode.isNullOrBlank() }
            ?: textPositions?.firstOrNull()
        if (position == null) {
            return RunStyle(bold = false, italic = false, sizePt = null, fontFamily = "Calibri")
        }

        val fontName = try {
            position.font?.name ?: ""
        } catch (e: Exception) {
            ""
        }
        val lowerName = fontName.lowercase()

        val bold = lowerName.contains("bold") ||
            lowerName.contains("black") ||
            lowerName.contains("heavy") ||
            lowerName.contains("semibold") ||
            lowerName.contains("demi")
        val italic = lowerName.contains("italic") || lowerName.contains("oblique")

        val rawSize = try {
            val sizeInPt = position.fontSizeInPt
            if (sizeInPt > 0f) sizeInPt else position.fontSize
        } catch (e: Exception) {
            0f
        }
        val sizePt = if (rawSize > 0f) {
            val clamped = rawSize.coerceIn(4f, 96f)
            (clamped * 2f).roundToInt() / 2f
        } else {
            null
        }

        return RunStyle(
            bold = bold,
            italic = italic,
            sizePt = sizePt,
            fontFamily = mapFontFamily(lowerName)
        )
    }

    private fun mapFontFamily(lowerName: String): String {
        return when {
            lowerName.contains("mono") ||
                lowerName.contains("courier") ||
                lowerName.contains("consol") -> "Courier New"
            lowerName.contains("times") ||
                lowerName.contains("serif") ||
                lowerName.contains("roman") ||
                lowerName.contains("georgia") -> "Times New Roman"
            lowerName.contains("arial") ||
                lowerName.contains("helvetica") ||
                lowerName.contains("sans") -> "Arial"
            else -> "Calibri"
        }
    }

    private fun extractImages(
        page: PDPage,
        maxWidthEmu: Long,
        maxHeightEmu: Long
    ): List<DocxImage> {
        val xobjects = mutableListOf<PDImageXObject>()
        val processedKeys = mutableSetOf<String>()
        collectImageXObjects(page.resources, xobjects, processedKeys)
        if (xobjects.isEmpty()) return emptyList()

        val images = ArrayList<DocxImage>(xobjects.size)
        for (xobject in xobjects) {
            val converted = try {
                convertImageXObject(xobject, maxWidthEmu, maxHeightEmu)
            } catch (o: OutOfMemoryError) {
                null
            } catch (e: Exception) {
                null
            }
            if (converted != null) images.add(converted)
        }
        return images
    }

    private fun collectImageXObjects(
        resources: PDResources?,
        out: MutableList<PDImageXObject>,
        processedKeys: MutableSet<String>
    ) {
        if (resources == null) return
        for (name in resources.xObjectNames) {
            try {
                val xobject = resources.getXObject(name) ?: continue
                val key = xobject.cosObject.toString()
                if (!processedKeys.add(key)) continue
                if (xobject is PDImageXObject) {
                    out.add(xobject)
                } else if (xobject is PDFormXObject) {
                    collectImageXObjects(xobject.resources, out, processedKeys)
                }
            } catch (o: OutOfMemoryError) {
                // Skip image(s) that cannot fit in memory; keep converting the page.
            } catch (e: Exception) {
                // Skip malformed XObjects; keep converting the rest of the page.
            }
        }
    }

    private fun convertImageXObject(
        xobject: PDImageXObject,
        maxWidthEmu: Long,
        maxHeightEmu: Long
    ): DocxImage? {
        // PDImageXObject caches the decoded bitmap and may hand it out again later,
        // so the bitmap returned here must never be recycled. Only recycle bitmaps
        // created in this method (scaled and flattened copies).
        val source = try {
            xobject.image
        } catch (o: OutOfMemoryError) {
            return null
        } catch (e: Exception) {
            return null
        }
        if (source == null) return null

        var working: Bitmap = source
        var scaledBitmap: Bitmap? = null
        var flattened: Bitmap? = null
        try {
            val sourceWidth = working.width
            val sourceHeight = working.height
            if (sourceWidth < MIN_IMAGE_DIMENSION_PX || sourceHeight < MIN_IMAGE_DIMENSION_PX) {
                return null
            }

            val maxDimension = maxOf(sourceWidth, sourceHeight)
            if (maxDimension > MAX_IMAGE_DIMENSION_PX) {
                val scale = MAX_IMAGE_DIMENSION_PX.toFloat() / maxDimension.toFloat()
                val targetWidth = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
                val targetHeight = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(working, targetWidth, targetHeight, true)
                if (scaled !== source && scaled !== working) {
                    scaledBitmap = scaled
                    working = scaled
                }
            }

            val widthPx = working.width
            val heightPx = working.height
            if (widthPx <= 0 || heightPx <= 0) return null

            // Flatten transparency onto white so JPEG output matches how PDF pages render.
            val flat = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            if (flat !== source && flat !== scaledBitmap) {
                flattened = flat
            }
            val canvas = Canvas(flat)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(working, 0f, 0f, paint)

            val output = ByteArrayOutputStream()
            val compressed = flat.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            if (!compressed) return null
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) return null

            var widthEmu = widthPx.toLong() * EMU_PER_PIXEL
            var heightEmu = heightPx.toLong() * EMU_PER_PIXEL
            if (widthEmu > maxWidthEmu) {
                val ratio = maxWidthEmu.toDouble() / widthEmu.toDouble()
                widthEmu = maxWidthEmu
                heightEmu = (heightEmu.toDouble() * ratio).roundToLong().coerceAtLeast(1L)
            }
            if (heightEmu > maxHeightEmu) {
                val ratio = maxHeightEmu.toDouble() / heightEmu.toDouble()
                heightEmu = maxHeightEmu
                widthEmu = (widthEmu.toDouble() * ratio).roundToLong().coerceAtLeast(1L)
            }

            return DocxImage(
                bytes = bytes,
                extension = "jpg",
                widthEmu = widthEmu,
                heightEmu = heightEmu
            )
        } catch (o: OutOfMemoryError) {
            return null
        } catch (e: Exception) {
            return null
        } finally {
            flattened?.let { bitmap ->
                if (!bitmap.isRecycled && bitmap !== source && bitmap !== scaledBitmap) {
                    bitmap.recycle()
                }
            }
            scaledBitmap?.let { bitmap ->
                if (!bitmap.isRecycled && bitmap !== source) {
                    bitmap.recycle()
                }
            }
        }
    }
}

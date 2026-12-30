package com.paperknifeplus.app.data.docx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
        onProgress: ((Int, Int) -> Unit)? = null,
        pageBitmapProvider: ((Int, Int) -> Bitmap?)? = null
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
                pages.add(DocxPage(blocks = emptyList()))
                onProgress?.invoke(pageIndex + 1, pageCount)
                continue
            }
            val pageSize = displaySize(page)
            val widthPt = pageSize.first
            val heightPt = pageSize.second
            val figureRegions = try {
                PdfFigures.extract(
                    document,
                    page,
                    pageIndex,
                    maxImageWidthEmu,
                    maxImageHeightEmu,
                    pageBitmapProvider
                )
            } catch (o: OutOfMemoryError) {
                emptyList<PdfFigureRegion>()
            } catch (e: Exception) {
                emptyList<PdfFigureRegion>()
            }
            val rotation = ((page.rotation % 360) + 360) % 360
            val displayW = widthPt
            val displayH = heightPt
            val figureBlocks = figureRegions.mapNotNull { region ->
                mapDisplayRectToTextSpace(region.rect, displayW, displayH, rotation)?.let { rect ->
                    PdfFigureBox(rect, region.image)
                }
            }
            val textBlocks = extractBlocks(
                document,
                pageIndex + 1,
                widthPt,
                heightPt,
                figureBlocks
            )
            val blocks = if (figureRegions.isEmpty()) {
                val legacyImages = try {
                    extractImages(page, maxImageWidthEmu, maxImageHeightEmu)
                } catch (o: OutOfMemoryError) {
                    emptyList<DocxImage>()
                } catch (e: Exception) {
                    emptyList<DocxImage>()
                }
                if (legacyImages.isEmpty()) {
                    textBlocks
                } else {
                    textBlocks + legacyImages.map { DocxBlock.Image(it) }
                }
            } else {
                textBlocks
            }
            pages.add(DocxPage(blocks = blocks))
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

    /**
     * Maps a figure rect from display space (rotated page, top-left origin) back
     * to the unrotated crop-box top-left text space used by [TextPosition.xDirAdj]
     * and [TextPosition.yDirAdj]. Returns null for non-finite input.
     */
    private fun mapDisplayRectToTextSpace(
        rect: RectF,
        displayW: Float,
        displayH: Float,
        rotation: Int
    ): PdfRectBox? {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if (!left.isFinite() || !top.isFinite() ||
            !right.isFinite() || !bottom.isFinite()
        ) {
            return null
        }
        val unrotatedW = if (rotation == 90 || rotation == 270) displayH else displayW
        val unrotatedH = if (rotation == 90 || rotation == 270) displayW else displayH
        val mappedLeft: Float
        val mappedTop: Float
        val mappedRight: Float
        val mappedBottom: Float
        when (rotation) {
            90 -> {
                mappedLeft = top
                mappedTop = unrotatedH - right
                mappedRight = bottom
                mappedBottom = unrotatedH - left
            }
            180 -> {
                mappedLeft = unrotatedW - right
                mappedTop = unrotatedH - bottom
                mappedRight = unrotatedW - left
                mappedBottom = unrotatedH - top
            }
            270 -> {
                mappedLeft = unrotatedW - bottom
                mappedTop = left
                mappedRight = unrotatedW - top
                mappedBottom = right
            }
            else -> {
                mappedLeft = left
                mappedTop = top
                mappedRight = right
                mappedBottom = bottom
            }
        }
        if (!mappedLeft.isFinite() || !mappedTop.isFinite() ||
            !mappedRight.isFinite() || !mappedBottom.isFinite()
        ) {
            return null
        }
        return PdfRectBox(
            minOf(mappedLeft, mappedRight),
            minOf(mappedTop, mappedBottom),
            maxOf(mappedLeft, mappedRight),
            maxOf(mappedTop, mappedBottom)
        )
    }

    private fun extractBlocks(
        document: PDDocument,
        pageNumber: Int,
        pageWidthPt: Float,
        pageHeightPt: Float,
        figures: List<PdfFigureBox>
    ): List<DocxBlock> {
        val collector = WordCollector()
        collector.sortByPosition = true
        collector.startPage = pageNumber
        collector.endPage = pageNumber
        try {
            collector.getText(document)
        } catch (e: Exception) {
            // Keep whatever words were collected before the failure.
        }
        return PdfPageLayout.buildBlocks(
            collector.words,
            figures,
            pageWidthPt,
            pageHeightPt
        )
    }

    /**
     * PDFBox's PDFTextStripper invokes writeString() once per word. Collect each
     * word as a [PdfWord] with its own geometry so [PdfPageLayout] can drop
     * figure labels before grouping words into lines and columns.
     */
    private class WordCollector : PDFTextStripper() {
        val words = mutableListOf<PdfWord>()

        private var lastRight: Float? = null
        private var lastBaseline: Float? = null

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val word = text?.replace("\r", "")?.replace("\n", "")?.trim() ?: return
            if (word.isEmpty()) return
            val style = styleFromPositions(textPositions)

            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            var hasGeometry = false
            var firstBaseline: Float? = null
            var nonBlankBaseline: Float? = null
            var positionFontSize = 0f
            val styleSize = style.sizePt?.takeIf { it.isFinite() && it > 0f } ?: 0f

            val positions = textPositions
            if (positions != null) {
                for (position in positions) {
                    try {
                        val x0 = position.xDirAdj
                        val y = position.yDirAdj
                        if (!x0.isFinite() || !y.isFinite()) continue
                        val width = position.widthDirAdj
                        val x1 = if (width.isFinite() && width >= 0f) x0 + width else x0
                        val posSize = try {
                            val inPt = position.fontSizeInPt
                            if (inPt.isFinite() && inPt > 0f) inPt else position.fontSize
                        } catch (e: Exception) {
                            0f
                        }
                        val effectivePosSize = if (posSize.isFinite() && posSize > 0f) posSize else 0f
                        val rawHeight = try {
                            position.heightDir
                        } catch (e: Exception) {
                            0f
                        }
                        val height = when {
                            rawHeight.isFinite() && rawHeight > 0f -> rawHeight
                            effectivePosSize > 0f -> effectivePosSize
                            styleSize > 0f -> styleSize
                            else -> 11f
                        }
                        if (x0 < left) left = x0
                        if (x1 > right) right = x1
                        val topCandidate = y - height
                        if (topCandidate < top) top = topCandidate
                        if (y > bottom) bottom = y
                        if (firstBaseline == null) firstBaseline = y
                        if (nonBlankBaseline == null && !position.unicode.isNullOrBlank()) {
                            nonBlankBaseline = y
                        }
                        if (effectivePosSize > positionFontSize) positionFontSize = effectivePosSize
                        hasGeometry = true
                    } catch (e: Exception) {
                        // Skip malformed glyph geometry; keep collecting the word.
                    }
                }
            }

            val fontSize = when {
                styleSize > 0f -> styleSize
                positionFontSize.isFinite() && positionFontSize > 0f -> positionFontSize
                else -> 11f
            }

            val base = nonBlankBaseline ?: firstBaseline
            val safeLeft: Float
            val safeRight: Float
            val safeBaseline: Float
            val safeTop: Float
            val safeBottom: Float
            if (hasGeometry && left.isFinite() && right.isFinite() &&
                base != null && base.isFinite() &&
                top.isFinite() && bottom.isFinite()
            ) {
                safeLeft = left
                safeRight = if (right < left) left else right
                safeBaseline = base
                safeTop = minOf(top, base)
                safeBottom = maxOf(bottom, base)
            } else {
                val fallbackLeft = lastRight?.let { it + fontSize } ?: 0f
                val fallbackRight = fallbackLeft + word.length * 0.5f * fontSize
                val fallbackBaseline = lastBaseline ?: fontSize
                safeLeft = if (fallbackLeft.isFinite()) fallbackLeft else 0f
                safeRight = if (fallbackRight.isFinite()) {
                    maxOf(fallbackRight, safeLeft)
                } else {
                    safeLeft
                }
                safeBaseline = if (fallbackBaseline.isFinite()) fallbackBaseline else fontSize
                safeTop = safeBaseline - fontSize
                safeBottom = safeBaseline
            }

            val run = DocxRun(
                text = word,
                bold = style.bold,
                italic = style.italic,
                sizePt = style.sizePt,
                fontFamily = style.fontFamily
            )
            words.add(
                PdfWord(
                    run = run,
                    leftPt = safeLeft,
                    rightPt = safeRight,
                    baselineY = safeBaseline,
                    topY = safeTop,
                    bottomY = safeBottom,
                    fontSizePt = fontSize
                )
            )
            lastRight = safeRight
            lastBaseline = safeBaseline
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

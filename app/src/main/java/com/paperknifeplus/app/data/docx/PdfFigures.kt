package com.paperknifeplus.app.data.docx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import android.graphics.pdf.PdfRenderer
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * A clustered figure region on a PDF page, together with the rendered image
 * that should be inserted into the DOCX.
 *
 * [rect] is in display points with a top-left origin, so it can be compared
 * directly with extracted text geometry when filtering labels inside figures.
 */
data class PdfFigureRegion(
    val rect: RectF,
    val image: DocxImage
)

/**
 * A horizontal or vertical rule detected from painted vector boxes.
 * [rect] is in display points with a top-left origin.
 */
data class PdfRule(
    val rect: RectF,
    val thicknessPt: Float,
    val horizontal: Boolean
)

/**
 * Result of figure and rule extraction for one page.
 */
data class PdfGraphicsExtraction(
    val figures: List<PdfFigureRegion>,
    val rules: List<PdfRule>
)

/**
 * Collects vector shapes and images from a PDF page, clusters them into
 * figure regions and rasterizes each region as one bitmap.
 */
object PdfFigures {

    private const val RENDER_DPI = 150f
    private const val RENDER_DPI_INT = 150
    private val RENDER_SCALE = RENDER_DPI / 72f
    private const val JPEG_QUALITY = 85
    private const val EMU_PER_POINT = 12700L

    private const val MIN_RAW_BOX_DIM_PT = 2f
    private const val THIN_RULE_MIN_DIM_PT = 2.5f
    private const val THIN_RULE_MAX_DIM_PT = 40f
    private const val MIN_BOX_DIM_PT = 4f
    private const val MAX_BOX_PAGE_FRACTION = 0.85f

    private const val CLUSTER_GAP_PT = 6f
    private const val SOLID_BOX_DIM_PT = 8f
    private const val MIN_CLUSTER_DIM_PT = 10f
    private const val MIN_CLUSTER_AREA_PT2 = 150f
    private const val THIN_FILLED_BAND_MAX_HEIGHT_PT = 24f
    private const val THIN_FILLED_BAND_ASPECT_RATIO = 8f
    private const val MAX_CLUSTERS_PER_PAGE = 30
    private const val MAX_RAW_BOXES = 2000

    // Keep crop padding at zero so the image's physical size matches the source
    // figure region instead of inflating it past the PDF geometry.
    private const val CROP_PADDING_PT = 0f
    private const val MIN_CROP_PX = 4

    private const val RULE_MAX_THICKNESS_PT = 3.5f
    private const val RULE_MIN_LENGTH_PT = 18f
    private const val RULE_ASPECT_RATIO = 6f
    private const val RULE_DEFAULT_THICKNESS_PT = 0.5f
    private const val RULE_FIGURE_EXPANSION_PT = 1f
    private const val RULE_FIGURE_MAX_OVERLAP_FRACTION = 0.5f

    private enum class BoxKind { IMAGE, STROKE, FILL, FILL_STROKE }

    private data class RawBox(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val kind: BoxKind
    )

    private data class Cluster(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val hasImage: Boolean,
        val hasSolidBox: Boolean
    )

    fun extract(
        document: PDDocument,
        page: PDPage,
        pageIndex: Int,
        maxWidthEmu: Long,
        maxHeightEmu: Long,
        pageBitmapProvider: ((pageIndex: Int, dpi: Int) -> Bitmap?)? = null
    ): PdfGraphicsExtraction {
        return try {
            extractInternal(
                document,
                page,
                pageIndex,
                maxWidthEmu,
                maxHeightEmu,
                pageBitmapProvider
            )
        } catch (o: OutOfMemoryError) {
            PdfGraphicsExtraction(emptyList(), emptyList())
        } catch (e: Exception) {
            PdfGraphicsExtraction(emptyList(), emptyList())
        }
    }

    private fun extractInternal(
        document: PDDocument,
        page: PDPage,
        pageIndex: Int,
        maxWidthEmu: Long,
        maxHeightEmu: Long,
        pageBitmapProvider: ((pageIndex: Int, dpi: Int) -> Bitmap?)?
    ): PdfGraphicsExtraction {
        val empty = PdfGraphicsExtraction(emptyList(), emptyList())
        val cropBox = resolveCropBox(page) ?: return empty
        val geometry = PageGeometry(cropBox, normalizeRotation(page.rotation))
        val pageArea = geometry.widthPt * geometry.heightPt
        if (!pageArea.isFinite() || pageArea <= 0f) return empty

        val collector = FigureBoxCollector(page)
        try {
            collector.processPage(page)
        } catch (o: OutOfMemoryError) {
            // Keep whatever boxes were collected before the failure.
        } catch (e: Exception) {
            // Keep whatever boxes were collected before the failure.
        }
        if (collector.boxes.isEmpty()) return empty

        val rules = ArrayList<PdfRule>()
        val nonRuleBoxes = ArrayList<RawBox>(collector.boxes.size)
        for (box in collector.boxes) {
            val rule = classifyRule(box, geometry)
            if (rule != null) {
                rules.add(rule)
            } else {
                nonRuleBoxes.add(box)
            }
        }

        val filtered = filterBoxes(nonRuleBoxes, geometry, pageArea)
        if (filtered.isEmpty()) return PdfGraphicsExtraction(emptyList(), rules)

        val clusters = clusterBoxes(filtered)
        val accepted = selectClusters(clusters, pageArea)
        if (accepted.isEmpty()) return PdfGraphicsExtraction(emptyList(), rules)

        val pageBitmap = try {
            val provided = try {
                pageBitmapProvider?.invoke(pageIndex, RENDER_DPI_INT)
            } catch (o: OutOfMemoryError) {
                null
            } catch (e: Exception) {
                null
            }
            if (provided != null && !provided.isRecycled &&
                provided.width > 0 && provided.height > 0
            ) {
                provided
            } else {
                PDFRenderer(document).renderImageWithDPI(pageIndex, RENDER_DPI)
            }
        } catch (o: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        }
        if (pageBitmap == null || pageBitmap.isRecycled ||
            pageBitmap.width <= 0 || pageBitmap.height <= 0
        ) {
            return PdfGraphicsExtraction(emptyList(), rules)
        }

        val displayWidthPt = geometry.displayWidthPt
        val displayHeightPt = geometry.displayHeightPt
        if (!displayWidthPt.isFinite() || displayWidthPt <= 0f ||
            !displayHeightPt.isFinite() || displayHeightPt <= 0f
        ) {
            return PdfGraphicsExtraction(emptyList(), rules)
        }
        val scaleX = pageBitmap.width / displayWidthPt
        val scaleY = pageBitmap.height / displayHeightPt
        if (!scaleX.isFinite() || scaleX <= 0f || !scaleY.isFinite() || scaleY <= 0f) {
            return PdfGraphicsExtraction(emptyList(), rules)
        }

        val paddingPxX = CROP_PADDING_PT * scaleX
        val paddingPxY = CROP_PADDING_PT * scaleY
        val regions = ArrayList<PdfFigureRegion>(accepted.size)
        for (cluster in accepted) {
            try {
                val displayRect = geometry.mapRect(
                    cluster.minX,
                    cluster.minY,
                    cluster.maxX,
                    cluster.maxY,
                    1f
                )
                if (displayRect.width() <= 0f || displayRect.height() <= 0f) continue

                val pixelRect = RectF(
                    displayRect.left * scaleX,
                    displayRect.top * scaleY,
                    displayRect.right * scaleX,
                    displayRect.bottom * scaleY
                )
                val left = floor(pixelRect.left - paddingPxX)
                    .toInt()
                    .coerceIn(0, pageBitmap.width)
                val top = floor(pixelRect.top - paddingPxY)
                    .toInt()
                    .coerceIn(0, pageBitmap.height)
                val right = ceil(pixelRect.right + paddingPxX)
                    .toInt()
                    .coerceIn(0, pageBitmap.width)
                val bottom = ceil(pixelRect.bottom + paddingPxY)
                    .toInt()
                    .coerceIn(0, pageBitmap.height)
                val width = right - left
                val height = bottom - top
                if (width < MIN_CROP_PX || height < MIN_CROP_PX) continue

                val cropWidthPt = width / scaleX
                val cropHeightPt = height / scaleY
                val image = buildDocxImage(
                    pageBitmap,
                    left,
                    top,
                    width,
                    height,
                    cropWidthPt,
                    cropHeightPt,
                    maxWidthEmu,
                    maxHeightEmu
                ) ?: continue
                regions.add(PdfFigureRegion(displayRect, image))
            } catch (o: OutOfMemoryError) {
                // Skip this figure; keep extracting the rest of the page.
            } catch (e: Exception) {
                // Skip malformed regions; keep extracting the rest of the page.
            }
        }

        regions.sortWith(
            compareBy<PdfFigureRegion> { it.rect.top }.thenBy { it.rect.left }
        )
        val keptRules = rules
            .filter { rule ->
                regions.none { region -> ruleCoveredByFigure(rule, region.rect) }
            }
            .sortedWith(compareBy<PdfRule> { it.rect.top }.thenBy { it.rect.left })
        return PdfGraphicsExtraction(regions, keptRules)
    }

    private fun classifyRule(box: RawBox, geometry: PageGeometry): PdfRule? {
        if (box.kind == BoxKind.IMAGE) return null
        if (!box.minX.isFinite() || !box.minY.isFinite() ||
            !box.maxX.isFinite() || !box.maxY.isFinite()
        ) {
            return null
        }
        val rect = try {
            geometry.mapRect(box.minX, box.minY, box.maxX, box.maxY, 1f)
        } catch (e: Exception) {
            return null
        }
        if (!rect.left.isFinite() || !rect.top.isFinite() ||
            !rect.right.isFinite() || !rect.bottom.isFinite()
        ) {
            return null
        }
        val width = rect.width()
        val height = rect.height()
        if (!width.isFinite() || !height.isFinite()) return null
        if (height <= RULE_MAX_THICKNESS_PT &&
            width >= RULE_MIN_LENGTH_PT &&
            width >= height * RULE_ASPECT_RATIO
        ) {
            val thickness = if (height > 0f) height else RULE_DEFAULT_THICKNESS_PT
            return PdfRule(RectF(rect), thickness, horizontal = true)
        }
        if (width <= RULE_MAX_THICKNESS_PT &&
            height >= RULE_MIN_LENGTH_PT &&
            height >= width * RULE_ASPECT_RATIO
        ) {
            val thickness = if (width > 0f) width else RULE_DEFAULT_THICKNESS_PT
            return PdfRule(RectF(rect), thickness, horizontal = false)
        }
        return null
    }

    private fun ruleCoveredByFigure(rule: PdfRule, figure: RectF): Boolean {
        val centerX = (rule.rect.left + rule.rect.right) * 0.5f
        val centerY = (rule.rect.top + rule.rect.bottom) * 0.5f
        if (centerX >= figure.left - RULE_FIGURE_EXPANSION_PT &&
            centerX <= figure.right + RULE_FIGURE_EXPANSION_PT &&
            centerY >= figure.top - RULE_FIGURE_EXPANSION_PT &&
            centerY <= figure.bottom + RULE_FIGURE_EXPANSION_PT
        ) {
            return true
        }
        val ruleArea = rule.rect.width() * rule.rect.height()
        if (!ruleArea.isFinite() || ruleArea <= 0f) return false
        val overlapX = min(rule.rect.right, figure.right) - max(rule.rect.left, figure.left)
        val overlapY = min(rule.rect.bottom, figure.bottom) - max(rule.rect.top, figure.top)
        if (overlapX <= 0f || overlapY <= 0f) return false
        val overlapArea = overlapX * overlapY
        return overlapArea / ruleArea > RULE_FIGURE_MAX_OVERLAP_FRACTION
    }

    private fun resolveCropBox(page: PDPage): PDRectangle? {
        val cropBox = try {
            page.cropBox
        } catch (e: Exception) {
            null
        }
        if (isUsableBox(cropBox)) return cropBox
        val mediaBox = try {
            page.mediaBox
        } catch (e: Exception) {
            null
        }
        return if (isUsableBox(mediaBox)) mediaBox else null
    }

    private fun isUsableBox(box: PDRectangle?): Boolean {
        if (box == null) return false
        return box.lowerLeftX.isFinite() &&
            box.lowerLeftY.isFinite() &&
            box.width.isFinite() &&
            box.height.isFinite() &&
            box.width > 0f &&
            box.height > 0f
    }

    private fun normalizeRotation(raw: Int): Int {
        val rotation = ((raw % 360) + 360) % 360
        return when (rotation) {
            90 -> 90
            180 -> 180
            270 -> 270
            else -> 0
        }
    }

    private class PageGeometry(
        val llx: Float,
        val lly: Float,
        val widthPt: Float,
        val heightPt: Float,
        val rotation: Int
    ) {
        constructor(cropBox: PDRectangle, rotation: Int) : this(
            cropBox.lowerLeftX,
            cropBox.lowerLeftY,
            cropBox.width,
            cropBox.height,
            rotation
        )

        val displayWidthPt: Float
            get() = if (rotation == 90 || rotation == 270) heightPt else widthPt

        val displayHeightPt: Float
            get() = if (rotation == 90 || rotation == 270) widthPt else heightPt

        fun toDisplay(x: Float, y: Float, scale: Float): PointF {
            return when (rotation) {
                90 -> PointF((y - lly) * scale, (x - llx) * scale)
                180 -> PointF((widthPt - (x - llx)) * scale, (y - lly) * scale)
                270 -> PointF((heightPt - (y - lly)) * scale, (widthPt - (x - llx)) * scale)
                else -> PointF((x - llx) * scale, (heightPt - (y - lly)) * scale)
            }
        }

        fun mapRect(
            minX: Float,
            minY: Float,
            maxX: Float,
            maxY: Float,
            scale: Float
        ): RectF {
            val p0 = toDisplay(minX, minY, scale)
            val p1 = toDisplay(maxX, minY, scale)
            val p2 = toDisplay(maxX, maxY, scale)
            val p3 = toDisplay(minX, maxY, scale)
            val left = min(min(p0.x, p1.x), min(p2.x, p3.x))
            val top = min(min(p0.y, p1.y), min(p2.y, p3.y))
            val right = max(max(p0.x, p1.x), max(p2.x, p3.x))
            val bottom = max(max(p0.y, p1.y), max(p2.y, p3.y))
            return RectF(left, top, right, bottom)
        }
    }

    private fun filterBoxes(
        boxes: List<RawBox>,
        geometry: PageGeometry,
        pageArea: Float
    ): List<RawBox> {
        val result = ArrayList<RawBox>(boxes.size)
        val pageLeft = geometry.llx
        val pageBottom = geometry.lly
        val pageRight = geometry.llx + geometry.widthPt
        val pageTop = geometry.lly + geometry.heightPt
        val maxArea = pageArea * MAX_BOX_PAGE_FRACTION

        for (box in boxes) {
            if (!box.minX.isFinite() || !box.minY.isFinite() ||
                !box.maxX.isFinite() || !box.maxY.isFinite()
            ) {
                continue
            }
            val minX = max(box.minX, pageLeft)
            val minY = max(box.minY, pageBottom)
            val maxX = min(box.maxX, pageRight)
            val maxY = min(box.maxY, pageTop)
            if (minX >= maxX || minY >= maxY) continue

            val width = maxX - minX
            val height = maxY - minY
            val minDim = min(width, height)
            val maxDim = max(width, height)
            val isImage = box.kind == BoxKind.IMAGE

            if (isImage) {
                if (minDim < MIN_BOX_DIM_PT) continue
            } else {
                if (minDim < MIN_RAW_BOX_DIM_PT) continue
                if (minDim < THIN_RULE_MIN_DIM_PT && maxDim > THIN_RULE_MAX_DIM_PT) continue
                if (minDim < MIN_BOX_DIM_PT) continue
            }

            val area = width * height
            if (!area.isFinite() || area > maxArea) continue

            if (result.size >= MAX_RAW_BOXES) break
            result.add(RawBox(minX, minY, maxX, maxY, box.kind))
        }
        return result
    }

    private fun clusterBoxes(boxes: List<RawBox>): List<Cluster> {
        val clusters = ArrayList<Cluster>(boxes.size)
        for (box in boxes) {
            val width = box.maxX - box.minX
            val height = box.maxY - box.minY
            clusters.add(
                Cluster(
                    minX = box.minX,
                    minY = box.minY,
                    maxX = box.maxX,
                    maxY = box.maxY,
                    hasImage = box.kind == BoxKind.IMAGE,
                    hasSolidBox = width >= SOLID_BOX_DIM_PT && height >= SOLID_BOX_DIM_PT
                )
            )
        }

        var changed = true
        var safety = 0
        while (changed && safety < 1024) {
            changed = false
            safety++
            var i = 0
            while (i < clusters.size) {
                var j = i + 1
                while (j < clusters.size) {
                    val a = clusters[i]
                    val b = clusters[j]
                    if (overlapsWithGap(a, b, CLUSTER_GAP_PT)) {
                        clusters[i] = Cluster(
                            minX = min(a.minX, b.minX),
                            minY = min(a.minY, b.minY),
                            maxX = max(a.maxX, b.maxX),
                            maxY = max(a.maxY, b.maxY),
                            hasImage = a.hasImage || b.hasImage,
                            hasSolidBox = a.hasSolidBox || b.hasSolidBox
                        )
                        clusters.removeAt(j)
                        changed = true
                    } else {
                        j++
                    }
                }
                i++
            }
        }
        return clusters
    }

    private fun overlapsWithGap(a: Cluster, b: Cluster, gap: Float): Boolean {
        return a.minX - gap <= b.maxX &&
            a.maxX + gap >= b.minX &&
            a.minY - gap <= b.maxY &&
            a.maxY + gap >= b.minY
    }

    private fun selectClusters(clusters: List<Cluster>, pageArea: Float): List<Cluster> {
        val accepted = ArrayList<Cluster>(clusters.size)
        val maxArea = pageArea * MAX_BOX_PAGE_FRACTION
        for (cluster in clusters) {
            val width = cluster.maxX - cluster.minX
            val height = cluster.maxY - cluster.minY
            if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) continue
            if (isThinFilledBand(cluster.hasImage, width, height)) continue
            if (!cluster.hasImage && !cluster.hasSolidBox) continue
            val area = width * height
            if (!area.isFinite() || area > maxArea) continue
            if (min(width, height) < MIN_CLUSTER_DIM_PT) continue
            if (area < MIN_CLUSTER_AREA_PT2) continue
            accepted.add(cluster)
        }
        if (accepted.size <= MAX_CLUSTERS_PER_PAGE) return accepted
        accepted.sortByDescending { cluster ->
            (cluster.maxX - cluster.minX) * (cluster.maxY - cluster.minY)
        }
        return accepted.take(MAX_CLUSTERS_PER_PAGE)
    }

    internal fun isThinFilledBand(hasImage: Boolean, width: Float, height: Float): Boolean {
        if (hasImage) return false
        if (!width.isFinite() || !height.isFinite()) return false
        if (height <= 0f || width <= 0f) return false
        return height <= THIN_FILLED_BAND_MAX_HEIGHT_PT &&
            width >= THIN_FILLED_BAND_ASPECT_RATIO * height
    }

    private fun buildDocxImage(
        pageBitmap: Bitmap,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        displayWidthPt: Float,
        displayHeightPt: Float,
        maxWidthEmu: Long,
        maxHeightEmu: Long
    ): DocxImage? {
        if (width < MIN_CROP_PX || height < MIN_CROP_PX) return null
        if (left < 0 || top < 0 ||
            left + width > pageBitmap.width ||
            top + height > pageBitmap.height
        ) {
            return null
        }
        var crop: Bitmap? = null
        var flattened: Bitmap? = null
        try {
            val cropBitmap = Bitmap.createBitmap(pageBitmap, left, top, width, height)
            crop = cropBitmap
            val cropWidth = cropBitmap.width
            val cropHeight = cropBitmap.height
            if (cropWidth < MIN_CROP_PX || cropHeight < MIN_CROP_PX) return null

            // Flatten onto white so the JPEG matches how the PDF page renders.
            val flatBitmap = Bitmap.createBitmap(cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
            flattened = flatBitmap
            val canvas = Canvas(flatBitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(cropBitmap, 0f, 0f, paint)

            val output = ByteArrayOutputStream()
            val compressed = flatBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            if (!compressed) return null
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) return null

            val widthPt = if (displayWidthPt.isFinite() && displayWidthPt > 0f) {
                displayWidthPt
            } else {
                cropWidth / RENDER_SCALE
            }
            val heightPt = if (displayHeightPt.isFinite() && displayHeightPt > 0f) {
                displayHeightPt
            } else {
                cropHeight / RENDER_SCALE
            }
            var widthEmu = (widthPt * EMU_PER_POINT).roundToLong().coerceAtLeast(1L)
            var heightEmu = (heightPt * EMU_PER_POINT).roundToLong().coerceAtLeast(1L)
            val maxWidth = maxWidthEmu.coerceAtLeast(1L)
            val maxHeight = maxHeightEmu.coerceAtLeast(1L)
            if (widthEmu > maxWidth) {
                val ratio = maxWidth.toDouble() / widthEmu.toDouble()
                widthEmu = maxWidth
                heightEmu = (heightEmu.toDouble() * ratio).roundToLong().coerceAtLeast(1L)
            }
            if (heightEmu > maxHeight) {
                val ratio = maxHeight.toDouble() / heightEmu.toDouble()
                heightEmu = maxHeight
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
                if (!bitmap.isRecycled && bitmap !== pageBitmap && bitmap !== crop) {
                    bitmap.recycle()
                }
            }
            crop?.let { bitmap ->
                if (!bitmap.isRecycled && bitmap !== pageBitmap && bitmap !== flattened) {
                    bitmap.recycle()
                }
            }
        }
    }

    /**
     * Walks the page content stream and records painted image/vector boxes in
     * user space. Path coordinates arrive already transformed by the CTM.
     */
    private class FigureBoxCollector(page: PDPage) : PDFGraphicsStreamEngine(page) {

        val boxes = ArrayList<RawBox>()

        private val pendingPath = Path()
        private var clipFillType: Path.FillType? = null
        private var currentPoint: PointF? = null

        private var hasPathBounds = false
        private var pathMinX = 0f
        private var pathMinY = 0f
        private var pathMaxX = 0f
        private var pathMaxY = 0f

        override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) {
            try {
                addPoint(p0.x, p0.y)
                addPoint(p1.x, p1.y)
                addPoint(p2.x, p2.y)
                addPoint(p3.x, p3.y)
                pendingPath.moveTo(p0.x, p0.y)
                pendingPath.lineTo(p1.x, p1.y)
                pendingPath.lineTo(p2.x, p2.y)
                pendingPath.lineTo(p3.x, p3.y)
                pendingPath.close()
                currentPoint = PointF(p0.x, p0.y)
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun drawImage(pdImage: PDImage) {
            try {
                val ctm = graphicsState.currentTransformationMatrix
                val p0 = ctm.transformPoint(0f, 0f)
                val p1 = ctm.transformPoint(1f, 0f)
                val p2 = ctm.transformPoint(1f, 1f)
                val p3 = ctm.transformPoint(0f, 1f)
                val minX = min(min(p0.x, p1.x), min(p2.x, p3.x))
                val minY = min(min(p0.y, p1.y), min(p2.y, p3.y))
                val maxX = max(max(p0.x, p1.x), max(p2.x, p3.x))
                val maxY = max(max(p0.y, p1.y), max(p2.y, p3.y))
                val clipped = intersectWithClip(minX, minY, maxX, maxY) ?: return
                if (boxes.size < MAX_RAW_BOXES) {
                    boxes.add(
                        RawBox(clipped[0], clipped[1], clipped[2], clipped[3], BoxKind.IMAGE)
                    )
                }
            } catch (o: OutOfMemoryError) {
                // Skip this image box.
            } catch (e: Exception) {
                // Skip malformed image data.
            }
        }

        override fun clip(windingRule: Path.FillType) {
            try {
                // Applied when the succeeding painting/end-path operator runs.
                clipFillType = windingRule
            } catch (e: Exception) {
                // Ignore clipping errors.
            }
        }

        override fun moveTo(x: Float, y: Float) {
            try {
                addPoint(x, y)
                pendingPath.moveTo(x, y)
                currentPoint = PointF(x, y)
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun lineTo(x: Float, y: Float) {
            try {
                addPoint(x, y)
                pendingPath.lineTo(x, y)
                currentPoint = PointF(x, y)
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun curveTo(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float
        ) {
            try {
                addPoint(x1, y1)
                addPoint(x2, y2)
                addPoint(x3, y3)
                pendingPath.cubicTo(x1, y1, x2, y2, x3, y3)
                currentPoint = PointF(x3, y3)
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun getCurrentPoint(): PointF? {
            return currentPoint?.let { PointF(it.x, it.y) }
        }

        override fun closePath() {
            try {
                pendingPath.close()
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun endPath() {
            try {
                applyPendingClip()
            } catch (e: Exception) {
                // Ignore clipping errors.
            } finally {
                resetPath()
            }
        }

        override fun strokePath() {
            emitPath(BoxKind.STROKE, stroked = true)
        }

        override fun fillPath(windingRule: Path.FillType) {
            emitPath(BoxKind.FILL, stroked = false)
        }

        override fun fillAndStrokePath(windingRule: Path.FillType) {
            emitPath(BoxKind.FILL_STROKE, stroked = true)
        }

        override fun shadingFill(shadingName: COSName) {
            // Shading fills have no path geometry; ignore them.
        }

        private fun addPoint(x: Float, y: Float) {
            if (!x.isFinite() || !y.isFinite()) return
            if (!hasPathBounds) {
                hasPathBounds = true
                pathMinX = x
                pathMinY = y
                pathMaxX = x
                pathMaxY = y
            } else {
                if (x < pathMinX) pathMinX = x
                if (x > pathMaxX) pathMaxX = x
                if (y < pathMinY) pathMinY = y
                if (y > pathMaxY) pathMaxY = y
            }
        }

        private fun emitPath(kind: BoxKind, stroked: Boolean) {
            try {
                applyPendingClip()
                if (!hasPathBounds) return
                var minX = pathMinX
                var minY = pathMinY
                var maxX = pathMaxX
                var maxY = pathMaxY
                if (stroked) {
                    val slack = strokeSlack()
                    if (slack.isFinite() && slack > 0f) {
                        minX -= slack
                        minY -= slack
                        maxX += slack
                        maxY += slack
                    }
                }
                val clipped = intersectWithClip(minX, minY, maxX, maxY) ?: return
                if (boxes.size < MAX_RAW_BOXES) {
                    boxes.add(RawBox(clipped[0], clipped[1], clipped[2], clipped[3], kind))
                }
            } catch (o: OutOfMemoryError) {
                // Skip this path box.
            } catch (e: Exception) {
                // Skip malformed path data.
            } finally {
                resetPath()
            }
        }

        private fun strokeSlack(): Float {
            return try {
                val width = transformWidth(graphicsState.lineWidth)
                if (width.isFinite() && width > 0f) width * 0.5f else 0f
            } catch (e: Exception) {
                0f
            }
        }

        private fun applyPendingClip() {
            val fillType = clipFillType ?: return
            clipFillType = null
            try {
                if (!pendingPath.isEmpty()) {
                    pendingPath.fillType = fillType
                    graphicsState.intersectClippingPath(pendingPath)
                }
            } catch (e: Exception) {
                // Ignore clipping errors.
            }
        }

        private fun intersectWithClip(
            minX: Float,
            minY: Float,
            maxX: Float,
            maxY: Float
        ): FloatArray? {
            var left = minX
            var top = minY
            var right = maxX
            var bottom = maxY
            if (!left.isFinite() || !top.isFinite() ||
                !right.isFinite() || !bottom.isFinite()
            ) {
                return null
            }
            if (right <= left || bottom <= top) return null
            try {
                val region: Region = graphicsState.currentClippingPath
                if (!region.isEmpty()) {
                    val bounds = region.bounds
                    if (bounds != null) {
                        val width = bounds.width()
                        val height = bounds.height()
                        if (width > 0 && height > 0) {
                            left = max(left, bounds.left.toFloat())
                            top = max(top, bounds.top.toFloat())
                            right = min(right, bounds.right.toFloat())
                            bottom = min(bottom, bounds.bottom.toFloat())
                        }
                    }
                }
            } catch (e: Exception) {
                // Fall back to the unclipped box.
            }
            if (!left.isFinite() || !top.isFinite() ||
                !right.isFinite() || !bottom.isFinite()
            ) {
                return null
            }
            if (right <= left || bottom <= top) return null
            return floatArrayOf(left, top, right, bottom)
        }

        private fun resetPath() {
            hasPathBounds = false
            pathMinX = 0f
            pathMinY = 0f
            pathMaxX = 0f
            pathMaxY = 0f
            currentPoint = null
            try {
                pendingPath.reset()
            } catch (e: Exception) {
                // Ignore reset errors.
            }
        }
    }
}

/**
 * Renders a single page using Android's native [PdfRenderer] at the given DPI.
 * Returns null when the renderer is closed, the page index is out of range,
 * or rendering fails. The caller owns both the renderer and the returned bitmap.
 */
fun renderNativePdfPage(
    renderer: PdfRenderer,
    pageIndex: Int,
    dpi: Int
): Bitmap? {
    if (dpi <= 0) return null
    var page: PdfRenderer.Page? = null
    return try {
        val pageCount = renderer.pageCount
        if (pageIndex < 0 || pageIndex >= pageCount) return null
        val currentPage = renderer.openPage(pageIndex)
        page = currentPage
        val pageWidth = currentPage.width
        val pageHeight = currentPage.height
        if (pageWidth <= 0 || pageHeight <= 0) return null
        val width = (pageWidth * dpi / 72f).roundToInt().coerceAtLeast(1)
        val height = (pageHeight * dpi / 72f).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        currentPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        bitmap
    } catch (o: OutOfMemoryError) {
        null
    } catch (e: Exception) {
        null
    } finally {
        try {
            page?.close()
        } catch (e: Exception) {
            // Ignore close errors.
        }
    }
}

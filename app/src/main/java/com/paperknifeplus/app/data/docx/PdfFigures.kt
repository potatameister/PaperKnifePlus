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
    val rules: List<PdfRule>,
    val imageAreaFraction: Float = 0f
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
    private const val SIMPLE_FILL_ATTACH_MARGIN_PT = 20f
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
        val kind: BoxKind,
        val artwork: Boolean = false,
        val stroke: Boolean = false,
        val complex: Boolean = false,
        val white: Boolean = false
    )

    private data class Cluster(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val contentMinX: Float,
        val contentMinY: Float,
        val contentMaxX: Float,
        val contentMaxY: Float,
        val fillMinX: Float,
        val fillMinY: Float,
        val fillMaxX: Float,
        val fillMaxY: Float,
        val hasImage: Boolean,
        val hasArtwork: Boolean,
        val hasSolidBox: Boolean,
        val boxCount: Int,
        val artworkBoxes: Int,
        val strokeBoxes: Int,
        val complexBoxes: Int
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

        var imageAreaFraction = 0f
        val pageLeft = geometry.llx
        val pageBottom = geometry.lly
        val pageRight = geometry.llx + geometry.widthPt
        val pageTop = geometry.lly + geometry.heightPt
        for (box in collector.boxes) {
            if (box.kind != BoxKind.IMAGE) continue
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
            val fraction = ((maxX - minX) * (maxY - minY)) / pageArea
            if (fraction.isFinite() && fraction > imageAreaFraction) {
                imageAreaFraction = fraction
            }
        }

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
        if (filtered.isEmpty()) {
            return PdfGraphicsExtraction(emptyList(), rules, imageAreaFraction)
        }

        val clusters = clusterBoxes(filtered)
        val accepted = selectClusters(clusters, pageArea, geometry.displayWidthPt)
        if (accepted.isEmpty()) {
            return PdfGraphicsExtraction(emptyList(), rules, imageAreaFraction)
        }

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
            return PdfGraphicsExtraction(emptyList(), rules, imageAreaFraction)
        }

        val displayWidthPt = geometry.displayWidthPt
        val displayHeightPt = geometry.displayHeightPt
        if (!displayWidthPt.isFinite() || displayWidthPt <= 0f ||
            !displayHeightPt.isFinite() || displayHeightPt <= 0f
        ) {
            return PdfGraphicsExtraction(emptyList(), rules, imageAreaFraction)
        }
        val scaleX = pageBitmap.width / displayWidthPt
        val scaleY = pageBitmap.height / displayHeightPt
        if (!scaleX.isFinite() || scaleX <= 0f || !scaleY.isFinite() || scaleY <= 0f) {
            return PdfGraphicsExtraction(emptyList(), rules, imageAreaFraction)
        }

        val paddingPxX = CROP_PADDING_PT * scaleX
        val paddingPxY = CROP_PADDING_PT * scaleY
        val regions = ArrayList<PdfFigureRegion>(accepted.size)
        for (cluster in accepted) {
            try {
                val displayRect = geometry.mapRect(
                    cluster.contentMinX,
                    cluster.contentMinY,
                    cluster.contentMaxX,
                    cluster.contentMaxY,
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
        return PdfGraphicsExtraction(regions, keptRules, imageAreaFraction)
    }

    private fun classifyRule(box: RawBox, geometry: PageGeometry): PdfRule? {
        if (box.kind == BoxKind.IMAGE || box.white) return null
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
            if (box.white && PdfFigureRules.isLargeWhiteBackplate(area, pageArea)) {
                continue
            }
            if (!box.white && PdfFigureRules.isLargeSimpleFillPanel(area, pageArea) &&
                box.kind != BoxKind.IMAGE && !box.artwork
            ) {
                continue
            }

            if (result.size >= MAX_RAW_BOXES) break
            result.add(
                RawBox(
                    minX, minY, maxX, maxY, box.kind,
                    artwork = box.artwork,
                    stroke = box.stroke,
                    complex = box.complex,
                    white = box.white
                )
            )
        }
        return result
    }

    private fun clusterBoxes(boxes: List<RawBox>): List<Cluster> {
        val clusters = ArrayList<Cluster>(boxes.size)
        for (box in boxes) {
            val width = box.maxX - box.minX
            val height = box.maxY - box.minY
            val isImage = box.kind == BoxKind.IMAGE
            val hasContent = isImage || box.artwork || box.white
            val isSimpleFill = !isImage && !box.artwork && !box.white
            clusters.add(
                Cluster(
                    minX = box.minX,
                    minY = box.minY,
                    maxX = box.maxX,
                    maxY = box.maxY,
                    contentMinX = if (hasContent) box.minX else Float.POSITIVE_INFINITY,
                    contentMinY = if (hasContent) box.minY else Float.POSITIVE_INFINITY,
                    contentMaxX = if (hasContent) box.maxX else Float.NEGATIVE_INFINITY,
                    contentMaxY = if (hasContent) box.maxY else Float.NEGATIVE_INFINITY,
                    fillMinX = if (isSimpleFill) box.minX else Float.POSITIVE_INFINITY,
                    fillMinY = if (isSimpleFill) box.minY else Float.POSITIVE_INFINITY,
                    fillMaxX = if (isSimpleFill) box.maxX else Float.NEGATIVE_INFINITY,
                    fillMaxY = if (isSimpleFill) box.maxY else Float.NEGATIVE_INFINITY,
                    hasImage = isImage,
                    hasArtwork = box.artwork,
                    hasSolidBox = width >= SOLID_BOX_DIM_PT && height >= SOLID_BOX_DIM_PT,
                    boxCount = 1,
                    artworkBoxes = if (box.artwork) 1 else 0,
                    strokeBoxes = if (box.stroke) 1 else 0,
                    complexBoxes = if (box.complex) 1 else 0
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
                        val aHas = a.contentMinX.isFinite() && a.contentMaxX.isFinite()
                        val bHas = b.contentMinX.isFinite() && b.contentMaxX.isFinite()
                        val contentMinX = when {
                            aHas && bHas -> min(a.contentMinX, b.contentMinX)
                            aHas -> a.contentMinX
                            else -> b.contentMinX
                        }
                        val contentMinY = when {
                            aHas && bHas -> min(a.contentMinY, b.contentMinY)
                            aHas -> a.contentMinY
                            else -> b.contentMinY
                        }
                        val contentMaxX = when {
                            aHas && bHas -> max(a.contentMaxX, b.contentMaxX)
                            aHas -> a.contentMaxX
                            else -> b.contentMaxX
                        }
                        val contentMaxY = when {
                            aHas && bHas -> max(a.contentMaxY, b.contentMaxY)
                            aHas -> a.contentMaxY
                            else -> b.contentMaxY
                        }
                        val aHasFill = a.fillMinX.isFinite() && a.fillMaxX.isFinite()
                        val bHasFill = b.fillMinX.isFinite() && b.fillMaxX.isFinite()
                        val fillMinX = when {
                            aHasFill && bHasFill -> min(a.fillMinX, b.fillMinX)
                            aHasFill -> a.fillMinX
                            else -> b.fillMinX
                        }
                        val fillMinY = when {
                            aHasFill && bHasFill -> min(a.fillMinY, b.fillMinY)
                            aHasFill -> a.fillMinY
                            else -> b.fillMinY
                        }
                        val fillMaxX = when {
                            aHasFill && bHasFill -> max(a.fillMaxX, b.fillMaxX)
                            aHasFill -> a.fillMaxX
                            else -> b.fillMaxX
                        }
                        val fillMaxY = when {
                            aHasFill && bHasFill -> max(a.fillMaxY, b.fillMaxY)
                            aHasFill -> a.fillMaxY
                            else -> b.fillMaxY
                        }
                        clusters[i] = Cluster(
                            minX = min(a.minX, b.minX),
                            minY = min(a.minY, b.minY),
                            maxX = max(a.maxX, b.maxX),
                            maxY = max(a.maxY, b.maxY),
                            contentMinX = contentMinX,
                            contentMinY = contentMinY,
                            contentMaxX = contentMaxX,
                            contentMaxY = contentMaxY,
                            fillMinX = fillMinX,
                            fillMinY = fillMinY,
                            fillMaxX = fillMaxX,
                            fillMaxY = fillMaxY,
                            hasImage = a.hasImage || b.hasImage,
                            hasArtwork = a.hasArtwork || b.hasArtwork,
                            hasSolidBox = a.hasSolidBox || b.hasSolidBox,
                            boxCount = a.boxCount + b.boxCount,
                            artworkBoxes = a.artworkBoxes + b.artworkBoxes,
                            strokeBoxes = a.strokeBoxes + b.strokeBoxes,
                            complexBoxes = a.complexBoxes + b.complexBoxes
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

    private fun selectClusters(
        clusters: List<Cluster>,
        pageArea: Float,
        pageWidthPt: Float
    ): List<Cluster> {
        val accepted = ArrayList<Cluster>(clusters.size)
        val maxArea = pageArea * MAX_BOX_PAGE_FRACTION
        for (cluster in clusters) {
            if (!cluster.contentMinX.isFinite() || !cluster.contentMinY.isFinite() ||
                !cluster.contentMaxX.isFinite() || !cluster.contentMaxY.isFinite()
            ) {
                continue
            }
            if (PdfFigureRules.isFillOnlyCluster(cluster.hasImage, cluster.hasArtwork)) {
                continue
            }
            if (!PdfFigureRules.shouldDropTextForCluster(cluster.hasImage, cluster.hasArtwork)) {
                continue
            }
            var effMinX = cluster.contentMinX
            var effMinY = cluster.contentMinY
            var effMaxX = cluster.contentMaxX
            var effMaxY = cluster.contentMaxY
            val hasFill = cluster.fillMinX.isFinite() && cluster.fillMaxX.isFinite()
            if (hasFill &&
                cluster.fillMinX >= effMinX - SIMPLE_FILL_ATTACH_MARGIN_PT &&
                cluster.fillMinY >= effMinY - SIMPLE_FILL_ATTACH_MARGIN_PT &&
                cluster.fillMaxX <= effMaxX + SIMPLE_FILL_ATTACH_MARGIN_PT &&
                cluster.fillMaxY <= effMaxY + SIMPLE_FILL_ATTACH_MARGIN_PT
            ) {
                effMinX = min(effMinX, cluster.fillMinX)
                effMinY = min(effMinY, cluster.fillMinY)
                effMaxX = max(effMaxX, cluster.fillMaxX)
                effMaxY = max(effMaxY, cluster.fillMaxY)
            }
            val width = effMaxX - effMinX
            val height = effMaxY - effMinY
            if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) continue
            if (isThinFilledBand(cluster.hasImage, width, height)) continue
            val area = width * height
            if (!area.isFinite() || area > maxArea) continue
            if (min(width, height) < MIN_CLUSTER_DIM_PT) continue
            if (area < MIN_CLUSTER_AREA_PT2) continue
            val areaFraction = area / pageArea
            val widthFraction = if (pageWidthPt.isFinite() && pageWidthPt > 0f) {
                width / pageWidthPt
            } else {
                0f
            }
            if (PdfFigureRules.isWideLowComplexityNonImageCluster(
                    hasImage = cluster.hasImage,
                    widthFraction = widthFraction,
                    boxCount = cluster.boxCount,
                    artworkBoxes = cluster.artworkBoxes,
                    strokeBoxes = cluster.strokeBoxes,
                    complexBoxes = cluster.complexBoxes
                )
            ) {
                continue
            }
            if (PdfFigureRules.isTinyStrokeOnlyFormGrid(
                    hasImage = cluster.hasImage,
                    areaFraction = areaFraction,
                    boxCount = cluster.boxCount,
                    artworkBoxes = cluster.artworkBoxes,
                    strokeBoxes = cluster.strokeBoxes,
                    complexBoxes = cluster.complexBoxes
                )
            ) {
                continue
            }
            if (!cluster.hasImage && PdfFigureRules.isOversizedNonImageCluster(
                    areaFraction,
                    cluster.boxCount,
                    cluster.artworkBoxes,
                    cluster.strokeBoxes,
                    cluster.complexBoxes
                )
            ) {
                continue
            }
            accepted.add(
                cluster.copy(
                    contentMinX = effMinX,
                    contentMinY = effMinY,
                    contentMaxX = effMaxX,
                    contentMaxY = effMaxY
                )
            )
        }
        if (accepted.size <= MAX_CLUSTERS_PER_PAGE) return accepted
        accepted.sortByDescending { cluster ->
            (cluster.contentMaxX - cluster.contentMinX) *
                (cluster.contentMaxY - cluster.contentMinY)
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
        private var pathSegments = 0
        private var pathCurve = false
        private var pathPointCount = 0
        private var pathHasDiagonal = false
        private var lastX = Float.NaN
        private var lastY = Float.NaN

        override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) {
            try {
                pathSegments += 1
                pathPointCount += 4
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
                applyPendingClip()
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
                pathSegments += 1
                pathPointCount += 1
                lastX = x
                lastY = y
                addPoint(x, y)
                pendingPath.moveTo(x, y)
                currentPoint = PointF(x, y)
            } catch (e: Exception) {
                // Ignore malformed path data.
            }
        }

        override fun lineTo(x: Float, y: Float) {
            try {
                pathSegments += 1
                pathPointCount += 1
                if (lastX.isFinite() && lastY.isFinite()) {
                    val dx = kotlin.math.abs(x - lastX)
                    val dy = kotlin.math.abs(y - lastY)
                    if (dx > 0.01f && dy > 0.01f) pathHasDiagonal = true
                }
                lastX = x
                lastY = y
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
                pathCurve = true
                pathSegments += 1
                pathPointCount += 3
                lastX = x3
                lastY = y3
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
                val state = graphicsState
                val fillAlpha = try {
                    state.getNonStrokeAlphaConstant().toFloat()
                } catch (e: Exception) {
                    1f
                }
                val fillComponents = try {
                    state.nonStrokingColor.components
                } catch (e: Exception) {
                    floatArrayOf()
                }
                val fillAlphaVisible = !PdfFigureRules.isTransparentFill(fillAlpha)
                val fillIsWhite = PdfFigureRules.isWhiteFill(fillComponents)
                val strokeAlpha = try {
                    state.getAlphaConstant().toFloat()
                } catch (e: Exception) {
                    1f
                }
                val strokeVisible = !PdfFigureRules.isTransparentFill(strokeAlpha)
                val wantsFill = kind == BoxKind.FILL || kind == BoxKind.FILL_STROKE
                val wantsStroke = kind == BoxKind.STROKE || kind == BoxKind.FILL_STROKE
                val fillVisible = fillAlphaVisible && !fillIsWhite
                val keepWhiteFill = wantsFill && kind == BoxKind.FILL &&
                    fillAlphaVisible && fillIsWhite
                val effectiveKind = when {
                    wantsFill && fillVisible && wantsStroke && strokeVisible -> BoxKind.FILL_STROKE
                    wantsFill && fillVisible -> BoxKind.FILL
                    wantsStroke && strokeVisible -> BoxKind.STROKE
                    keepWhiteFill -> BoxKind.FILL
                    else -> return
                }
                if (boxes.size < MAX_RAW_BOXES) {
                    val whiteFill = keepWhiteFill
                    val strokedPath = effectiveKind == BoxKind.STROKE ||
                        effectiveKind == BoxKind.FILL_STROKE
                    val artwork = !whiteFill && PdfFigureRules.isArtworkPath(
                        stroked = strokedPath,
                        hasCurve = pathCurve,
                        hasDiagonal = pathHasDiagonal,
                        segmentCount = pathSegments
                    )
                    val complex = artwork && !strokedPath
                    boxes.add(
                        RawBox(
                            clipped[0], clipped[1], clipped[2], clipped[3], effectiveKind,
                            artwork = artwork,
                            stroke = strokedPath,
                            complex = complex,
                            white = whiteFill
                        )
                    )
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
                if (region.isEmpty()) return null
                val bounds = region.bounds
                if (bounds != null) {
                    val width = bounds.width()
                    val height = bounds.height()
                    if (width > 0 && height > 0) {
                        left = max(left, bounds.left.toFloat())
                        top = max(top, bounds.top.toFloat())
                        right = min(right, bounds.right.toFloat())
                        bottom = min(bottom, bounds.bottom.toFloat())
                    } else {
                        return null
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
            pathSegments = 0
            pathCurve = false
            pathPointCount = 0
            pathHasDiagonal = false
            lastX = Float.NaN
            lastY = Float.NaN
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

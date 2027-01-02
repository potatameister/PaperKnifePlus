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
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDTransparencyGroup
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.lang.reflect.Field
import kotlin.math.abs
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
    private const val DEFAULT_MARGIN_TWIPS = 1440
    private const val MIN_MARGIN_TWIPS = 360
    private const val MARGIN_SAMPLE_PAGES = 6
    private const val PER_PAGE_MARGIN_SAMPLE_PAGES = 40
    private const val PER_PAGE_MARGIN_OVERRIDE_PT = 10f
    private const val PAGE_ONE_TOP_MARGIN_OVERRIDE_PT = 4f
    private const val PER_PAGE_FOOTER_BAND_PT = 40f
    private const val DENSE_BOTTOM_MARGIN_MIN_PT = 8f
    private const val DENSE_BOTTOM_MARGIN_MIN_TWIPS = 160
    private const val SPARSE_PAGE_MAX_TEXT_CHARS = 60
    private const val TWIPS_PER_POINT = 20
    private const val FURNITURE_TOP_BAND_FRACTION = 0.18f
    private const val FURNITURE_BOTTOM_BAND_PT = 160f
    private const val FURNITURE_BOTTOM_BAND_FRACTION = 0.25f
    private const val FURNITURE_BASELINE_TOLERANCE_PT = 1.5f
    private const val FURNITURE_FILTER_TOLERANCE_PT = 2f
    private const val FURNITURE_MIN_REPEAT_PAGES = 2
    private const val FURNITURE_PAGE_NUMBER_MIN_CENTER_FRACTION = 0.8f
    private const val FURNITURE_IMAGE_CLUSTER_TOLERANCE_PT = 2.5f
    private const val FURNITURE_FOOTER_BAND_FRACTION = 0.75f
    private const val FURNITURE_LINE_HEIGHT_FACTOR = 1.2f
    private const val FURNITURE_ASCENT_FACTOR = 0.8f * 1.107f
    private const val FURNITURE_SEGMENT_GAP_MIN_PT = 12f
    private const val FURNITURE_SEGMENT_GAP_FONT_FACTOR = 1.8f
    private const val FURNITURE_SEGMENT_X_TOLERANCE_PT = 18f
    private const val FURNITURE_PAGE_NUMBER_X_TOLERANCE_PT = 16f
    private val PAGE_NUMBER_TOKEN_REGEX = Regex("^[0-9]{1,3}$")
    private const val MIN_TABLE_LINE_SPACING_TWIPS = 160
    // Headroom kept when relaxing the bottom margin of a page whose fixed
    // height table row (column table) cannot shrink any further because of the
    // 1.15x font line-pitch floor.
    private const val TABLE_PAGE_FIT_SLACK_TWIPS = 700
    private const val MIN_FITTED_BOTTOM_MARGIN_TWIPS = 288
    // Reflowed prose at Times metrics wraps a few percent more lines than the
    // justified TeX source (whose spaces shrink); widening both columns of a
    // column-table page (by trimming the side margins) brings the engine wrap
    // back to the source line count.
    private const val COLUMN_TABLE_WIDEN_TWIPS = 150
    private const val MIN_SIDE_MARGIN_TWIPS = 360
    private const val PAGE_BOUNDS_EPSILON_PT = 3f
    private const val FORM_CLIP_EPSILON_PT = 0.5f
    private const val SLIDE_PAGE_ASPECT_THRESHOLD = 1.3f
    private const val SLIDE_FIT_SAFETY_TWIPS = 450
    // A scanned page is a full-page raster image with no detected figures or
    // rules. Sparse OCR labels on drawing sheets are replaced by the scan
    // image; dense OCR text pages drop the scan and keep the text layout.
    private const val SCAN_PAGE_FULL_IMAGE_FRACTION = 0.90f
    private const val SCAN_OCR_DENSE_MIN_CHARS = 500
    private const val SCAN_OCR_CENTER_GAP_MIN_PT = 0.6f
    private const val SCAN_OCR_CENTER_GAP_FONT_FACTOR = 0.1f
    private const val SCAN_OCR_CENTER_MIN_FRACTION = 0.35f
    private const val SCAN_OCR_CENTER_MAX_FRACTION = 0.65f
    private const val SCAN_OCR_LINE_NUMBER_CENTER_MIN_FRACTION = 0.44f
    private const val SCAN_OCR_LINE_NUMBER_CENTER_MAX_FRACTION = 0.56f
    private const val SCAN_OCR_LINE_NUMBER_MIN_COUNT = 4
    private const val SCAN_OCR_LINE_NUMBER_CLUSTER_PT = 10f
    private const val SCAN_OCR_LINE_NUMBER_STEP_FIVE_RATIO = 0.6f
    private const val SCAN_OCR_WIDTH_SCALE = 0.92f
    private const val SCAN_OCR_FONT_SCALE = 0.85f
    private const val SCAN_OCR_LINE_PITCH_CAP_FACTOR = 1.4f
    private const val SCAN_OCR_MIN_LINE_PITCH_FACTOR = 1.15f
    private val SCAN_OCR_LINE_NUMBER_REGEX = Regex("""^\d{1,3}$""")
    private const val GD_FIT_TRIGGER_MARGIN_TWIPS = 550
    private const val GD_FIT_MARGIN_TWIPS = 800
    // Google Docs inserts an extra leading line before a section whose first
    // block is a table. Form pages made of many symmetric column tables get a
    // little extra top relief to keep the final table row on the page.
    private const val GD_TABLE_PAGE_TOP_RELIEF_TWIPS = 450
    private const val GD_TABLE_PAGE_MIN_TOP_MARGIN_TWIPS = 180
    // Dense single column-table pages (e.g. pages whose columns are filled
    // with math fragments) have almost no flexible spacing and already sit on
    // the 1.15x line-pitch floor, so Google Docs needs a larger top relief
    // plus full interior spacing trim and bottom-margin relief to keep the row
    // on one page.
    private const val GD_TIGHT_COLUMN_TABLE_TOP_RELIEF_TWIPS = 550
    private const val GD_TIGHT_COLUMN_TABLE_FONT_SCALE = 0.90f
    private const val ANCHOR_MIN_HEIGHT_FRACTION = 0.10f
    private const val ANCHOR_LARGE_HEIGHT_FRACTION = 0.25f
    private const val ANCHOR_LARGE_WIDTH_FRACTION = 0.25f
    private const val ANCHOR_WIDE_BOTTOM_WIDTH_FRACTION = 0.75f
    private const val ANCHOR_WIDE_BOTTOM_TOP_FRACTION = 0.6f
    private const val ANCHOR_SIDE_EDGE_TOLERANCE_PT = 1f
    private const val ANCHOR_SIDE_MIN_OVERLAP_PT = 0.5f
    private const val ANCHOR_SIDE_MIN_WORDS = 1

    private data class FurnitureLine(
        val words: List<PdfWord>,
        val baselineY: Float,
        val topY: Float,
        val bottomY: Float,
        val leftPt: Float,
        val rightPt: Float,
        val fontSizePt: Float,
        val text: String,
        val normalized: String
    )

    private data class PageFurniture(
        val header: FurnitureLine? = null,
        val footerText: FurnitureLine? = null,
        val pageNumber: FurnitureLine? = null
    ) {
        val lines: List<FurnitureLine>
            get() = listOfNotNull(header, footerText, pageNumber)
    }

    private data class FurnitureDetection(
        val pages: List<PageFurniture>,
        val detected: Boolean
    )

    private data class RawPageLines(
        val topLines: List<FurnitureLine>,
        val bottomLines: List<FurnitureLine>
    )

    private data class FurnitureSegment(
        val words: List<PdfWord>,
        val leftPt: Float,
        val rightPt: Float,
        val baselineY: Float,
        val fontSizePt: Float,
        val text: String
    )

    private data class RunStyle(
        val bold: Boolean,
        val italic: Boolean,
        val sizePt: Float?,
        val fontFamily: String,
        val charSpacingTwips: Int = 0
    )

    private data class PositionStyleKey(
        val fontName: String,
        val bold: Boolean,
        val italic: Boolean
    )

    private data class PageKey(
        val widthPt: Int,
        val heightPt: Int
    )

    private data class MarginPoints(
        val leftPt: Float,
        val rightPt: Float,
        val topPt: Float,
        val bottomPt: Float
    )

    private data class SparseDimensions(
        val width: Boolean,
        val height: Boolean
    )

    private data class MarginComputation(
        val groups: Map<PageKey, DocxMargins>,
        val perPageMargins: Map<Int, MarginPoints>,
        val sparseDimensions: Map<PageKey, SparseDimensions>,
        val referenceMargins: Map<PageKey, MarginPoints>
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

        val firstPage = try {
            document.getPage(0)
        } catch (e: Exception) {
            null
        }
        val firstSize = if (firstPage != null) {
            displaySize(firstPage)
        } else {
            PDRectangle.A4.width to PDRectangle.A4.height
        }
        val displayWidthPt = if (firstSize.first.isFinite() && firstSize.first > 0f) {
            firstSize.first
        } else {
            PDRectangle.A4.width
        }
        val displayHeightPt = if (firstSize.second.isFinite() && firstSize.second > 0f) {
            firstSize.second
        } else {
            PDRectangle.A4.height
        }

        val landscape = displayWidthPt > displayHeightPt
        val pageWidthTwips = (displayWidthPt * 20f).roundToInt().coerceAtLeast(1)
        val pageHeightTwips = (displayHeightPt * 20f).roundToInt().coerceAtLeast(1)

        val furniture = detectFurniture(document, pageCount)
        val marginComputation = computeGroupedMargins(document, pageCount, furniture)
        val groupedMargins = marginComputation.groups
        val firstPageKey = pageKey(displayWidthPt, displayHeightPt)
        val margins = groupedMargins[firstPageKey] ?: defaultMargins()
        // Keep at least a 1 inch usable width/height after applying the derived margins.
        val usableWidthPt = (displayWidthPt - (margins.leftTwips + margins.rightTwips) / 20f)
            .coerceAtLeast(72f)
        val usableHeightPt = (displayHeightPt - (margins.topTwips + margins.bottomTwips) / 20f)
            .coerceAtLeast(72f)
        val maxImageWidthEmu = (usableWidthPt * EMU_PER_POINT.toFloat()).roundToLong()
            .coerceAtLeast(MIN_IMAGE_EMU)
        val maxImageHeightEmu = (usableHeightPt * EMU_PER_POINT.toFloat()).roundToLong()
            .coerceAtLeast(MIN_IMAGE_EMU)

        val pages = ArrayList<DocxPage>(pageCount)
        val pageDecoratives = ArrayList<List<PdfFigureRegion>>(pageCount)
        var relaxedTablePageMargin = false
        for (pageIndex in 0 until pageCount) {
            val page = try {
                document.getPage(pageIndex)
            } catch (e: Exception) {
                null
            }
            if (page == null) {
                pages.add(
                    DocxPage(
                        blocks = emptyList(),
                        pageSetup = buildPageSetup(displayWidthPt, displayHeightPt, margins)
                    )
                )
                pageDecoratives.add(emptyList())
                onProgress?.invoke(pageIndex + 1, pageCount)
                continue
            }
            val pageSize = displaySize(page)
            val widthPt = pageSize.first
            val heightPt = pageSize.second
            val currentPageKey = pageKey(widthPt, heightPt)
            val pageMargins = marginsForPage(
                pageIndex,
                widthPt,
                heightPt,
                currentPageKey,
                groupedMargins[currentPageKey] ?: margins,
                marginComputation
            )
            val slideLike = widthPt > SLIDE_PAGE_ASPECT_THRESHOLD * heightPt
            val extraction = try {
                PdfFigures.extract(
                    document,
                    page,
                    pageIndex,
                    maxImageWidthEmu,
                    maxImageHeightEmu,
                    pageBitmapProvider
                )
            } catch (o: OutOfMemoryError) {
                PdfGraphicsExtraction(emptyList(), emptyList())
            } catch (e: Exception) {
                PdfGraphicsExtraction(emptyList(), emptyList())
            }
            val scanPageCandidate = !slideLike &&
                extraction.figures.isEmpty() &&
                extraction.rules.isEmpty() &&
                extraction.imageAreaFraction >= SCAN_PAGE_FULL_IMAGE_FRACTION
            val rawPageWords = collectPageWords(
                document,
                pageIndex + 1,
                preferHorizontalSize = scanPageCandidate,
                splitScanColumnGutter = scanPageCandidate,
                scanPageWidthPt = widthPt
            )
            val rawNonWhitespace = countNonWhitespaceChars(rawPageWords)
            val isScanPage = scanPageCandidate && rawNonWhitespace > 0
            val denseScanPage = isScanPage &&
                rawNonWhitespace >= SCAN_OCR_DENSE_MIN_CHARS
            val sparseScanPage = isScanPage && !denseScanPage
            val preparedPageWords = if (denseScanPage) {
                prepareScanOcrWords(rawPageWords, widthPt, heightPt)
            } else {
                rawPageWords
            }
            val pageWords = filterFurnitureWords(
                preparedPageWords,
                pageIndex,
                furniture
            )
            val figureRegions = extraction.figures
            val decorativeRegions = ArrayList<PdfFigureRegion>()
            val contentRegions = ArrayList<PdfFigureRegion>()
            val figureBlocks = ArrayList<PdfFigureBox>()
            val decorativeBoxes = ArrayList<PdfRectBox>()
            for (region in figureRegions) {
                val rect = toPdfRectBox(region.rect) ?: continue
                if (PdfPageLayout.isDecorativeMarginFigure(rect, widthPt, heightPt)) {
                    decorativeRegions.add(region)
                    decorativeBoxes.add(rect)
                } else {
                    contentRegions.add(region)
                    figureBlocks.add(PdfFigureBox(rect, region.image))
                }
            }
            val ruleBoxes = extraction.rules.mapNotNull { rule ->
                if (!rule.horizontal) {
                    null
                } else {
                    toPdfRectBox(rule.rect)?.let { rect ->
                        if ((rect.right - rect.left) >= (rect.bottom - rect.top) * 2f) {
                            PdfRuleBox(rect, rule.thicknessPt)
                        } else {
                            null
                        }
                    }
                }
            }
            var effectivePageMargins = pageMargins
            val contentRects = contentRegions.mapNotNull { toPdfRectBox(it.rect) }
            val fallbackTopPt = pageMargins.topTwips / TWIPS_PER_POINT.toFloat()
            if (furniture.detected) {
                val excludedTop = calibratedTopMarginPt(
                    pageWords,
                    heightPt,
                    fallbackTopPt,
                    decorativeBoxes + contentRects
                )
                val rectTop = contentRects.minOfOrNull { it.top }
                val candidateTop = if (rectTop != null) {
                    minOf(excludedTop, rectTop)
                } else {
                    excludedTop
                }
                if (candidateTop.isFinite() && abs(candidateTop - fallbackTopPt) > 0.5f) {
                    val pageHeightTwips = (heightPt * TWIPS_PER_POINT).roundToInt().coerceAtLeast(1)
                    val maxVertical = (pageHeightTwips - MIN_MARGIN_TWIPS)
                        .coerceAtLeast(MIN_MARGIN_TWIPS)
                    effectivePageMargins = pageMargins.copy(
                        topTwips = (candidateTop * TWIPS_PER_POINT).roundToInt()
                            .coerceIn(MIN_MARGIN_TWIPS, maxVertical)
                    )
                }
            } else if (decorativeBoxes.isNotEmpty()) {
                val baseTop = calibratedTopMarginPt(
                    pageWords,
                    heightPt,
                    fallbackTopPt,
                    emptyList()
                )
                val excludedTop = calibratedTopMarginPt(
                    pageWords,
                    heightPt,
                    fallbackTopPt,
                    decorativeBoxes
                )
                if (excludedTop.isFinite() && abs(excludedTop - baseTop) > 0.5f) {
                    val pageHeightTwips = (heightPt * TWIPS_PER_POINT).roundToInt().coerceAtLeast(1)
                    val maxVertical = (pageHeightTwips - MIN_MARGIN_TWIPS)
                        .coerceAtLeast(MIN_MARGIN_TWIPS)
                    effectivePageMargins = pageMargins.copy(
                        topTwips = (excludedTop * TWIPS_PER_POINT).roundToInt()
                            .coerceIn(MIN_MARGIN_TWIPS, maxVertical)
                    )
                }
            }
            val pageSetup = buildPageSetup(widthPt, heightPt, effectivePageMargins)
            val usableContentHeight = (pageSetup.pageHeightTwips -
                pageSetup.margins.topTwips - pageSetup.margins.bottomTwips)
                .coerceAtLeast(1)
            val contentWidthTwips = (pageSetup.pageWidthTwips -
                pageSetup.margins.leftTwips - pageSetup.margins.rightTwips)
                .coerceAtLeast(1)
            if (sparseScanPage) {
                val scanImage = try {
                    extractImages(page, maxImageWidthEmu, maxImageHeightEmu)
                        .maxByOrNull { it.widthEmu * it.heightEmu }
                } catch (o: OutOfMemoryError) {
                    null
                } catch (e: Exception) {
                    null
                }
                if (scanImage != null) {
                    val pageWidthEmu = (widthPt * EMU_PER_POINT.toFloat())
                        .roundToLong().coerceAtLeast(1L)
                    val pageHeightEmu = (heightPt * EMU_PER_POINT.toFloat())
                        .roundToLong().coerceAtLeast(1L)
                    val scanBlock = DocxBlock.Image(
                        scanImage.copy(
                            widthEmu = pageWidthEmu,
                            heightEmu = pageHeightEmu,
                            anchorXTwips = 0,
                            anchorYTwips = 0,
                            keepNext = false,
                            spaceBeforeTwips = 0,
                            indentLeftTwips = null
                        )
                    )
                    pages.add(
                        DocxPage(
                            blocks = listOf(scanBlock),
                            pageSetup = pageSetup
                        )
                    )
                    pageDecoratives.add(emptyList())
                    onProgress?.invoke(pageIndex + 1, pageCount)
                    continue
                }
            }
            val anchorSlideContent = slideLike && contentRegions.isNotEmpty()
            val portraitCandidates = if (slideLike) {
                emptyList()
            } else {
                contentRegions.filter { region ->
                    val rect = toPdfRectBox(region.rect) ?: return@filter false
                    shouldAnchorPortraitFigure(rect, widthPt, heightPt, pageWords)
                }
            }
            val initialFigureBlocks = if (anchorSlideContent) emptyList() else figureBlocks
            val initialExclusions = if (anchorSlideContent) {
                decorativeBoxes + contentRects
            } else {
                decorativeBoxes
            }
            val textBlocks = extractBlocks(
                pageWords,
                widthPt,
                heightPt,
                initialFigureBlocks,
                ruleBoxes,
                initialExclusions
            )
            val slideAnchors = ArrayList<DocxBlock.Image>()
            if (anchorSlideContent) {
                for (region in contentRegions) {
                    slideAnchors.add(anchoredBlockForRegion(region, fullSourceRect = true))
                }
            }
            var blocks: List<DocxBlock>
            var usedFigureBoxes = initialFigureBlocks
            var usedExclusions = initialExclusions
            var trailingAnchorBlocks: List<DocxBlock> = emptyList()
            if (denseScanPage) {
                blocks = flattenScanOcrTables(normalizeScanOcrBlocks(textBlocks))
            } else if (figureRegions.isEmpty()) {
                val legacyImages = try {
                    extractImages(page, maxImageWidthEmu, maxImageHeightEmu)
                } catch (o: OutOfMemoryError) {
                    emptyList<DocxImage>()
                } catch (e: Exception) {
                    emptyList<DocxImage>()
                }
                if (legacyImages.isEmpty()) {
                    blocks = textBlocks
                } else if (slideLike) {
                    val pageRect = RectF(0f, 0f, widthPt, heightPt)
                    for (image in legacyImages) {
                        slideAnchors.add(
                            anchoredBlockForRegion(
                                PdfFigureRegion(pageRect, image),
                                fullSourceRect = true
                            )
                        )
                    }
                    blocks = textBlocks
                } else {
                    blocks = textBlocks + legacyImages.map { DocxBlock.Image(it) }
                }
            } else {
                blocks = textBlocks
            }
            val pageNumberOccurrence = furniture.pages.getOrNull(pageIndex)?.pageNumber
            val blocksWithPageNumber = convertPageNumberToField(blocks, pageNumberOccurrence)
            var anchoredBlocks: List<DocxBlock>
            if (slideLike) {
                anchoredBlocks = blocksWithPageNumber
                trailingAnchorBlocks = slideAnchors
                usedFigureBoxes = emptyList()
                usedExclusions = decorativeBoxes + contentRects
            } else {
                val sparseAnchored = anchorSparsePageFigures(
                    blocksWithPageNumber,
                    contentRegions
                )
                if (sparseAnchored !== blocksWithPageNumber) {
                    anchoredBlocks = sparseAnchored
                } else if (portraitCandidates.isNotEmpty() &&
                    !isPureColumnTablePage(blocksWithPageNumber)
                ) {
                    val candidateRects = portraitCandidates.mapNotNull {
                        toPdfRectBox(it.rect)
                    }
                    val remainingFigureBlocks = figureBlocks.filter { box ->
                        candidateRects.none { it == box.rect }
                    }
                    val rebuiltTextBlocks = extractBlocks(
                        pageWords,
                        widthPt,
                        heightPt,
                        remainingFigureBlocks,
                        ruleBoxes,
                        decorativeBoxes + contentRects
                    )
                    val rebuiltWithNumber = convertPageNumberToField(
                        rebuiltTextBlocks,
                        pageNumberOccurrence
                    )
                    trailingAnchorBlocks = portraitCandidates.map {
                        anchoredBlockForRegion(it, fullSourceRect = true)
                    }
                    usedFigureBoxes = remainingFigureBlocks
                    usedExclusions = decorativeBoxes + contentRects
                    anchoredBlocks = rebuiltWithNumber
                } else {
                    anchoredBlocks = blocksWithPageNumber
                }
            }
            // Column-table pages may later relax their bottom margin and widen
            // their columns, so judge the row against that final room.
            val relaxedUsableHeight = (pageSetup.pageHeightTwips -
                pageSetup.margins.topTwips - MIN_FITTED_BOTTOM_MARGIN_TWIPS)
                .coerceAtLeast(usableContentHeight)
            val canWidenColumns =
                pageSetup.margins.leftTwips - COLUMN_TABLE_WIDEN_TWIPS >=
                    MIN_SIDE_MARGIN_TWIPS &&
                    pageSetup.margins.rightTwips - COLUMN_TABLE_WIDEN_TWIPS >=
                    MIN_SIDE_MARGIN_TWIPS
            if (trailingAnchorBlocks.isNotEmpty()) {
                anchoredBlocks = anchoredBlocks + trailingAnchorBlocks
            }
            var normalizedBlocks = normalizeTableGridWidths(anchoredBlocks, pageSetup)
            val guardWidensColumns =
                hasReflowedColumnTable(normalizedBlocks) && canWidenColumns
            if (slideLike && hasOversizedColumnTableRow(
                    normalizedBlocks,
                    relaxedUsableHeight,
                    contentWidthTwips,
                    guardWidensColumns
                )
            ) {
                val singleColumnText = extractBlocks(
                    pageWords,
                    widthPt,
                    heightPt,
                    usedFigureBoxes,
                    ruleBoxes,
                    usedExclusions,
                    allowColumns = false
                )
                val numbered = convertPageNumberToField(singleColumnText, pageNumberOccurrence)
                val fallbackBlocks = if (trailingAnchorBlocks.isEmpty()) {
                    numbered
                } else {
                    numbered + trailingAnchorBlocks
                }
                normalizedBlocks = normalizeTableGridWidths(fallbackBlocks, pageSetup)
            }
            var fittedBlocks = shrinkOversizedTableRows(normalizedBlocks, pageSetup)
            if (!slideLike &&
                anchoredBlocks === blocksWithPageNumber &&
                !isPureColumnTablePage(blocksWithPageNumber) &&
                PageHeightFitter.estimateBlocksHeightTwips(
                    fittedBlocks,
                    contentWidthTwips
                ) > usableContentHeight
            ) {
                val overflowCandidates = contentRegions.filter { region ->
                    val rect = toPdfRectBox(region.rect) ?: return@filter false
                    shouldAnchorOverflowSideFigure(
                        rect,
                        widthPt,
                        heightPt,
                        pageWords
                    )
                }
                if (overflowCandidates.isNotEmpty()) {
                    val candidateRects = overflowCandidates.mapNotNull {
                        toPdfRectBox(it.rect)
                    }
                    val remainingFigureBlocks = figureBlocks.filter { box ->
                        candidateRects.none { it == box.rect }
                    }
                    val rebuiltTextBlocks = extractBlocks(
                        pageWords,
                        widthPt,
                        heightPt,
                        remainingFigureBlocks,
                        ruleBoxes,
                        decorativeBoxes + contentRects
                    )
                    val rebuiltWithNumber = convertPageNumberToField(
                        rebuiltTextBlocks,
                        pageNumberOccurrence
                    )
                    val rebuiltBlocks = if (trailingAnchorBlocks.isEmpty()) {
                        rebuiltWithNumber
                    } else {
                        rebuiltWithNumber + trailingAnchorBlocks
                    }
                    val normalizedRebuilt = normalizeTableGridWidths(
                        rebuiltBlocks,
                        pageSetup
                    )
                    fittedBlocks = shrinkOversizedTableRows(
                        normalizedRebuilt,
                        pageSetup
                    )
                    usedFigureBoxes = remainingFigureBlocks
                    usedExclusions = decorativeBoxes + contentRects
                    trailingAnchorBlocks = overflowCandidates.map {
                        anchoredBlockForRegion(it, fullSourceRect = true)
                    }
                    val withAnchors = fittedBlocks + trailingAnchorBlocks
                    fittedBlocks = withAnchors
                } else if (figureRegions.size >= 2) {
                    val collapsedTextBlocks = extractBlocks(
                        pageWords,
                        widthPt,
                        heightPt,
                        usedFigureBoxes,
                        ruleBoxes,
                        usedExclusions,
                        collapseSideBySideFigures = true
                    )
                    val collapsedWithNumber = convertPageNumberToField(
                        collapsedTextBlocks,
                        pageNumberOccurrence
                    )
                    val collapsedBlocks = if (trailingAnchorBlocks.isEmpty()) {
                        collapsedWithNumber
                    } else {
                        collapsedWithNumber + trailingAnchorBlocks
                    }
                    val normalizedRebuilt = normalizeTableGridWidths(
                        collapsedBlocks,
                        pageSetup
                    )
                    fittedBlocks = shrinkOversizedTableRows(
                        normalizedRebuilt,
                        pageSetup
                    )
                }
            }
            val docsSafeBlocks = convertTableExactLineSpacingForDocs(fittedBlocks)
            val roomyPageSetup = relaxBottomMarginForFixedTableRows(docsSafeBlocks, pageSetup)
            if (roomyPageSetup != pageSetup) relaxedTablePageMargin = true
            pages.add(DocxPage(blocks = docsSafeBlocks, pageSetup = roomyPageSetup))
            pageDecoratives.add(decorativeRegions)
            onProgress?.invoke(pageIndex + 1, pageCount)
        }

        val widenedPages = if (relaxedTablePageMargin) {
            widenColumnTablePages(pages)
        } else {
            pages
        }
        val normalizedPages = fitPagesToHeight(
            normalizePageColumns(normalizeRelaxedBottomMargins(widenedPages))
        )
        val pagesWithFurniture = assignSectionFurniture(
            normalizedPages,
            pageDecoratives,
            furniture
        )
        return DocxDocument(
            pages = pagesWithFurniture,
            pageWidthTwips = pageWidthTwips,
            pageHeightTwips = pageHeightTwips,
            landscape = landscape,
            margins = margins
        )
    }

    private fun fitPagesToHeight(pages: List<DocxPage>): List<DocxPage> {
        if (pages.isEmpty()) return pages
        val tightOverflow = BooleanArray(pages.size)
        for (index in pages.indices) {
            val page = pages[index]
            val setup = page.pageSetup ?: continue
            if (page.blocks.isEmpty()) continue
            if (page.blocks.firstOrNull() !is DocxBlock.Table) continue
            if (!hasSymmetricColumnTable(page.blocks)) continue
            if (hasManySymmetricTableRows(page.blocks)) continue
            val tightened = fitBlocksForSetup(page.blocks, setup)
            val contentWidth = (setup.pageWidthTwips -
                setup.margins.leftTwips - setup.margins.rightTwips).coerceAtLeast(1)
            val usableHeight = (setup.pageHeightTwips -
                setup.margins.topTwips - setup.margins.bottomTwips).coerceAtLeast(1)
            val height = PageHeightFitter.estimateBlocksHeightTwips(
                tightened,
                contentWidth,
                ignoreStoredLines = true
            )
            if (height > usableHeight) tightOverflow[index] = true
        }
        val groupTight = BooleanArray(pages.size)
        val shrinkPage = BooleanArray(pages.size)
        for (index in pages.indices) {
            if (!tightOverflow[index]) continue
            val setup = pages[index].pageSetup ?: continue
            var left = index
            while (left > 0 &&
                pages[left - 1].pageSetup == setup &&
                !hasManySymmetricTableRows(pages[left - 1].blocks)
            ) {
                left--
            }
            var right = index
            while (right < pages.size - 1 &&
                pages[right + 1].pageSetup == setup &&
                !hasManySymmetricTableRows(pages[right + 1].blocks)
            ) {
                right++
            }
            for (other in left..right) groupTight[other] = true
            shrinkPage[index] = true
        }

        var changed = false
        val result = ArrayList<DocxPage>(pages.size)
        for ((index, page) in pages.withIndex()) {
            var setup = page.pageSetup
            if (setup == null || page.blocks.isEmpty()) {
                result.add(page)
                continue
            }
            var blocks = page.blocks
            var setupChanged = false
            val manySymmetricTables = hasManySymmetricTableRows(blocks) &&
                blocks.firstOrNull() is DocxBlock.Table
            if (manySymmetricTables) {
                val newTop = (setup.margins.topTwips -
                    GD_TABLE_PAGE_TOP_RELIEF_TWIPS)
                    .coerceAtLeast(GD_TABLE_PAGE_MIN_TOP_MARGIN_TWIPS)
                if (newTop < setup.margins.topTwips) {
                    setup = setup.copy(
                        margins = setup.margins.copy(topTwips = newTop)
                    )
                    setupChanged = true
                }
                blocks = listOf(leadingGdTableParagraph()) + blocks
            }
            if (groupTight[index]) {
                var margins = setup.margins
                val newTop = (margins.topTwips -
                    GD_TIGHT_COLUMN_TABLE_TOP_RELIEF_TWIPS)
                    .coerceAtLeast(GD_TABLE_PAGE_MIN_TOP_MARGIN_TWIPS)
                if (newTop < margins.topTwips) {
                    margins = margins.copy(topTwips = newTop)
                }
                if (margins.bottomTwips > 0) {
                    margins = margins.copy(bottomTwips = 0)
                }
                val canWidenColumns =
                    margins.leftTwips - COLUMN_TABLE_WIDEN_TWIPS >=
                        MIN_SIDE_MARGIN_TWIPS &&
                        margins.rightTwips - COLUMN_TABLE_WIDEN_TWIPS >=
                        MIN_SIDE_MARGIN_TWIPS
                if (canWidenColumns) {
                    blocks = blocks.map { block ->
                        if (isColumnTable(block)) {
                            widenColumnTable(block as DocxBlock.Table)
                        } else {
                            block
                        }
                    }
                    margins = margins.copy(
                        leftTwips = margins.leftTwips - COLUMN_TABLE_WIDEN_TWIPS,
                        rightTwips = margins.rightTwips - COLUMN_TABLE_WIDEN_TWIPS
                    )
                }
                blocks = PageHeightFitter.trimInteriorTableSpacingForGd(blocks)
                if (shrinkPage[index]) {
                    blocks = shrinkBlocksForGdFit(
                        blocks,
                        GD_TIGHT_COLUMN_TABLE_FONT_SCALE
                    )
                }
                if (margins != setup.margins) {
                    setup = setup.copy(margins = margins)
                    setupChanged = true
                }
                blocks = listOf(leadingGdTableParagraph()) + blocks
            }
            val tightened = fitBlocksForSetup(blocks, setup)
            if (tightened !== page.blocks || setupChanged) {
                result.add(page.copy(blocks = tightened, pageSetup = setup))
                changed = true
            } else {
                result.add(page)
            }
        }
        return if (changed) result else pages
    }

    private fun shrinkBlocksForGdFit(
        blocks: List<DocxBlock>,
        scale: Float
    ): List<DocxBlock> {
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            when (block) {
                is DocxBlock.Paragraph -> {
                    val paragraph = block.paragraph
                    val scaledRuns = paragraph.runs.map { run ->
                        val size = run.sizePt
                        if (size != null && size.isFinite() && size > 0f) {
                            val halfPoints = (size * scale * 2f)
                                .roundToInt().coerceAtLeast(1)
                            val newSize = halfPoints / 2f
                            if (newSize < size) run.copy(sizePt = newSize) else run
                        } else {
                            run
                        }
                    }
                    val maxSize = scaledRuns.mapNotNull { it.sizePt }
                        .filter { it.isFinite() && it > 0f }
                        .maxOrNull() ?: 11f
                    val floor = maxOf(160, (maxSize * 23f).roundToInt())
                    val newLine = if (
                        paragraph.lineSpacingRule == DocxLineRule.EXACT &&
                        paragraph.lineSpacingTwips > 20
                    ) {
                        val scaled = (paragraph.lineSpacingTwips * scale).roundToInt()
                        minOf(
                            paragraph.lineSpacingTwips,
                            maxOf(floor, scaled)
                        )
                    } else {
                        paragraph.lineSpacingTwips
                    }
                    val newBefore = (paragraph.spaceBeforeTwips * scale).roundToInt()
                    val newAfter = (paragraph.spaceAfterTwips * scale).roundToInt()
                    if (scaledRuns != paragraph.runs ||
                        newLine != paragraph.lineSpacingTwips ||
                        newBefore != paragraph.spaceBeforeTwips ||
                        newAfter != paragraph.spaceAfterTwips ||
                        paragraph.wrappedLineCount != 0
                    ) {
                        changed = true
                        result.add(
                            DocxBlock.Paragraph(
                                paragraph.copy(
                                    runs = scaledRuns,
                                    lineSpacingTwips = newLine,
                                    spaceBeforeTwips = newBefore,
                                    spaceAfterTwips = newAfter,
                                    wrappedLineCount = 0
                                )
                            )
                        )
                    } else {
                        result.add(block)
                    }
                }
                is DocxBlock.Table -> {
                    var tableChanged = false
                    val newRows = block.rows.map { row ->
                        var rowChanged = false
                        val newCells = row.cells.map { cell ->
                            val newCellBlocks = shrinkBlocksForGdFit(cell.blocks, scale)
                            if (newCellBlocks !== cell.blocks) {
                                rowChanged = true
                                cell.copy(blocks = newCellBlocks)
                            } else {
                                cell
                            }
                        }
                        if (rowChanged) {
                            tableChanged = true
                            row.copy(cells = newCells)
                        } else {
                            row
                        }
                    }
                    if (tableChanged) {
                        changed = true
                        result.add(block.copy(rows = newRows))
                    } else {
                        result.add(block)
                    }
                }
                else -> result.add(block)
            }
        }
        return if (changed) result else blocks
    }

    private fun fitBlocksForSetup(
        blocks: List<DocxBlock>,
        setup: DocxPageSetup
    ): List<DocxBlock> {
        val usableHeight = (setup.pageHeightTwips -
            setup.margins.topTwips - setup.margins.bottomTwips).coerceAtLeast(1)
        val contentWidth = (setup.pageWidthTwips -
            setup.margins.leftTwips - setup.margins.rightTwips).coerceAtLeast(1)
        val slideSafeUsable = if (
            setup.pageWidthTwips > SLIDE_PAGE_ASPECT_THRESHOLD * setup.pageHeightTwips
        ) {
            (usableHeight - SLIDE_FIT_SAFETY_TWIPS).coerceAtLeast(1)
        } else {
            usableHeight
        }
        val fitted = PageHeightFitter.fitBlocksToPageHeight(
            blocks,
            slideSafeUsable,
            contentWidth
        )
        return if (
            setup.pageWidthTwips <= SLIDE_PAGE_ASPECT_THRESHOLD * setup.pageHeightTwips
        ) {
            PageHeightFitter.tightenBlocksForGd(
                fitted,
                usableHeight,
                contentWidth,
                GD_FIT_TRIGGER_MARGIN_TWIPS,
                GD_FIT_MARGIN_TWIPS
            )
        } else {
            fitted
        }
    }

    private fun leadingGdTableParagraph(): DocxBlock.Paragraph {
        return DocxBlock.Paragraph(
            DocxParagraph(
                runs = listOf(DocxRun(text = " ", sizePt = 1f)),
                lineSpacingTwips = 1,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
    }

    private fun normalizeTableGridWidths(
        blocks: List<DocxBlock>,
        pageSetup: DocxPageSetup
    ): List<DocxBlock> {
        val contentWidth = (pageSetup.pageWidthTwips -
            pageSetup.margins.leftTwips - pageSetup.margins.rightTwips).coerceAtLeast(1)
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            val grid = block.columnWidthsTwips
            if (grid.size != 3 || grid[0] != grid[2] || grid[1] <= 0) {
                result.add(block)
                continue
            }
            val currentTotal = grid[0] + grid[1] + grid[2]
            if (abs(currentTotal - contentWidth) <= 2) {
                result.add(block)
                continue
            }
            val columnWidth = ((contentWidth - grid[1]) / 2).coerceAtLeast(1)
            val newGrid = listOf(columnWidth, grid[1], columnWidth)
            val newRows = block.rows.map { row ->
                val cells = row.cells.mapIndexed { index, cell ->
                    val width = newGrid.getOrNull(index) ?: cell.widthTwips
                    val clampedBlocks = clampCellImageWidths(cell.blocks, width)
                    cell.copy(blocks = clampedBlocks, widthTwips = width)
                }
                row.copy(cells = cells)
            }
            result.add(block.copy(columnWidthsTwips = newGrid, rows = newRows))
            changed = true
        }
        return if (changed) result else blocks
    }

    private fun clampCellImageWidths(blocks: List<DocxBlock>, cellWidthTwips: Int): List<DocxBlock> {
        val maxWidthEmu = cellWidthTwips.toLong() * 635L
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block is DocxBlock.Image && block.image.widthEmu > maxWidthEmu) {
                val image = block.image
                val scale = maxWidthEmu.toDouble() / image.widthEmu.toDouble()
                val newHeight = (image.heightEmu.toDouble() * scale).toLong().coerceAtLeast(1L)
                result.add(DocxBlock.Image(image.copy(widthEmu = maxWidthEmu, heightEmu = newHeight)))
                changed = true
            } else {
                result.add(block)
            }
        }
        return if (changed) result else blocks
    }

    private fun shrinkOversizedTableRows(
        blocks: List<DocxBlock>,
        pageSetup: DocxPageSetup
    ): List<DocxBlock> {
        val contentHeight = (pageSetup.pageHeightTwips -
            pageSetup.margins.topTwips - pageSetup.margins.bottomTwips).coerceAtLeast(1)
        val contentWidth = (pageSetup.pageWidthTwips -
            pageSetup.margins.leftTwips - pageSetup.margins.rightTwips).coerceAtLeast(1)
        val targetPageHeight = contentHeight.coerceAtLeast(1)
        val accurateEstimator = hasAsymmetricColumnTable(blocks)
        val pageHeight = if (accurateEstimator) {
            PageHeightFitter.estimateBlocksHeightTwips(blocks, contentWidth)
        } else {
            estimateBlocksHeightTwips(blocks)
        }
        if (pageHeight <= targetPageHeight) return blocks

        var tableHeight = 0
        for (block in blocks) {
            if (block !is DocxBlock.Table) continue
            for (row in block.rows) {
                tableHeight += row.cells.maxOfOrNull { cell ->
                    estimateCellHeightForShrink(
                        cell.blocks,
                        if (accurateEstimator) cellWidthTwips(cell, contentWidth) else 0
                    )
                } ?: 0
            }
        }
        if (tableHeight <= 0) return blocks
        val nonTableHeight = (pageHeight - tableHeight).coerceAtLeast(0)
        val availableTableHeight = (targetPageHeight - nonTableHeight).coerceAtLeast(1)
        val scale = availableTableHeight.toFloat() / tableHeight.toFloat()
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            val newRows = block.rows.map { row ->
                val rowHeight = row.cells.maxOfOrNull { cell ->
                    estimateCellHeightForShrink(
                        cell.blocks,
                        if (accurateEstimator) cellWidthTwips(cell, contentWidth) else 0
                    )
                } ?: 0
                val rowTarget = kotlin.math.floor(rowHeight.toDouble() * scale)
                    .toInt().coerceAtLeast(1)
                val newCells = row.cells.map { cell ->
                    val cellWidth = if (accurateEstimator) {
                        cellWidthTwips(cell, contentWidth)
                    } else {
                        0
                    }
                    val height = estimateCellHeightForShrink(cell.blocks, cellWidth)
                    if (height > rowTarget) {
                        val fitted = fitCellToTargetHeight(cell.blocks, rowTarget, cellWidth)
                        if (fitted !== cell.blocks) changed = true
                        cell.copy(blocks = fitted)
                    } else {
                        cell
                    }
                }
                row.copy(cells = newCells)
            }
            result.add(block.copy(rows = newRows))
        }
        return if (changed) result else blocks
    }

    private fun hasAsymmetricColumnTable(blocks: List<DocxBlock>): Boolean {
        return blocks.any { block ->
            if (block !is DocxBlock.Table) return@any false
            val grid = block.columnWidthsTwips
            block.rows.size == 1 && grid.size == 3 && grid[1] > 0 &&
                grid[0] != grid[2]
        }
    }

    private fun cellWidthTwips(cell: DocxTableCell, fallbackWidth: Int): Int {
        val width = cell.widthTwips
        return if (width > 0) width else fallbackWidth.coerceAtLeast(1)
    }

    private fun estimateCellHeightForShrink(blocks: List<DocxBlock>, widthTwips: Int): Int {
        return if (widthTwips > 0) {
            PageHeightFitter.estimateBlocksHeightTwips(blocks, widthTwips)
        } else {
            estimateCellHeightTwips(blocks)
        }
    }

    private fun estimateBlocksHeightTwips(blocks: List<DocxBlock>): Int {
        var total = 0
        for (block in blocks) {
            when (block) {
                is DocxBlock.Table -> {
                    for (row in block.rows) {
                        total += row.cells.maxOfOrNull {
                            estimateCellHeightTwips(it.blocks)
                        } ?: 0
                    }
                }
                is DocxBlock.Paragraph -> total += estimateParagraphHeightTwips(block.paragraph)
                is DocxBlock.Image -> {
                    total += (block.image.heightEmu / 635L).toInt().coerceAtLeast(1) +
                        block.image.spaceBeforeTwips.coerceAtLeast(0)
                }
                is DocxBlock.Rule -> {
                    val before = if (block.compact) 0 else block.spaceBeforeTwips.coerceAtLeast(0)
                    total += before + 1
                }
                else -> Unit
            }
        }
        return total
    }

    private fun convertTableExactLineSpacingForDocs(
        blocks: List<DocxBlock>
    ): List<DocxBlock> {
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            val newRows = block.rows.map { row ->
                val newCells = row.cells.map { cell ->
                    val newCellBlocks = cell.blocks.map { cellBlock ->
                        if (cellBlock !is DocxBlock.Paragraph) return@map cellBlock
                        val paragraph = cellBlock.paragraph
                        if (paragraph.lineSpacingRule != DocxLineRule.EXACT ||
                            paragraph.lineSpacingTwips <= 0
                        ) {
                            return@map cellBlock
                        }
                        val maxSize = paragraph.runs.mapNotNull { it.sizePt }
                            .maxOrNull() ?: 11f
                        val singleLineTwips = (maxSize * 23f).roundToInt()
                            .coerceAtLeast(1)
                        if (paragraph.lineSpacingTwips >= singleLineTwips) {
                            return@map cellBlock
                        }
                        val autoLine = (paragraph.lineSpacingTwips * 240f /
                            singleLineTwips.toFloat()).roundToInt().coerceIn(1, 2400)
                        changed = true
                        DocxBlock.Paragraph(
                            paragraph.copy(
                                lineSpacingTwips = autoLine,
                                lineSpacingRule = DocxLineRule.AUTO
                            )
                        )
                    }
                    if (newCellBlocks !== cell.blocks) {
                        cell.copy(blocks = newCellBlocks)
                    } else {
                        cell
                    }
                }
                row.copy(cells = newCells)
            }
            result.add(block.copy(rows = newRows))
        }
        return if (changed) result else blocks
    }

    private fun estimateParagraphHeightTwips(paragraph: DocxParagraph): Int {
        val lines = paragraphWrappedLineCount(paragraph)
        val lineHeight = if (paragraph.lineSpacingTwips > 0 &&
            paragraph.lineSpacingRule == DocxLineRule.EXACT
        ) {
            paragraph.lineSpacingTwips
        } else {
            val size = paragraph.runs.mapNotNull { it.sizePt }
                .maxOrNull() ?: 11f
            (size * 1.2f * 20f).roundToInt().coerceAtLeast(1)
        }
        return paragraph.spaceBeforeTwips.coerceAtLeast(0) +
            paragraph.spaceAfterTwips.coerceAtLeast(0) +
            lineHeight * lines
    }

    private fun paragraphWrappedLineCount(paragraph: DocxParagraph): Int {
        val hardLines = 1 + paragraph.runs.sumOf { run ->
            run.text.count { it == '\n' }
        }
        return maxOf(hardLines, paragraph.wrappedLineCount.coerceAtLeast(0))
    }

    private fun estimateCellHeightTwips(blocks: List<DocxBlock>): Int {
        var total = 0
        for (block in blocks) {
            when (block) {
                is DocxBlock.Paragraph -> total += estimateParagraphHeightTwips(block.paragraph)
                is DocxBlock.Image -> {
                    total += (block.image.heightEmu / 635L).toInt().coerceAtLeast(1) +
                        block.image.spaceBeforeTwips.coerceAtLeast(0)
                }
                is DocxBlock.Rule -> {
                    val before = if (block.compact) 0 else block.spaceBeforeTwips.coerceAtLeast(0)
                    total += before + 1
                }
                is DocxBlock.Table -> {
                    for (row in block.rows) {
                        total += row.cells.maxOfOrNull {
                            estimateCellHeightTwips(it.blocks)
                        } ?: 0
                    }
                }
                else -> Unit
            }
        }
        return total
    }

    private fun fitCellToTargetHeight(
        blocks: List<DocxBlock>,
        targetHeight: Int,
        cellWidthTwips: Int
    ): List<DocxBlock> {
        val excess = estimateCellHeightForShrink(blocks, cellWidthTwips) - targetHeight
        if (excess <= 0) return blocks
        // Paragraph or border/rule spacer spacing is trimmed to zero before
        // any line pitch is touched, so source gaps absorb small overflows
        // instead of advancing line pitch.
        var current = trimParagraphSpacing(blocks, excess, cellWidthTwips > 0)
        var remaining = estimateCellHeightForShrink(current, cellWidthTwips) - targetHeight
        if (remaining <= 0) return current
        var adjustableLines = 0
        for (block in current) {
            val paragraph = (block as? DocxBlock.Paragraph)?.paragraph ?: continue
            if (paragraph.lineSpacingTwips <= 0 ||
                paragraph.lineSpacingRule != DocxLineRule.EXACT
            ) {
                continue
            }
            val minLine = paragraphMinimumLinePitchTwips(paragraph)
            if (paragraph.lineSpacingTwips > minLine) {
                adjustableLines += paragraphWrappedLineCount(paragraph)
            }
        }
        if (adjustableLines <= 0) return current
        val perLine = (remaining + adjustableLines - 1) / adjustableLines
        var changed = false
        val result = ArrayList<DocxBlock>(current.size)
        for (block in current) {
            if (block is DocxBlock.Paragraph) {
                val paragraph = block.paragraph
                if (paragraph.lineSpacingTwips > 0 &&
                    paragraph.lineSpacingRule == DocxLineRule.EXACT
                ) {
                    val minLine = paragraphMinimumLinePitchTwips(paragraph)
                    val reduced = paragraph.lineSpacingTwips - perLine
                    val newLine = if (reduced < minLine) {
                        minOf(paragraph.lineSpacingTwips, minLine)
                    } else {
                        reduced
                    }
                    if (newLine != paragraph.lineSpacingTwips) {
                        result.add(
                            DocxBlock.Paragraph(
                                paragraph.copy(lineSpacingTwips = newLine)
                            )
                        )
                        changed = true
                    } else {
                        result.add(block)
                    }
                } else {
                    result.add(block)
                }
            } else {
                result.add(block)
            }
        }
        return if (changed) result else current
    }

    private fun trimParagraphSpacing(
        blocks: List<DocxBlock>,
        amount: Int,
        trimRuleSpacers: Boolean = false
    ): List<DocxBlock> {
        if (amount <= 0) return blocks
        var remaining = amount
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block is DocxBlock.Rule) {
                if (!trimRuleSpacers || block.compact || remaining <= 0) {
                    result.add(block)
                    continue
                }
                val before = block.spaceBeforeTwips.coerceAtLeast(0)
                if (before > 0) {
                    val cut = minOf(before, remaining)
                    remaining -= cut
                    result.add(block.copy(spaceBeforeTwips = before - cut))
                    changed = true
                } else {
                    result.add(block)
                }
                continue
            }
            if (block !is DocxBlock.Paragraph) {
                result.add(block)
                continue
            }
            val paragraph = block.paragraph
            var after = paragraph.spaceAfterTwips.coerceAtLeast(0)
            var before = paragraph.spaceBeforeTwips.coerceAtLeast(0)
            if (remaining > 0 && after > 0) {
                val cut = minOf(after, remaining)
                after -= cut
                remaining -= cut
            }
            if (remaining > 0 && before > 0) {
                val cut = minOf(before, remaining)
                before -= cut
                remaining -= cut
            }
            if (after != paragraph.spaceAfterTwips || before != paragraph.spaceBeforeTwips) {
                result.add(
                    DocxBlock.Paragraph(
                        paragraph.copy(
                            spaceBeforeTwips = before,
                            spaceAfterTwips = after
                        )
                    )
                )
                changed = true
            } else {
                result.add(block)
            }
        }
        return if (changed) result else blocks
    }

    /**
     * Column tables are fixed single-row tables (cantSplit) holding one PDF
     * page's columns. When a row's reflowed prose cannot shrink below the 1.15x
     * font pitch floor, the page bottom margin is relaxed instead of letting
     * the row be pushed whole onto the next page. The top margin (content
     * origin) is untouched.
     */
    private fun relaxBottomMarginForFixedTableRows(
        blocks: List<DocxBlock>,
        pageSetup: DocxPageSetup
    ): DocxPageSetup {
        val hasFixedTableRow = blocks.any { block ->
            block is DocxBlock.Table && block.rows.size == 1 &&
                block.columnWidthsTwips.size == 3
        }
        if (!hasFixedTableRow) return pageSetup
        val contentHeight = (pageSetup.pageHeightTwips -
            pageSetup.margins.topTwips - pageSetup.margins.bottomTwips).coerceAtLeast(1)
        val estimated = estimateBlocksHeightTwips(blocks)
        val target = contentHeight - TABLE_PAGE_FIT_SLACK_TWIPS
        if (estimated <= target) return pageSetup
        val overflow = estimated - target
        val minBottom = if (hasManySymmetricTableRows(blocks)) {
            0
        } else {
            MIN_FITTED_BOTTOM_MARGIN_TWIPS
        }
        val newBottom = (pageSetup.margins.bottomTwips - overflow)
            .coerceAtLeast(minBottom)
        if (newBottom >= pageSetup.margins.bottomTwips) return pageSetup
        return pageSetup.copy(
            margins = pageSetup.margins.copy(bottomTwips = newBottom)
        )
    }

    /**
     * When a column-table page needed bottom margin relief, reflowed prose at
     * Times metrics still wraps a few percent more lines than the justified
     * source. Each column table gains [COLUMN_TABLE_WIDEN_TWIPS] per column,
     * paid for by trimming both side margins by the same amount, so the outer
     * text block stays symmetric and the engine wraps back to source line
     * counts. Pages whose side margins cannot shrink are left unchanged.
     */
    private fun widenColumnTablePages(pages: List<DocxPage>): List<DocxPage> {
        val result = ArrayList<DocxPage>(pages.size)
        for (page in pages) {
            val setup = page.pageSetup
            if (setup == null || !hasReflowedColumnTable(page.blocks)) {
                result.add(page)
                continue
            }
            val margins = setup.margins
            if (margins.leftTwips - COLUMN_TABLE_WIDEN_TWIPS < MIN_SIDE_MARGIN_TWIPS ||
                margins.rightTwips - COLUMN_TABLE_WIDEN_TWIPS < MIN_SIDE_MARGIN_TWIPS
            ) {
                result.add(page)
                continue
            }
            val widenedBlocks = page.blocks.map { block ->
                if (isColumnTable(block)) {
                    widenColumnTable(block as DocxBlock.Table)
                } else {
                    block
                }
            }
            result.add(
                page.copy(
                    blocks = widenedBlocks,
                    pageSetup = setup.copy(
                        margins = margins.copy(
                            leftTwips = margins.leftTwips - COLUMN_TABLE_WIDEN_TWIPS,
                            rightTwips = margins.rightTwips - COLUMN_TABLE_WIDEN_TWIPS
                        )
                    )
                )
            )
        }
        return result
    }

    private fun hasManySymmetricTableRows(blocks: List<DocxBlock>): Boolean {
        var count = 0
        for (block in blocks) {
            if (block !is DocxBlock.Table) continue
            val grid = block.columnWidthsTwips
            if (block.rows.size == 1 && grid.size == 3 &&
                grid[0] == grid[2] && grid[1] > 0
            ) {
                count++
                if (count >= 4) return true
            }
        }
        return false
    }

    private fun hasSymmetricColumnTable(blocks: List<DocxBlock>): Boolean {
        return blocks.any { isColumnTable(it) }
    }

    private fun hasReflowedColumnTable(blocks: List<DocxBlock>): Boolean {
        return blocks.any { block ->
            if (!isColumnTable(block)) return@any false
            val table = block as DocxBlock.Table
            table.rows.any { row ->
                row.cells.any { cell ->
                    cell.blocks.any { cellBlock ->
                        cellBlock is DocxBlock.Paragraph &&
                            cellBlock.paragraph.wrappedLineCount > 0
                    }
                }
            }
        }
    }

    private fun isColumnTable(block: DocxBlock): Boolean {
        if (block !is DocxBlock.Table) return false
        val grid = block.columnWidthsTwips
        return grid.size == 3 && grid[0] == grid[2] && grid[1] > 0 && block.rows.size == 1
    }

    private fun widenColumnTable(table: DocxBlock.Table): DocxBlock.Table {
        val grid = table.columnWidthsTwips
        val widenedGrid = listOf(
            grid[0] + COLUMN_TABLE_WIDEN_TWIPS,
            grid[1],
            grid[2] + COLUMN_TABLE_WIDEN_TWIPS
        )
        val rows = table.rows.map { row ->
            row.copy(
                cells = row.cells.mapIndexed { index, cell ->
                    val targetWidth = when (index) {
                        0 -> widenedGrid[0]
                        2 -> widenedGrid[2]
                        else -> cell.widthTwips
                    }
                    if (targetWidth != cell.widthTwips) {
                        cell.copy(widthTwips = targetWidth)
                    } else {
                        cell
                    }
                }
            )
        }
        return table.copy(columnWidthsTwips = widenedGrid, rows = rows)
    }

    /**
     * A page that needed a relaxed bottom margin shares the smallest bottom
     * margin of its page group so the document keeps one uniform page setup
     * (no extra per-page section breaks) while every page keeps the extra
     * room.
     */
    private fun normalizeRelaxedBottomMargins(pages: List<DocxPage>): List<DocxPage> {
        val minBottom = HashMap<Triple<Int, Int, Int>, Int>()
        for (page in pages) {
            val setup = page.pageSetup ?: continue
            val key = Triple(setup.pageWidthTwips, setup.pageHeightTwips, setup.margins.topTwips)
            val bottom = setup.margins.bottomTwips
            val existing = minBottom[key]
            if (existing == null || bottom < existing) minBottom[key] = bottom
        }
        var changed = false
        val result = ArrayList<DocxPage>(pages.size)
        for (page in pages) {
            val setup = page.pageSetup
            if (setup == null) {
                result.add(page)
                continue
            }
            val key = Triple(setup.pageWidthTwips, setup.pageHeightTwips, setup.margins.topTwips)
            val bottom = minBottom[key] ?: setup.margins.bottomTwips
            if (bottom < setup.margins.bottomTwips) {
                result.add(
                    page.copy(
                        pageSetup = setup.copy(
                            margins = setup.margins.copy(bottomTwips = bottom)
                        )
                    )
                )
                changed = true
            } else {
                result.add(page)
            }
        }
        return if (changed) result else pages
    }

    /**
     * Line pitch floors are the 1.15x font minimum that Google Docs enforces:
     * LibreOffice honors a smaller exact/auto pitch while Docs clamps it back
     * up, which made table rows overflow only in Docs.
     */
    private fun paragraphMinimumLinePitchTwips(paragraph: DocxParagraph): Int {
        val maxSize = paragraph.runs.mapNotNull { it.sizePt }
            .maxOrNull() ?: 11f
        val gdFloor = (maxSize * 23f).roundToInt()
        return maxOf(MIN_TABLE_LINE_SPACING_TWIPS, gdFloor)
    }

    private fun normalizePageColumns(pages: List<DocxPage>): List<DocxPage> {
        var activeColumns: Int? = null
        val normalized = ArrayList<DocxPage>(pages.size)
        for (page in pages) {
            val blocks = page.blocks
            if (blocks.isEmpty()) {
                normalized.add(page)
                continue
            }
            val first = blocks.first()
            val keptBlocks: List<DocxBlock>
            if (first is DocxBlock.ColumnsStart) {
                val previous = activeColumns
                if (previous != null && previous == first.columns.count) {
                    keptBlocks = blocks.drop(1)
                } else {
                    activeColumns = first.columns.count
                    keptBlocks = blocks
                }
                for (index in 1 until blocks.size) {
                    val block = blocks[index]
                    if (block is DocxBlock.ColumnsStart) {
                        activeColumns = block.columns.count
                    }
                }
            } else {
                for (block in blocks) {
                    if (block is DocxBlock.ColumnsStart) {
                        activeColumns = block.columns.count
                    }
                }
                keptBlocks = blocks
            }
            normalized.add(
                DocxPage(
                    blocks = keptBlocks,
                    pageSetup = page.pageSetup,
                    header = page.header,
                    footer = page.footer,
                    firstHeader = page.firstHeader
                )
            )
        }
        return normalized
    }

    private data class ContentBounds(
        val leftPt: Float,
        val rightPt: Float,
        val topPt: Float,
        val bottomPt: Float
    )

    private fun computeGroupedMargins(
        document: PDDocument,
        pageCount: Int,
        furniture: FurnitureDetection
    ): MarginComputation {
        val sampleCount = minOf(pageCount, MARGIN_SAMPLE_PAGES)
        val perPageSampleCount = minOf(pageCount, PER_PAGE_MARGIN_SAMPLE_PAGES)
        val samples = LinkedHashMap<PageKey, MutableList<MarginPoints>>()
        val perPageMargins = LinkedHashMap<Int, MarginPoints>()
        for (pageIndex in 0 until perPageSampleCount) {
            val page = try {
                document.getPage(pageIndex)
            } catch (e: Exception) {
                null
            } ?: continue
            val pageSize = displaySize(page)
            val pageWidthPt = pageSize.first
            val pageHeightPt = pageSize.second
            if (!pageWidthPt.isFinite() || !pageHeightPt.isFinite() ||
                pageWidthPt <= 0f || pageHeightPt <= 0f
            ) {
                continue
            }
            val collector = WordCollector()
            collector.sortByPosition = true
            collector.startPage = pageIndex + 1
            collector.endPage = pageIndex + 1
            try {
                collector.getText(document)
            } catch (e: Exception) {
                // Use whatever words were collected before the failure.
            }
            val rawWords = collector.words
            val filteredWords = filterFurnitureWords(rawWords, pageIndex, furniture)
            val rawBounds = contentBounds(rawWords) ?: continue
            val filteredBounds = contentBounds(filteredWords) ?: rawBounds
            if (pageIndex < sampleCount) {
                val key = pageKey(pageWidthPt, pageHeightPt)
                val sides = MarginPoints(
                    leftPt = rawBounds.leftPt,
                    rightPt = pageWidthPt - rawBounds.rightPt,
                    topPt = filteredBounds.topPt,
                    bottomPt = pageHeightPt - rawBounds.bottomPt
                )
                samples.getOrPut(key) { ArrayList() }.add(sides)
            }
            val horizontal = horizontalContentBounds(rawWords, pageHeightPt)
            val perPageLeft = horizontal?.first ?: rawBounds.leftPt
            val perPageRight = horizontal?.second ?: rawBounds.rightPt
            val perPageTop = calibratedTopMarginPt(
                filteredWords,
                pageHeightPt,
                filteredBounds.topPt
            )
            perPageMargins[pageIndex] = MarginPoints(
                leftPt = perPageLeft,
                rightPt = pageWidthPt - perPageRight,
                topPt = perPageTop,
                bottomPt = pageHeightPt - rawBounds.bottomPt
            )
        }
        val result = LinkedHashMap<PageKey, DocxMargins>(samples.size)
        val sparseDimensions = LinkedHashMap<PageKey, SparseDimensions>(samples.size)
        val referenceMargins = LinkedHashMap<PageKey, MarginPoints>(samples.size)
        val minMarginPt = MIN_MARGIN_TWIPS.toFloat() / TWIPS_PER_POINT.toFloat()
        for ((key, sidesList) in samples) {
            val pageWidthTwips = (key.widthPt * TWIPS_PER_POINT).coerceAtLeast(1)
            val pageHeightTwips = (key.heightPt * TWIPS_PER_POINT).coerceAtLeast(1)
            val maxHorizontal = (pageWidthTwips - MIN_MARGIN_TWIPS)
                .coerceAtLeast(MIN_MARGIN_TWIPS)
            val maxVertical = (pageHeightTwips - MIN_MARGIN_TWIPS)
                .coerceAtLeast(MIN_MARGIN_TWIPS)
            val pageWidthPt = key.widthPt.toFloat()
            val pageHeightPt = key.heightPt.toFloat()
            val maxHorizontalPt = (pageWidthPt - minMarginPt).coerceAtLeast(minMarginPt)
            val maxVerticalPt = (pageHeightPt - minMarginPt).coerceAtLeast(minMarginPt)

            var leftPt = medianPoints(
                sidesList.map { it.leftPt },
                minMarginPt,
                maxHorizontalPt
            )
            var rightPt = medianPoints(
                sidesList.map { it.rightPt },
                minMarginPt,
                maxHorizontalPt
            )
            // Use the tightest sampled top/bottom margins so the usable height
            // covers every page in the group and the top aligns with the source.
            var topPt = minPoints(
                sidesList.map { it.topPt },
                minMarginPt,
                maxVerticalPt
            )
            var bottomPt = minPoints(
                sidesList.map { it.bottomPt },
                minMarginPt,
                maxVerticalPt
            )

            // Sparse content boxes can yield huge per-page margins, leaving an
            // unusably small text column/height. Expand any dimension below 60%
            // of the page back to roughly 75% usable, while keeping content-side
            // margins (left/top) and at least the minimum margin on the other side.
            val usableWidthPt = pageWidthPt - leftPt - rightPt
            val sparseWidth = usableWidthPt < 0.6f * pageWidthPt
            if (sparseWidth) {
                val targetWidthPt = 0.75f * pageWidthPt
                if (leftPt + minMarginPt <= pageWidthPt - targetWidthPt) {
                    val newRightPt = maxOf(
                        minMarginPt,
                        pageWidthPt - leftPt - targetWidthPt
                    )
                    if (newRightPt < rightPt) rightPt = newRightPt
                }
            }
            val usableHeightPt = pageHeightPt - topPt - bottomPt
            val sparseHeight = usableHeightPt < 0.6f * pageHeightPt
            if (sparseHeight) {
                val targetHeightPt = 0.75f * pageHeightPt
                if (topPt + minMarginPt <= pageHeightPt - targetHeightPt) {
                    val newBottomPt = maxOf(
                        minMarginPt,
                        pageHeightPt - topPt - targetHeightPt
                    )
                    if (newBottomPt < bottomPt) bottomPt = newBottomPt
                }
            }
            referenceMargins[key] = MarginPoints(
                leftPt = leftPt,
                rightPt = rightPt,
                topPt = topPt,
                bottomPt = bottomPt
            )
            sparseDimensions[key] = SparseDimensions(
                width = sparseWidth,
                height = sparseHeight
            )

            // Dense groups gain ~11pt of usable height from the bottom so the
            // page content shifts down ~5pt to match the source baselines;
            // the 8pt floor keeps the page-1 footer (baseline ~12.9pt) on the
            // page. Sparse groups stay unchanged.
            val dense = !sparseWidth && !sparseHeight
            if (dense) {
                bottomPt = maxOf(DENSE_BOTTOM_MARGIN_MIN_PT, bottomPt - 11f)
                if (topPt + bottomPt > pageHeightPt - 18f) {
                    bottomPt = maxOf(18f, pageHeightPt - 18f - topPt)
                }
            }
            val bottomMinTwips = if (dense) {
                DENSE_BOTTOM_MARGIN_MIN_TWIPS
            } else {
                MIN_MARGIN_TWIPS
            }

            result[key] = DocxMargins(
                topTwips = (topPt * TWIPS_PER_POINT.toFloat()).roundToInt()
                    .coerceIn(MIN_MARGIN_TWIPS, maxVertical),
                rightTwips = (rightPt * TWIPS_PER_POINT.toFloat()).roundToInt()
                    .coerceIn(MIN_MARGIN_TWIPS, maxHorizontal),
                bottomTwips = (bottomPt * TWIPS_PER_POINT.toFloat()).roundToInt()
                    .coerceIn(bottomMinTwips, maxVertical),
                leftTwips = (leftPt * TWIPS_PER_POINT.toFloat()).roundToInt()
                    .coerceIn(MIN_MARGIN_TWIPS, maxHorizontal)
            )
        }
        return MarginComputation(
            groups = result,
            perPageMargins = perPageMargins,
            sparseDimensions = sparseDimensions,
            referenceMargins = referenceMargins
        )
    }

    private fun marginsForPage(
        pageIndex: Int,
        widthPt: Float,
        heightPt: Float,
        key: PageKey,
        groupMargins: DocxMargins,
        computation: MarginComputation
    ): DocxMargins {
        val pageMargins = computation.perPageMargins[pageIndex]
            ?: return groupMargins
        val sparse = computation.sparseDimensions[key]
            ?: SparseDimensions(width = false, height = false)
        val pageWidthTwips = (widthPt * TWIPS_PER_POINT.toFloat()).roundToInt()
            .coerceAtLeast(1)
        val pageHeightTwips = (heightPt * TWIPS_PER_POINT.toFloat()).roundToInt()
            .coerceAtLeast(1)
        val maxHorizontal = (pageWidthTwips - MIN_MARGIN_TWIPS)
            .coerceAtLeast(MIN_MARGIN_TWIPS)
        val maxVertical = (pageHeightTwips - MIN_MARGIN_TWIPS)
            .coerceAtLeast(MIN_MARGIN_TWIPS)
        val pageUsableWidth = widthPt - pageMargins.leftPt - pageMargins.rightPt
        val pageUsableHeight = heightPt - pageMargins.topPt - pageMargins.bottomPt
        val pageWidthSparse = !pageUsableWidth.isFinite() ||
            pageUsableWidth < 0.6f * widthPt
        val pageHeightSparse = !pageUsableHeight.isFinite() ||
            pageUsableHeight < 0.6f * heightPt
        val allowHorizontal = !sparse.width && !pageWidthSparse
        val allowVertical = !sparse.height && !pageHeightSparse
        val groupTopPt = groupMargins.topTwips / TWIPS_PER_POINT.toFloat()
        val groupRightPt = groupMargins.rightTwips / TWIPS_PER_POINT.toFloat()
        val groupLeftPt = groupMargins.leftTwips / TWIPS_PER_POINT.toFloat()
        val topOverrideThreshold = if (pageIndex == 0) {
            PAGE_ONE_TOP_MARGIN_OVERRIDE_PT
        } else {
            PER_PAGE_MARGIN_OVERRIDE_PT
        }
        return DocxMargins(
            topTwips = overrideSide(
                pageMargins.topPt,
                groupTopPt,
                groupMargins.topTwips,
                allowVertical,
                maxVertical,
                topOverrideThreshold
            ),
            rightTwips = overrideSide(
                pageMargins.rightPt,
                groupRightPt,
                groupMargins.rightTwips,
                allowHorizontal,
                maxHorizontal
            ),
            bottomTwips = groupMargins.bottomTwips,
            leftTwips = overrideSide(
                pageMargins.leftPt,
                groupLeftPt,
                groupMargins.leftTwips,
                allowHorizontal,
                maxHorizontal
            )
        )
    }

    private fun overrideSide(
        pagePt: Float,
        groupPt: Float,
        groupTwips: Int,
        allowOverride: Boolean,
        maxTwips: Int,
        thresholdPt: Float = PER_PAGE_MARGIN_OVERRIDE_PT
    ): Int {
        if (!allowOverride) return groupTwips
        if (!pagePt.isFinite() || !groupPt.isFinite()) return groupTwips
        if (abs(pagePt - groupPt) <= thresholdPt) return groupTwips
        return (pagePt * TWIPS_PER_POINT.toFloat()).roundToInt()
            .coerceIn(MIN_MARGIN_TWIPS, maxTwips)
    }

    private fun pageKey(widthPt: Float, heightPt: Float): PageKey {
        return PageKey(
            widthPt = widthPt.roundToInt(),
            heightPt = heightPt.roundToInt()
        )
    }

    private fun defaultMargins(): DocxMargins {
        return DocxMargins(
            topTwips = DEFAULT_MARGIN_TWIPS,
            rightTwips = DEFAULT_MARGIN_TWIPS,
            bottomTwips = DEFAULT_MARGIN_TWIPS,
            leftTwips = DEFAULT_MARGIN_TWIPS
        )
    }

    private fun detectFurniture(
        document: PDDocument,
        pageCount: Int
    ): FurnitureDetection {
        if (pageCount < FURNITURE_MIN_REPEAT_PAGES) {
            return FurnitureDetection(List(pageCount) { PageFurniture() }, false)
        }
        val pageLines = arrayOfNulls<RawPageLines>(pageCount)
        val pageWidths = FloatArray(pageCount)
        for (pageIndex in 0 until pageCount) {
            val page = try {
                document.getPage(pageIndex)
            } catch (e: Exception) {
                null
            } ?: continue
            val size = displaySize(page)
            val widthPt = size.first
            val heightPt = size.second
            if (!widthPt.isFinite() || !heightPt.isFinite() ||
                widthPt <= 0f || heightPt <= 0f
            ) {
                continue
            }
            pageWidths[pageIndex] = widthPt
            val words = collectPageWords(document, pageIndex + 1)
            val lines = groupFurnitureLines(words)
            if (lines.isEmpty()) {
                pageLines[pageIndex] = RawPageLines(emptyList(), emptyList())
                continue
            }
            val topLines = lines
                .filter { it.baselineY <= heightPt * FURNITURE_TOP_BAND_FRACTION }
                .sortedWith(compareBy<FurnitureLine> { it.baselineY }.thenBy { it.leftPt })
            val bottomBand = minOf(
                FURNITURE_BOTTOM_BAND_PT,
                heightPt * FURNITURE_BOTTOM_BAND_FRACTION
            )
            val bottomLines = lines
                .filter { it.baselineY >= heightPt - bottomBand }
                .sortedWith(compareBy<FurnitureLine> { it.baselineY }.thenBy { it.leftPt })
            pageLines[pageIndex] = RawPageLines(topLines, bottomLines)
        }

        val headerStats = collectFurnitureSegmentKeys(pageLines, topBand = true)
        val headerStableKeys = stableFurnitureKeys(headerStats, pageCount)
        val headerKey = headerStableKeys
            .maxWithOrNull(
                compareBy<String> { headerStats[it]?.size ?: 0 }.thenBy { it.length }
            )

        val footerStats = collectFurnitureSegmentKeys(pageLines, topBand = false)
        val footerStableKeys = stableFurnitureKeys(footerStats, pageCount)
        val footerKey = footerStableKeys
            .maxWithOrNull(
                compareBy<String> { footerStats[it]?.size ?: 0 }.thenBy { it.length }
            )

        val pageNumberCandidates = ArrayList<PdfFurniture.PageNumberCandidate>()
        val candidateLine = HashMap<PdfFurniture.PageNumberCandidate, FurnitureLine>()
        for (pageIndex in 0 until pageCount) {
            val widthPt = pageWidths[pageIndex]
            if (!widthPt.isFinite() || widthPt <= 0f) continue
            val raw = pageLines[pageIndex] ?: continue
            val bandLines = listOf(
                0 to raw.topLines,
                1 to raw.bottomLines
            )
            for ((band, lines) in bandLines) {
                for (line in lines) {
                    val token = line.text.trim()
                    if (!PAGE_NUMBER_TOKEN_REGEX.matches(token)) continue
                    val value = token.toIntOrNull() ?: continue
                    val candidate = PdfFurniture.PageNumberCandidate(
                        pageIndex = pageIndex,
                        value = value,
                        centerX = (line.leftPt + line.rightPt) * 0.5f,
                        band = band
                    )
                    pageNumberCandidates.add(candidate)
                    candidateLine[candidate] = line
                }
            }
        }
        val selectedPageNumbers = PdfFurniture.selectPageNumberSequence(
            pageNumberCandidates,
            pageCount,
            FURNITURE_PAGE_NUMBER_X_TOLERANCE_PT
        )
        val pageNumberLines = arrayOfNulls<FurnitureLine>(pageCount)
        for (selected in selectedPageNumbers) {
            pageNumberLines[selected.pageIndex] = candidateLine[selected]
        }

        val pages = ArrayList<PageFurniture>(pageCount)
        var detected = false
        for (pageIndex in 0 until pageCount) {
            val raw = pageLines[pageIndex]
            val header = if (headerKey != null) {
                findFurnitureOccurrenceLine(
                    raw?.topLines.orEmpty(),
                    headerKey,
                    headerStableKeys
                )
            } else {
                null
            }
            val footerText = if (footerKey != null) {
                findFurnitureOccurrenceLine(
                    raw?.bottomLines.orEmpty(),
                    footerKey,
                    footerStableKeys
                )
            } else {
                null
            }
            val pageNumber = pageNumberLines[pageIndex]
            if (header != null || footerText != null || pageNumber != null) detected = true
            pages.add(PageFurniture(header, footerText, pageNumber))
        }
        return FurnitureDetection(pages, detected)
    }

    private fun collectFurnitureSegmentKeys(
        pageLines: Array<RawPageLines?>,
        topBand: Boolean
    ): LinkedHashMap<String, LinkedHashMap<Int, Float>> {
        val stats = LinkedHashMap<String, LinkedHashMap<Int, Float>>()
        for (pageIndex in pageLines.indices) {
            val raw = pageLines[pageIndex] ?: continue
            val lines = if (topBand) raw.topLines else raw.bottomLines
            for (line in lines) {
                for (segment in splitFurnitureLineSegments(line)) {
                    val key = PdfFurniture.repeatKey(segment.text)
                    if (!PdfFurniture.isValidRepeatKey(key)) continue
                    val pages = stats.getOrPut(key) { LinkedHashMap() }
                    val existing = pages[pageIndex]
                    if (existing == null || segment.leftPt < existing) {
                        pages[pageIndex] = segment.leftPt
                    }
                }
            }
        }
        return stats
    }

    private fun stableFurnitureKeys(
        stats: Map<String, Map<Int, Float>>,
        pageCount: Int
    ): Set<String> {
        val result = LinkedHashSet<String>()
        for ((key, pages) in stats) {
            if (pages.size < FURNITURE_MIN_REPEAT_PAGES || pages.size * 2 < pageCount) {
                continue
            }
            val minLeft = pages.values.minOrNull() ?: continue
            val maxLeft = pages.values.maxOrNull() ?: continue
            if (maxLeft - minLeft > FURNITURE_SEGMENT_X_TOLERANCE_PT) continue
            result.add(key)
        }
        return result
    }

    private fun findFurnitureOccurrenceLine(
        lines: List<FurnitureLine>,
        targetKey: String,
        stableKeys: Set<String>
    ): FurnitureLine? {
        val matchingLine = lines
            .filter { line ->
                splitFurnitureLineSegments(line).any { segment ->
                    PdfFurniture.repeatKey(segment.text) == targetKey
                }
            }
            .minWithOrNull(
                compareBy<FurnitureLine> { it.baselineY }.thenBy { it.leftPt }
            )
            ?: return null
        val segments = splitFurnitureLineSegments(matchingLine)
        val included = segments.filter { segment ->
            val key = PdfFurniture.repeatKey(segment.text)
            key == targetKey ||
                (key.isNotEmpty() && stableKeys.contains(key)) ||
                key.isEmpty() ||
                PdfFurniture.findPageNumberToken(segment.text) != null
        }
        if (included.isEmpty()) return matchingLine
        return buildFurnitureLineFromSegments(matchingLine, included)
    }

    private fun buildFurnitureLineFromSegments(
        original: FurnitureLine,
        segments: List<FurnitureSegment>
    ): FurnitureLine {
        val words = segments
            .flatMap { it.words }
            .filter { it.run.text.isNotBlank() }
            .sortedBy { it.leftPt }
        if (words.isEmpty()) return original
        val text = words.joinToString(" ") { it.run.text.trim() }
        val normalized = normalizeFurnitureText(text)
        if (normalized.isEmpty()) return original
        val baseline = words.map { it.baselineY }
            .filter { it.isFinite() }
            .average()
            .toFloat()
        return FurnitureLine(
            words = words,
            baselineY = if (baseline.isFinite()) baseline else original.baselineY,
            topY = words.minOf { it.topY },
            bottomY = words.maxOf { it.bottomY },
            leftPt = words.minOf { it.leftPt },
            rightPt = words.maxOf { it.rightPt },
            fontSizePt = words.maxOf { it.fontSizePt },
            text = text,
            normalized = normalized
        )
    }

    private fun splitFurnitureLineSegments(
        line: FurnitureLine
    ): List<FurnitureSegment> {
        val words = line.words
            .filter { it.run.text.isNotBlank() }
            .sortedBy { it.leftPt }
        if (words.isEmpty()) return emptyList()
        val fontSize = line.fontSizePt.takeIf { it.isFinite() && it > 0f } ?: 11f
        val gapThreshold = maxOf(
            FURNITURE_SEGMENT_GAP_MIN_PT,
            FURNITURE_SEGMENT_GAP_FONT_FACTOR * fontSize
        )
        val result = ArrayList<FurnitureSegment>()
        var current = ArrayList<PdfWord>()
        var lastRight = Float.NaN

        fun flush() {
            if (current.isEmpty()) return
            val segmentWords = current.sortedBy { it.leftPt }
            val text = segmentWords.joinToString(" ") { it.run.text.trim() }
            if (text.isNotBlank()) {
                val segmentBaseline = segmentWords
                    .map { it.baselineY }
                    .filter { it.isFinite() }
                    .average()
                    .toFloat()
                result.add(
                    FurnitureSegment(
                        words = segmentWords,
                        leftPt = segmentWords.minOf { it.leftPt },
                        rightPt = segmentWords.maxOf { it.rightPt },
                        baselineY = if (segmentBaseline.isFinite()) {
                            segmentBaseline
                        } else {
                            line.baselineY
                        },
                        fontSizePt = segmentWords.maxOf { it.fontSizePt },
                        text = text
                    )
                )
            }
            current = ArrayList()
            lastRight = Float.NaN
        }

        for (word in words) {
            val left = word.leftPt
            if (current.isNotEmpty() && left.isFinite() && lastRight.isFinite() &&
                left - lastRight > gapThreshold
            ) {
                flush()
            }
            current.add(word)
            if (word.rightPt.isFinite()) {
                lastRight = if (lastRight.isFinite()) {
                    maxOf(lastRight, word.rightPt)
                } else {
                    word.rightPt
                }
            }
        }
        flush()
        return result
    }

    private fun furnitureLinePageNumberValue(line: FurnitureLine): Int? {
        val token = PdfFurniture.findPageNumberToken(line.text) ?: return null
        return token.token.toIntOrNull()
    }

    private fun groupFurnitureLines(words: List<PdfWord>): List<FurnitureLine> {
        val sorted = words
            .filter { it.run.text.isNotBlank() }
            .sortedWith(compareBy<PdfWord> { it.baselineY }.thenBy { it.leftPt })
        if (sorted.isEmpty()) return emptyList()
        val result = ArrayList<FurnitureLine>()
        var current = ArrayList<PdfWord>()
        var currentBaseline = Float.NaN
        var currentMaxFontSize = 0f

        fun flush() {
            if (current.isEmpty()) return
            val lineWords = current.sortedBy { it.leftPt }
            val text = lineWords.joinToString(" ") { it.run.text.trim() }
            val normalized = normalizeFurnitureText(text)
            if (normalized.isNotEmpty()) {
                result.add(
                    FurnitureLine(
                        words = lineWords,
                        baselineY = lineWords.map { it.baselineY }
                            .average().toFloat(),
                        topY = lineWords.minOf { it.topY },
                        bottomY = lineWords.maxOf { it.bottomY },
                        leftPt = lineWords.minOf { it.leftPt },
                        rightPt = lineWords.maxOf { it.rightPt },
                        fontSizePt = lineWords.maxOf { it.fontSizePt },
                        text = text,
                        normalized = normalized
                    )
                )
            }
            current = ArrayList()
            currentBaseline = Float.NaN
            currentMaxFontSize = 0f
        }

        for (word in sorted) {
            val baseline = word.baselineY
            if (!baseline.isFinite()) continue
            val wordFont = word.fontSizePt
                .takeIf { it.isFinite() && it > 0f } ?: 0f
            val tolerance = maxOf(
                FURNITURE_BASELINE_TOLERANCE_PT,
                0.35f * maxOf(wordFont, currentMaxFontSize)
            )
            if (current.isEmpty() || !currentBaseline.isFinite() ||
                abs(baseline - currentBaseline) <= tolerance
            ) {
                if (current.isEmpty()) {
                    currentBaseline = baseline
                    currentMaxFontSize = 0f
                }
                current.add(word)
                if (wordFont > currentMaxFontSize) currentMaxFontSize = wordFont
            } else {
                flush()
                currentBaseline = baseline
                currentMaxFontSize = wordFont
                current.add(word)
            }
        }
        flush()
        return result
    }

    private fun normalizeFurnitureText(text: String): String {
        return buildString {
            for (ch in text) {
                if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
            }
        }
    }

    private fun filterFurnitureWords(
        words: List<PdfWord>,
        pageIndex: Int,
        furniture: FurnitureDetection
    ): List<PdfWord> {
        if (!furniture.detected) return words
        val pageFurniture = furniture.pages.getOrNull(pageIndex) ?: return words
        val lines = listOfNotNull(pageFurniture.header, pageFurniture.footerText)
        if (lines.isEmpty()) return words
        return words.filterNot { word ->
            lines.any { line ->
                abs(word.baselineY - line.baselineY) <= FURNITURE_FILTER_TOLERANCE_PT &&
                    word.leftPt >= line.leftPt - FURNITURE_FILTER_TOLERANCE_PT &&
                    word.rightPt <= line.rightPt + FURNITURE_FILTER_TOLERANCE_PT
            }
        }
    }

    private fun furnitureFontSize(line: FurnitureLine): Float {
        return line.fontSizePt.takeIf { it.isFinite() && it > 0f } ?: 11f
    }

    private fun buildFurnitureParagraph(
        line: FurnitureLine,
        pageWidthPt: Float,
        pageHeightPt: Float,
        bodyLeftPt: Float,
        forceRight: Boolean,
        pageField: Boolean
    ): DocxParagraph {
        val fontSize = furnitureFontSize(line)
        val lineHeightTwips = (fontSize * FURNITURE_LINE_HEIGHT_FACTOR * 20f)
            .roundToInt()
            .coerceIn(120, 960)
        val builtParagraphs = try {
            PdfPageLayout.buildParagraphs(
                line.words,
                emptyList(),
                pageWidthPt,
                pageHeightPt
            )
        } catch (e: Exception) {
            emptyList()
        }
        val built = when (builtParagraphs.size) {
            1 -> builtParagraphs[0]
            0 -> return applyEmbeddedPageNumberField(
                buildDirectFurnitureParagraph(line, bodyLeftPt, lineHeightTwips, forceRight)
            )
            else -> {
                // Mixed-font baselines (e.g. a right-aligned page number in a
                // different size) can sort into separate paragraphs; rebuild
                // the single source line directly from its words instead.
                return applyEmbeddedPageNumberField(
                    buildDirectFurnitureParagraph(line, bodyLeftPt, lineHeightTwips, forceRight)
                )
            }
        }
        if (forceRight) {
            val runs = if (pageField) {
                val styleRun = built.runs.firstOrNull { it.text.isNotBlank() }
                    ?: built.runs.firstOrNull()
                    ?: DocxRun(text = line.text.trim())
                listOf(
                    styleRun.copy(
                        text = styleRun.text.ifBlank { line.text.trim() },
                        fieldCode = " PAGE "
                    )
                )
            } else {
                built.runs
            }
            return applyEmbeddedPageNumberField(
                built.copy(
                    runs = runs,
                    alignment = DocxAlignment.RIGHT,
                    spaceBeforeTwips = 0,
                    spaceAfterTwips = 0,
                    indentLeftTwips = 0,
                    firstLineIndentTwips = 0,
                    lineSpacingTwips = lineHeightTwips,
                    lineSpacingRule = DocxLineRule.EXACT,
                    tabStopsTwips = emptyList(),
                    keepNext = false,
                    keepLines = false
                )
            )
        }
        val indentTwips = ((line.leftPt - bodyLeftPt) * 20f).roundToInt()
        val indent = if (indentTwips >= 20) indentTwips.coerceIn(0, 3600) else 0
        val tabShift = if (built.tabStopsTwips.isNotEmpty()) {
            ((line.leftPt - bodyLeftPt) * 20f).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        val adjustedTabs = built.tabStopsTwips
            .map { (it + tabShift).coerceAtMost(31680) }
            .filter { it > 0 }
            .distinct()
            .sorted()
        val alignment = if (adjustedTabs.isNotEmpty()) {
            DocxAlignment.LEFT
        } else {
            built.alignment
        }
        return applyEmbeddedPageNumberField(
            built.copy(
                alignment = alignment,
                spaceBeforeTwips = 0,
                spaceAfterTwips = 0,
                indentLeftTwips = indent,
                firstLineIndentTwips = 0,
                lineSpacingTwips = lineHeightTwips,
                lineSpacingRule = DocxLineRule.EXACT,
                tabStopsTwips = adjustedTabs,
                keepNext = false,
                keepLines = false
            )
        )
    }

    private fun buildDirectFurnitureParagraph(
        line: FurnitureLine,
        bodyLeftPt: Float,
        lineHeightTwips: Int,
        forceRight: Boolean
    ): DocxParagraph {
        val segments = splitFurnitureLineSegments(line)
        val runs = ArrayList<DocxRun>()
        val tabStops = ArrayList<Int>()
        var firstSegment = true
        for (segment in segments) {
            val segmentWords = segment.words.sortedBy { it.leftPt }
            val firstStyle = segmentWords.firstOrNull()?.run ?: DocxRun(text = "")
            if (!firstSegment) {
                runs.add(firstStyle.copy(text = "\t"))
                val stopTwips = ((segment.leftPt - bodyLeftPt) * 20f)
                    .roundToInt()
                    .coerceIn(1, 31680)
                tabStops.add(stopTwips)
            }
            var hasWord = false
            for (word in segmentWords) {
                val raw = word.run.text
                if (raw.isEmpty()) continue
                if (hasWord) {
                    val previousText = runs.lastOrNull()?.text ?: ""
                    val previousEndsSpace = previousText.lastOrNull()?.isWhitespace() == true
                    val rawStartsSpace = raw.firstOrNull()?.isWhitespace() == true
                    if (previousText.isNotEmpty() && !previousEndsSpace && !rawStartsSpace) {
                        runs.add(word.run.copy(text = " "))
                    }
                }
                runs.add(word.run.copy(text = raw))
                hasWord = true
            }
            firstSegment = false
        }
        val indentTwips = ((line.leftPt - bodyLeftPt) * 20f).roundToInt()
        val indent = if (indentTwips >= 20) indentTwips.coerceIn(0, 3600) else 0
        val adjustedTabs = tabStops
            .filter { it > 0 }
            .distinct()
            .sorted()
        val alignment = when {
            forceRight -> DocxAlignment.RIGHT
            else -> DocxAlignment.LEFT
        }
        return DocxParagraph(
            runs = runs,
            alignment = alignment,
            spaceBeforeTwips = 0,
            spaceAfterTwips = 0,
            indentLeftTwips = indent,
            firstLineIndentTwips = 0,
            lineSpacingTwips = lineHeightTwips,
            lineSpacingRule = DocxLineRule.EXACT,
            keepNext = false,
            keepLines = false,
            tabStopsTwips = adjustedTabs
        )
    }

    private fun applyEmbeddedPageNumberField(
        paragraph: DocxParagraph
    ): DocxParagraph {
        val runs = paragraph.runs
        if (runs.isEmpty()) return paragraph
        val fullText = runs.joinToString("") { it.text }
        val token = PdfFurniture.findPageNumberToken(fullText) ?: return paragraph
        val start = token.start
        val end = token.end
        if (start < 0 || end <= start || end > fullText.length) return paragraph
        val result = ArrayList<DocxRun>(runs.size + 2)
        var offset = 0
        var fieldInserted = false
        for (run in runs) {
            val runStart = offset
            val runEnd = offset + run.text.length
            offset = runEnd
            if (run.text.isEmpty()) {
                result.add(run)
                continue
            }
            if (runEnd <= start || runStart >= end) {
                result.add(run)
                continue
            }
            if (runStart < start) {
                val prefixLen = (start - runStart).coerceAtMost(run.text.length)
                if (prefixLen > 0) {
                    result.add(run.copy(text = run.text.substring(0, prefixLen)))
                }
            }
            if (!fieldInserted) {
                result.add(
                    run.copy(
                        text = token.token,
                        fieldCode = " PAGE "
                    )
                )
                fieldInserted = true
            }
            if (runEnd > end) {
                val suffixStart = (end - runStart)
                    .coerceAtLeast(0)
                    .coerceAtMost(run.text.length)
                if (suffixStart < run.text.length) {
                    result.add(run.copy(text = run.text.substring(suffixStart)))
                }
            }
        }
        if (!fieldInserted) return paragraph
        return paragraph.copy(runs = result)
    }

    private fun fallbackFurnitureParagraph(line: FurnitureLine): DocxParagraph {
        val runs = line.words.map { it.run }
        return DocxParagraph(runs = runs)
    }

    private fun convertPageNumberToField(
        blocks: List<DocxBlock>,
        occurrence: FurnitureLine?
    ): List<DocxBlock> {
        if (occurrence == null) return blocks
        if (!PAGE_NUMBER_TOKEN_REGEX.matches(occurrence.text.trim())) return blocks
        val target = occurrence.normalized
        if (target.isEmpty()) return blocks
        var matchIndex = -1
        for (index in blocks.indices.reversed()) {
            val paragraph = (blocks[index] as? DocxBlock.Paragraph)?.paragraph ?: continue
            val text = paragraph.runs.joinToString("") { it.text }
            if (normalizeFurnitureText(text) == target) {
                matchIndex = index
                break
            }
        }
        if (matchIndex < 0) return blocks
        val paragraph = (blocks[matchIndex] as? DocxBlock.Paragraph)?.paragraph ?: return blocks
        val styleRun = paragraph.runs.firstOrNull { it.text.isNotBlank() }
            ?: paragraph.runs.firstOrNull()
            ?: return blocks
        val mergedText = paragraph.runs.joinToString("") { it.text }.trim()
        val fieldRun = styleRun.copy(
            text = mergedText,
            fieldCode = " PAGE "
        )
        val updated = paragraph.copy(runs = listOf(fieldRun))
        val result = ArrayList<DocxBlock>(blocks.size)
        result.addAll(blocks)
        result[matchIndex] = DocxBlock.Paragraph(updated)
        return result
    }

    private data class DecorativeCluster(
        val representative: PdfFigureRegion,
        val pages: MutableSet<Int>
    )

    private fun sameDecorationRect(first: RectF, second: RectF): Boolean {
        return abs(first.left - second.left) <= FURNITURE_IMAGE_CLUSTER_TOLERANCE_PT &&
            abs(first.top - second.top) <= FURNITURE_IMAGE_CLUSTER_TOLERANCE_PT &&
            abs(first.right - second.right) <= FURNITURE_IMAGE_CLUSTER_TOLERANCE_PT &&
            abs(first.bottom - second.bottom) <= FURNITURE_IMAGE_CLUSTER_TOLERANCE_PT
    }

    private fun includedDecorationClusters(
        range: IntRange,
        pageDecoratives: List<List<PdfFigureRegion>>
    ): List<DecorativeCluster> {
        val pageCount = range.count()
        val clusters = ArrayList<DecorativeCluster>()
        for (pageIndex in range) {
            val regions = pageDecoratives.getOrNull(pageIndex).orEmpty()
            for (region in regions) {
                val match = clusters.firstOrNull { cluster ->
                    sameDecorationRect(region.rect, cluster.representative.rect)
                }
                if (match != null) {
                    match.pages.add(pageIndex)
                } else {
                    clusters.add(DecorativeCluster(region, mutableSetOf(pageIndex)))
                }
            }
        }
        return clusters
            .filter { it.pages.size * 2 > pageCount || pageCount == 1 }
            .sortedWith(
                compareBy<DecorativeCluster> { it.representative.rect.top }
                    .thenBy { it.representative.rect.left }
            )
    }

    private fun decorationRepeatsOutsidePage(
        region: PdfFigureRegion,
        pageIndex: Int,
        pageDecoratives: List<List<PdfFigureRegion>>
    ): Boolean {
        for (otherIndex in pageDecoratives.indices) {
            if (otherIndex == pageIndex) continue
            if (pageDecoratives[otherIndex].any { other ->
                    sameDecorationRect(region.rect, other.rect)
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun sectionWillEmitHeader(
        range: IntRange,
        pages: List<DocxPage>,
        pageDecoratives: List<List<PdfFigureRegion>>,
        furniture: FurnitureDetection
    ): Boolean {
        val pageCount = range.count()
        val headerOccurrences = range.count { index ->
            furniture.pages.getOrNull(index)?.header != null
        }
        if (headerOccurrences > 0 &&
            (pageCount == 1 || headerOccurrences * 2 >= pageCount)
        ) {
            return true
        }
        val setup = pages[range.first].pageSetup ?: return false
        val heightPt = setup.pageHeightTwips / TWIPS_PER_POINT.toFloat()
        return includedDecorationClusters(range, pageDecoratives).any { cluster ->
            val rect = cluster.representative.rect
            val centerY = (rect.top + rect.bottom) * 0.5f
            centerY < heightPt * FURNITURE_FOOTER_BAND_FRACTION
        }
    }

    private fun assignSectionFurniture(
        pages: List<DocxPage>,
        pageDecoratives: List<List<PdfFigureRegion>>,
        furniture: FurnitureDetection
    ): List<DocxPage> {
        if (pages.isEmpty()) return pages
        val groups = ArrayList<IntRange>()
        var start = 0
        for (index in 1 until pages.size) {
            if (pages[index].pageSetup != pages[index - 1].pageSetup) {
                groups.add(start until index)
                start = index
            }
        }
        groups.add(start until pages.size)

        val result = pages.toMutableList()
        var previousNumberingIndex: Int? = null
        var previousNumberingValue: Int? = null
        for ((groupIndex, range) in groups.withIndex()) {
            val setup = pages[range.first].pageSetup ?: continue
            val widthPt = setup.pageWidthTwips / TWIPS_PER_POINT.toFloat()
            val heightPt = setup.pageHeightTwips / TWIPS_PER_POINT.toFloat()
            val bodyLeftPt = setup.margins.leftTwips / TWIPS_PER_POINT.toFloat()
            val topMarginPt = setup.margins.topTwips / TWIPS_PER_POINT.toFloat()
            val pageCount = range.count()

            val headerOccurrences = range.mapNotNull { index ->
                furniture.pages.getOrNull(index)?.header?.let { index to it }
            }
            val footerTextOccurrences = range.mapNotNull { index ->
                furniture.pages.getOrNull(index)?.footerText?.let { index to it }
            }
            val pageNumberOccurrences = range.mapNotNull { index ->
                furniture.pages.getOrNull(index)?.pageNumber?.let { index to it }
            }

            var headerParagraphs = emptyList<DocxParagraph>()
            var headerDistanceTwips = 708
            var headerIncluded = false
            val headerOccurrence = headerOccurrences.firstOrNull()
            if (headerOccurrence != null &&
                (pageCount == 1 || headerOccurrences.size * 2 >= pageCount)
            ) {
                val line = headerOccurrence.second
                val paragraph = buildFurnitureParagraph(
                    line,
                    widthPt,
                    heightPt,
                    bodyLeftPt,
                    forceRight = false,
                    pageField = false
                )
                headerParagraphs = listOf(paragraph)
                headerIncluded = true
                val ascent = FURNITURE_ASCENT_FACTOR * furnitureFontSize(line)
                headerDistanceTwips = ((line.baselineY - ascent) * TWIPS_PER_POINT.toFloat())
                    .roundToInt()
                    .coerceAtLeast(0)
            }

            val includePageNumber = pageNumberOccurrences.isNotEmpty() &&
                (pageCount == 1 || pageNumberOccurrences.size * 2 >= pageCount)
            val includeFooterText = footerTextOccurrences.isNotEmpty() &&
                (pageCount == 1 || footerTextOccurrences.size * 2 >= pageCount)
            val footerTextOccurrence = if (includeFooterText) {
                footerTextOccurrences.first().second
            } else {
                null
            }
            val footerParagraphs = ArrayList<DocxParagraph>()
            var footerLastLine: FurnitureLine? = null
            if (footerTextOccurrence != null) {
                footerParagraphs.add(
                    buildFurnitureParagraph(
                        footerTextOccurrence,
                        widthPt,
                        heightPt,
                        bodyLeftPt,
                        forceRight = false,
                        pageField = false
                    )
                )
                footerLastLine = footerTextOccurrence
            }
            var footerDistanceTwips = 708
            if (footerLastLine != null && footerParagraphs.isNotEmpty()) {
                val lastLine = footerLastLine
                val lastParagraph = footerParagraphs.last()
                val lastAscent = FURNITURE_ASCENT_FACTOR * furnitureFontSize(lastLine)
                val lastTopPt = lastLine.baselineY - lastAscent
                val lastBottomPt = lastTopPt + lastParagraph.lineSpacingTwips / TWIPS_PER_POINT.toFloat()
                footerDistanceTwips = (
                    heightPt * TWIPS_PER_POINT.toFloat() -
                        lastBottomPt * TWIPS_PER_POINT.toFloat()
                    ).roundToInt().coerceAtLeast(0)
            }

            val numberingByPage = LinkedHashMap<Int, Int>()
            if (includePageNumber) {
                for ((index, line) in pageNumberOccurrences) {
                    val value = line.text.trim().toIntOrNull() ?: continue
                    numberingByPage.putIfAbsent(index, value)
                }
            }
            if (includeFooterText) {
                for ((index, line) in footerTextOccurrences) {
                    val value = furnitureLinePageNumberValue(line) ?: continue
                    numberingByPage.putIfAbsent(index, value)
                }
            }
            if (headerIncluded) {
                for ((index, line) in headerOccurrences) {
                    val value = furnitureLinePageNumberValue(line) ?: continue
                    numberingByPage.putIfAbsent(index, value)
                }
            }
            var pageNumberStart: Int? = null
            if (numberingByPage.isNotEmpty()) {
                val ordered = numberingByPage.toSortedMap()
                val firstIndex = ordered.firstKey()
                val firstValue = ordered[firstIndex] ?: 0
                val lastIndex = ordered.lastKey()
                val lastValue = ordered[lastIndex] ?: 0
                val prevIndex = previousNumberingIndex
                val prevValue = previousNumberingValue
                val expected = if (prevIndex != null && prevValue != null) {
                    prevValue + (firstIndex - prevIndex)
                } else {
                    null
                }
                if (expected == null || firstValue != expected) {
                    val localStart = firstValue - (firstIndex - range.first)
                    pageNumberStart = localStart.coerceAtLeast(1)
                }
                previousNumberingIndex = lastIndex
                previousNumberingValue = lastValue
            }

            val includedClusters = includedDecorationClusters(range, pageDecoratives)
            val nextRange = groups.getOrNull(groupIndex + 1)
            val nextSectionDefinesHeader = nextRange != null &&
                sectionWillEmitHeader(nextRange, pages, pageDecoratives, furniture)
            val headerImages = ArrayList<DocxImage>()
            val firstHeaderImages = ArrayList<DocxImage>()
            val footerImages = ArrayList<DocxImage>()
            for (cluster in includedClusters) {
                val region = cluster.representative
                val centerY = (region.rect.top + region.rect.bottom) * 0.5f
                val inFooterBand = centerY >= heightPt * FURNITURE_FOOTER_BAND_FRACTION
                val firstPageOnlyHeader = !inFooterBand &&
                    PdfFurniture.shouldUseFirstPageHeaderForDecoration(
                        startsOnFirstPage = range.first == 0,
                        firstSectionPageCount = pageCount,
                        documentPageCount = pages.size,
                        nextSectionDefinesHeader = nextSectionDefinesHeader,
                        repeatsOnOtherPages = decorationRepeatsOutsidePage(
                            region,
                            range.first,
                            pageDecoratives
                        ),
                        decorationBottomPt = region.rect.bottom,
                        topMarginPt = topMarginPt
                    )
                val image = anchoredBlockForRegion(region, fullSourceRect = true).image
                if (firstPageOnlyHeader) {
                    firstHeaderImages.add(image)
                } else if (inFooterBand) {
                    footerImages.add(image)
                } else {
                    headerImages.add(image)
                }
            }

            val header = if (headerParagraphs.isEmpty() && headerImages.isEmpty()) {
                null
            } else {
                DocxHeaderFooter(
                    paragraphs = headerParagraphs,
                    images = headerImages,
                    distanceTwips = headerDistanceTwips
                )
            }
            val firstHeader = if (firstHeaderImages.isEmpty()) {
                null
            } else {
                DocxHeaderFooter(
                    paragraphs = emptyList(),
                    images = firstHeaderImages,
                    distanceTwips = headerDistanceTwips
                )
            }
            val footer = if (
                footerParagraphs.isEmpty() && footerImages.isEmpty() && pageNumberStart == null
            ) {
                null
            } else {
                DocxHeaderFooter(
                    paragraphs = footerParagraphs,
                    images = footerImages,
                    distanceTwips = footerDistanceTwips,
                    pageNumberStart = pageNumberStart
                )
            }
            for (pageIndex in range) {
                val retainedDecoratives = pageDecoratives.getOrNull(pageIndex).orEmpty()
                    .filterNot { region ->
                        includedClusters.any { cluster ->
                            cluster.pages.contains(pageIndex) &&
                                sameDecorationRect(region.rect, cluster.representative.rect)
                        }
                    }
                val retainedBlocks = if (retainedDecoratives.isEmpty()) {
                    emptyList()
                } else {
                    retainedDecoratives.map { region ->
                        anchoredBlockForRegion(region, fullSourceRect = true)
                    }
                }
                result[pageIndex] = result[pageIndex].copy(
                    blocks = result[pageIndex].blocks + retainedBlocks,
                    header = header,
                    footer = footer,
                    firstHeader = firstHeader
                )
            }
        }
        return result
    }

    private fun buildPageSetup(
        widthPt: Float,
        heightPt: Float,
        margins: DocxMargins
    ): DocxPageSetup {
        return DocxPageSetup(
            pageWidthTwips = (widthPt * TWIPS_PER_POINT.toFloat()).roundToInt().coerceAtLeast(1),
            pageHeightTwips = (heightPt * TWIPS_PER_POINT.toFloat()).roundToInt().coerceAtLeast(1),
            landscape = widthPt > heightPt,
            margins = margins
        )
    }

    private fun contentBounds(words: List<PdfWord>): ContentBounds? {
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var found = false
        for (word in words) {
            if (word.run.text.isBlank()) continue
            val wLeft = word.leftPt
            val wRight = word.rightPt
            val wTop = word.topY
            val wBottom = word.bottomY
            if (!wLeft.isFinite() || !wRight.isFinite() ||
                !wTop.isFinite() || !wBottom.isFinite()
            ) {
                continue
            }
            found = true
            if (wLeft < left) left = wLeft
            if (wRight > right) right = wRight
            if (wTop < top) top = wTop
            if (wBottom > bottom) bottom = wBottom
        }
        if (!found) return null
        return ContentBounds(left, right, top, bottom)
    }

    /**
     * Calibrate the raw top margin from the topmost non-footer baseline using
     * the exact-line offset Word applies to the first line: the baseline sits
     * 0.8 * (fontSize * 1.107) below the text frame's top edge.
     */
    private fun calibratedTopMarginPt(
        words: List<PdfWord>,
        pageHeightPt: Float,
        fallbackTopPt: Float,
        exclusionRects: List<PdfRectBox> = emptyList()
    ): Float {
        if (!pageHeightPt.isFinite() || pageHeightPt <= 0f) return fallbackTopPt
        val footerCutoff = pageHeightPt - PER_PAGE_FOOTER_BAND_PT
        var minBaseline = Float.POSITIVE_INFINITY
        var found = false
        for (word in words) {
            if (word.run.text.isBlank()) continue
            val baseline = word.baselineY
            if (!baseline.isFinite()) continue
            val wTop = word.topY
            if (wTop.isFinite() && wTop >= footerCutoff) continue
            if (isWordInsideAnyRect(word, exclusionRects)) continue
            if (baseline < minBaseline) minBaseline = baseline
            found = true
        }
        if (!found || !minBaseline.isFinite()) return fallbackTopPt
        var font = 0f
        for (word in words) {
            if (word.run.text.isBlank()) continue
            val baseline = word.baselineY
            if (!baseline.isFinite()) continue
            val wTop = word.topY
            if (wTop.isFinite() && wTop >= footerCutoff) continue
            if (isWordInsideAnyRect(word, exclusionRects)) continue
            if (abs(baseline - minBaseline) > 1f) continue
            val size = word.fontSizePt
            if (size.isFinite() && size > font) font = size
        }
        if (!font.isFinite() || font <= 0f) return fallbackTopPt
        val rawTop = minBaseline - 0.8f * (font * 1.107f)
        return if (rawTop.isFinite()) rawTop else fallbackTopPt
    }

    private fun isWordInsideAnyRect(word: PdfWord, rects: List<PdfRectBox>): Boolean {
        if (rects.isEmpty()) return false
        val left = word.leftPt
        val right = word.rightPt
        val top = word.topY
        val bottom = word.bottomY
        if (!left.isFinite() || !right.isFinite() ||
            !top.isFinite() || !bottom.isFinite()
        ) {
            return false
        }
        val centerX = (left + right) / 2f
        val centerY = (top + bottom) / 2f
        for (rect in rects) {
            if (!rect.left.isFinite() || !rect.top.isFinite() ||
                !rect.right.isFinite() || !rect.bottom.isFinite()
            ) {
                continue
            }
            if (centerX >= rect.left - 1f && centerX <= rect.right + 1f &&
                centerY >= rect.top - 1f && centerY <= rect.bottom + 1f
            ) {
                return true
            }
        }
        return false
    }

    private fun horizontalContentBounds(
        words: List<PdfWord>,
        pageHeightPt: Float
    ): Pair<Float, Float>? {
        if (!pageHeightPt.isFinite() || pageHeightPt <= 0f) return null
        val footerCutoff = pageHeightPt - PER_PAGE_FOOTER_BAND_PT
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var found = false
        for (word in words) {
            if (word.run.text.isBlank()) continue
            val wLeft = word.leftPt
            val wRight = word.rightPt
            if (!wLeft.isFinite() || !wRight.isFinite()) continue
            val wTop = word.topY
            if (wTop.isFinite() && wTop >= footerCutoff) continue
            found = true
            if (wLeft < left) left = wLeft
            if (wRight > right) right = wRight
        }
        if (!found) return null
        return left to right
    }

    private fun medianPoints(
        values: List<Float>,
        minPt: Float,
        maxPt: Float
    ): Float {
        val upper = maxPt.coerceAtLeast(minPt)
        val defaultPt = DEFAULT_MARGIN_TWIPS.toFloat() / TWIPS_PER_POINT.toFloat()
        val sorted = values.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) {
            return defaultPt.coerceIn(minPt, upper)
        }
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2f
        }
        if (!median.isFinite()) {
            return defaultPt.coerceIn(minPt, upper)
        }
        return median.coerceIn(minPt, upper)
    }

    private fun minPoints(
        values: List<Float>,
        minPt: Float,
        maxPt: Float
    ): Float {
        val upper = maxPt.coerceAtLeast(minPt)
        val defaultPt = DEFAULT_MARGIN_TWIPS.toFloat() / TWIPS_PER_POINT.toFloat()
        val finite = values.filter { it.isFinite() }
        if (finite.isEmpty()) {
            return defaultPt.coerceIn(minPt, upper)
        }
        return finite.min().coerceIn(minPt, upper)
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
     * Figure and rule rects are already in display top-left points, matching
     * PDFTextStripper's xDirAdj/yDirAdj geometry on rotated pages.
     */
    private fun toPdfRectBox(rect: RectF): PdfRectBox? {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if (!left.isFinite() || !top.isFinite() ||
            !right.isFinite() || !bottom.isFinite()
        ) {
            return null
        }
        return PdfRectBox(left, top, right, bottom)
    }

    private fun anchorSparsePageFigures(
        blocks: List<DocxBlock>,
        figureRegions: List<PdfFigureRegion>
    ): List<DocxBlock> {
        if (figureRegions.isEmpty()) return blocks
        var textChars = 0
        for (block in blocks) {
            if (block !is DocxBlock.Paragraph) continue
            for (run in block.paragraph.runs) {
                for (ch in run.text) {
                    if (!ch.isWhitespace()) textChars++
                }
            }
        }
        val hasColumns = blocks.any { block ->
            (block is DocxBlock.ColumnsStart && block.columns.count > 1) ||
                block is DocxBlock.ColumnBreak ||
                block is DocxBlock.Table
        }
        if (hasColumns || textChars > SPARSE_PAGE_MAX_TEXT_CHARS) return blocks
        val kept = blocks.filterNot { it is DocxBlock.Image }
        val anchored = figureRegions.map { region ->
            anchoredBlockForRegion(region)
        }
        return kept + anchored
    }

    private fun anchoredBlockForRegion(
        region: PdfFigureRegion,
        fullSourceRect: Boolean = false
    ): DocxBlock.Image {
        val image = region.image
        if (fullSourceRect) {
            val rectWidth = region.rect.width()
            val rectHeight = region.rect.height()
            val widthEmu = if (rectWidth.isFinite() && rectWidth > 0f) {
                (rectWidth * EMU_PER_POINT.toFloat()).roundToLong().coerceAtLeast(1L)
            } else {
                image.widthEmu
            }
            val heightEmu = if (rectHeight.isFinite() && rectHeight > 0f) {
                (rectHeight * EMU_PER_POINT.toFloat()).roundToLong().coerceAtLeast(1L)
            } else {
                image.heightEmu
            }
            return DocxBlock.Image(
                image.copy(
                    widthEmu = widthEmu,
                    heightEmu = heightEmu,
                    anchorXTwips = (region.rect.left * TWIPS_PER_POINT).roundToInt(),
                    anchorYTwips = (region.rect.top * TWIPS_PER_POINT).roundToInt(),
                    keepNext = false,
                    spaceBeforeTwips = 0,
                    indentLeftTwips = null
                )
            )
        }
        val widthPt = image.widthEmu / 12700f
        val heightPt = image.heightEmu / 12700f
        val padX = (widthPt - region.rect.width()) / 2f
        val padY = (heightPt - region.rect.height()) / 2f
        val xTwips = ((region.rect.left - padX) * TWIPS_PER_POINT).roundToInt()
        val yTwips = ((region.rect.top - padY) * TWIPS_PER_POINT).roundToInt()
        return DocxBlock.Image(
            image.copy(
                anchorXTwips = xTwips,
                anchorYTwips = yTwips,
                keepNext = false,
                spaceBeforeTwips = 0,
                indentLeftTwips = null
            )
        )
    }

    private fun collectPageWords(
        document: PDDocument,
        pageNumber: Int,
        preferHorizontalSize: Boolean = false,
        splitScanColumnGutter: Boolean = false,
        scanPageWidthPt: Float = 0f
    ): List<PdfWord> {
        val collector = WordCollector()
        collector.preferHorizontalSize = preferHorizontalSize
        collector.splitScanColumnGutter = splitScanColumnGutter
        collector.scanPageWidthPt = scanPageWidthPt
        collector.sortByPosition = true
        collector.startPage = pageNumber
        collector.endPage = pageNumber
        try {
            collector.getText(document)
        } catch (e: Exception) {
            // Keep whatever words were collected before the failure.
        }
        return collector.words
    }

    private fun countNonWhitespaceChars(words: List<PdfWord>): Int {
        var count = 0
        for (word in words) {
            for (ch in word.run.text) {
                if (!ch.isWhitespace()) count++
            }
        }
        return count
    }

    private fun normalizeScanOcrBlocks(blocks: List<DocxBlock>): List<DocxBlock> {
        var changed = false

        fun normalizeParagraph(paragraph: DocxParagraph): DocxParagraph {
            val maxSize = paragraph.runs.mapNotNull { it.sizePt }
                .filter { it.isFinite() && it > 0f }
                .maxOrNull() ?: return paragraph
            val floor = kotlin.math.ceil(
                maxSize * SCAN_OCR_MIN_LINE_PITCH_FACTOR * 20f
            ).toInt().coerceAtLeast(1)
            val cap = (maxSize * SCAN_OCR_LINE_PITCH_CAP_FACTOR * 20f)
                .roundToInt().coerceAtLeast(floor)
            val existingMark = paragraph.markRun
            val markSource = paragraph.runs.firstOrNull { run ->
                run.sizePt != null && !run.fontFamily.isNullOrBlank()
            } ?: paragraph.runs.firstOrNull { it.sizePt != null } ?: paragraph.runs.firstOrNull()
            val desiredMark = existingMark ?: markSource?.copy(
                text = "",
                charSpacingTwips = 0,
                vertAlign = null,
                positionHalfPoints = null
            )
            val exactLine = paragraph.lineSpacingRule == DocxLineRule.EXACT &&
                paragraph.lineSpacingTwips > 0
            val newLine = if (exactLine) {
                paragraph.lineSpacingTwips.coerceIn(floor, cap)
            } else {
                paragraph.lineSpacingTwips
            }
            val lineChanged = newLine != paragraph.lineSpacingTwips
            if (!lineChanged && desiredMark === existingMark) return paragraph
            changed = true
            return paragraph.copy(
                lineSpacingTwips = newLine,
                markRun = desiredMark
            )
        }

        fun normalizeList(list: List<DocxBlock>): List<DocxBlock> {
            var listChanged = false
            val result = ArrayList<DocxBlock>(list.size)
            for (block in list) {
                val updated = when (block) {
                    is DocxBlock.Paragraph -> {
                        val paragraph = normalizeParagraph(block.paragraph)
                        if (paragraph !== block.paragraph) {
                            listChanged = true
                            DocxBlock.Paragraph(paragraph)
                        } else {
                            block
                        }
                    }
                    is DocxBlock.Table -> {
                        var tableChanged = false
                        val newRows = block.rows.map { row ->
                            var rowChanged = false
                            val newCells = row.cells.map { cell ->
                                val newCellBlocks = normalizeList(cell.blocks)
                                if (newCellBlocks !== cell.blocks) {
                                    rowChanged = true
                                    cell.copy(blocks = newCellBlocks)
                                } else {
                                    cell
                                }
                            }
                            if (rowChanged) {
                                tableChanged = true
                                row.copy(cells = newCells)
                            } else {
                                row
                            }
                        }
                        if (tableChanged) {
                            listChanged = true
                            block.copy(rows = newRows)
                        } else {
                            block
                        }
                    }
                    else -> block
                }
                result.add(updated)
            }
            return if (listChanged) result else list
        }

        val normalized = normalizeList(blocks)
        return if (changed) normalized else blocks
    }

    /**
     * Single-row column tables with tall OCR cells break unpredictably in
     * Google Docs and can jump whole rows in LibreOffice. Flatten each row to
     * one tabbed paragraph per source line so ordinary paragraph pagination
     * keeps every scanned page on a single page.
     */
    private fun flattenScanOcrTables(blocks: List<DocxBlock>): List<DocxBlock> {
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            val grid = block.columnWidthsTwips
            if (block.rows.size != 1 || grid.size != 3 ||
                grid[0] != grid[2] || grid[1] <= 0
            ) {
                result.add(block)
                continue
            }
            val cells = block.rows[0].cells
            if (cells.size != 3) {
                result.add(block)
                continue
            }
            val middleBlank = cells[1].blocks.isEmpty() || cells[1].blocks.all { cellBlock ->
                cellBlock is DocxBlock.Paragraph &&
                    cellBlock.paragraph.runs.all { it.text.isBlank() }
            }
            if (!middleBlank) {
                result.add(block)
                continue
            }
            val leftLines = scanOcrCellLines(cells[0])
            val rightLines = scanOcrCellLines(cells[2])
            val lineCount = maxOf(leftLines.size, rightLines.size)
            if (lineCount == 0) {
                result.add(block)
                continue
            }
            val tabStop = grid[0] + grid[1]
            for (index in 0 until lineCount) {
                val left = leftLines.getOrNull(index)
                val right = rightLines.getOrNull(index)
                val styleSource = left?.first?.firstOrNull { run ->
                    run.sizePt != null && !run.fontFamily.isNullOrBlank()
                } ?: right?.first?.firstOrNull { run ->
                    run.sizePt != null && !run.fontFamily.isNullOrBlank()
                } ?: left?.first?.firstOrNull { it.sizePt != null }
                    ?: right?.first?.firstOrNull { it.sizePt != null }
                val runs = ArrayList<DocxRun>()
                if (left != null) runs.addAll(left.first)
                val tabRun = styleSource?.copy(
                    text = "\t",
                    charSpacingTwips = 0,
                    vertAlign = null,
                    positionHalfPoints = null
                ) ?: DocxRun(
                    text = "\t",
                    sizePt = 6f,
                    fontFamily = "Courier New"
                )
                runs.add(tabRun)
                if (right != null) runs.addAll(right.first)
                val spacing = (maxOf(left?.second ?: 0, right?.second ?: 0)
                    .takeIf { it > 0 }
                    ?: scanOcrDefaultLinePitchTwips(runs))
                    .coerceAtLeast(scanOcrMinLinePitchTwips(runs))
                val markRun = styleSource?.copy(
                    text = "",
                    charSpacingTwips = 0,
                    vertAlign = null,
                    positionHalfPoints = null
                )
                result.add(
                    DocxBlock.Paragraph(
                        DocxParagraph(
                            runs = runs,
                            lineSpacingTwips = spacing,
                            lineSpacingRule = DocxLineRule.EXACT,
                            tabStopsTwips = listOf(tabStop),
                            markRun = markRun
                        )
                    )
                )
            }
            changed = true
        }
        return if (changed) result else blocks
    }

    private fun scanOcrCellLines(
        cell: DocxTableCell
    ): List<Pair<List<DocxRun>, Int>> {
        val lines = ArrayList<Pair<List<DocxRun>, Int>>()
        for (block in cell.blocks) {
            val paragraph = (block as? DocxBlock.Paragraph)?.paragraph ?: continue
            val spacing = paragraph.lineSpacingTwips
            val current = ArrayList<DocxRun>()
            var hasContent = false

            fun flush() {
                lines.add(current.toList() to spacing)
                current.clear()
                hasContent = false
            }

            for (run in paragraph.runs) {
                val text = run.text
                if (text.isEmpty()) continue
                var start = 0
                for (index in text.indices) {
                    if (text[index] != '\n') continue
                    if (index > start) {
                        current.add(run.copy(text = text.substring(start, index)))
                        hasContent = true
                    }
                    flush()
                    start = index + 1
                }
                if (start < text.length) {
                    current.add(run.copy(text = text.substring(start)))
                    hasContent = true
                }
            }
            if (hasContent || current.isNotEmpty()) flush()
        }
        return lines
    }

    private fun scanOcrDefaultLinePitchTwips(runs: List<DocxRun>): Int {
        val maxSize = runs.mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull() ?: 6f
        return (maxSize * SCAN_OCR_LINE_PITCH_CAP_FACTOR * 20f)
            .roundToInt().coerceAtLeast(1)
    }

    private fun scanOcrMinLinePitchTwips(runs: List<DocxRun>): Int {
        val maxSize = runs.mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull() ?: 6f
        return kotlin.math.ceil(
            maxSize * SCAN_OCR_MIN_LINE_PITCH_FACTOR * 20f
        ).toInt().coerceAtLeast(1)
    }

    /**
     * OCR text layers often use wildly different per-word horizontal scales
     * (each word is squeezed to match the scanned glyph box). Normalize scan
     * words to a common point size while preserving each word's measured
     * advance through character spacing, and ignore patent-style gutter line
     * numbers so two-column rows partition cleanly.
     */
    private fun prepareScanOcrWords(
        words: List<PdfWord>,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<PdfWord> {
        if (words.isEmpty()) return words
        val withoutLineNumbers = dropScanGutterLineNumbers(
            words,
            pageWidthPt,
            pageHeightPt
        )
        val sizes = ArrayList<Float>(withoutLineNumbers.size)
        for (word in withoutLineNumbers) {
            val size = word.run.sizePt
            if (size != null && size.isFinite() && size > 0f) sizes.add(size)
        }
        if (sizes.isEmpty()) return withoutLineNumbers
        sizes.sort()
        val mid = sizes.size / 2
        val median = if (sizes.size % 2 == 1) {
            sizes[mid]
        } else {
            (sizes[mid - 1] + sizes[mid]) / 2f
        }
        if (!median.isFinite() || median <= 0f) return withoutLineNumbers
        val scaledMedian = (median * SCAN_OCR_FONT_SCALE).coerceIn(4f, 96f)
        val canonical = PdfFontStyle.roundHalfPointSize(scaledMedian)
        if (!canonical.isFinite() || canonical <= 0f) return withoutLineNumbers
        val baseAdvance = canonical * 0.6f
        val result = ArrayList<PdfWord>(withoutLineNumbers.size)
        for (word in withoutLineNumbers) {
            val text = word.run.text
            val width = word.rightPt - word.leftPt
            val chars = text.length
            val spacing = if (chars > 0 && width.isFinite() && width > 0f) {
                val avgAdvance = (width / chars) * SCAN_OCR_WIDTH_SCALE
                if (avgAdvance.isFinite() && avgAdvance > 0f) {
                    ((avgAdvance - baseAdvance) * 20f).roundToInt()
                        .coerceIn(-200, 100)
                } else {
                    0
                }
            } else {
                0
            }
            result.add(
                word.copy(
                    run = word.run.copy(
                        sizePt = canonical,
                        charSpacingTwips = spacing
                    ),
                    fontSizePt = canonical
                )
            )
        }
        return result
    }

    private fun dropScanGutterLineNumbers(
        words: List<PdfWord>,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<PdfWord> {
        if (!pageWidthPt.isFinite() || pageWidthPt <= 0f ||
            !pageHeightPt.isFinite() || pageHeightPt <= 0f
        ) {
            return words
        }
        val candidates = ArrayList<PdfWord>()
        for (word in words) {
            val text = word.run.text.trim()
            if (!SCAN_OCR_LINE_NUMBER_REGEX.matches(text)) continue
            val centerX = (word.leftPt + word.rightPt) * 0.5f
            if (!centerX.isFinite()) continue
            if (centerX < pageWidthPt * SCAN_OCR_LINE_NUMBER_CENTER_MIN_FRACTION ||
                centerX > pageWidthPt * SCAN_OCR_LINE_NUMBER_CENTER_MAX_FRACTION
            ) {
                continue
            }
            if (word.baselineY < pageHeightPt * 0.10f ||
                word.baselineY > pageHeightPt * 0.95f
            ) {
                continue
            }
            candidates.add(word)
        }
        if (candidates.size < SCAN_OCR_LINE_NUMBER_MIN_COUNT) return words
        val centers = candidates.map { (it.leftPt + it.rightPt) * 0.5f }.sorted()
        val medianCenter = centers[centers.size / 2]
        val clustered = candidates.filter { word ->
            val centerX = (word.leftPt + word.rightPt) * 0.5f
            abs(centerX - medianCenter) <= SCAN_OCR_LINE_NUMBER_CLUSTER_PT
        }
        if (clustered.size < SCAN_OCR_LINE_NUMBER_MIN_COUNT) return words
        val stepFive = clustered.count { word ->
            val value = word.run.text.trim().toIntOrNull()
            value != null && value % 5 == 0
        }
        if (stepFive.toFloat() / clustered.size < SCAN_OCR_LINE_NUMBER_STEP_FIVE_RATIO) {
            return words
        }
        val drop = clustered.toHashSet()
        return words.filterNot { it in drop }
    }

    private fun extractBlocks(
        words: List<PdfWord>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        figures: List<PdfFigureBox>,
        rules: List<PdfRuleBox> = emptyList(),
        exclusionRects: List<PdfRectBox> = emptyList(),
        allowColumns: Boolean = true,
        collapseSideBySideFigures: Boolean = false
    ): List<DocxBlock> {
        return PdfPageLayout.buildBlocks(
            words,
            figures,
            pageWidthPt,
            pageHeightPt,
            rules,
            preserveColumns = true,
            exclusionRects = exclusionRects,
            allowColumns = allowColumns,
            collapseSideBySideFigures = collapseSideBySideFigures
        )
    }

    private fun shouldAnchorOverflowSideFigure(
        rect: PdfRectBox,
        pageWidthPt: Float,
        pageHeightPt: Float,
        words: List<PdfWord>
    ): Boolean {
        val width = rect.right - rect.left
        val height = rect.bottom - rect.top
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            return false
        }
        if (width < 0.20f * pageWidthPt || height < 0.03f * pageHeightPt) {
            return false
        }
        return hasSideBySideWords(rect, words)
    }

    private fun shouldAnchorPortraitFigure(
        rect: PdfRectBox,
        pageWidthPt: Float,
        pageHeightPt: Float,
        words: List<PdfWord>
    ): Boolean {
        val width = rect.right - rect.left
        val height = rect.bottom - rect.top
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            return false
        }
        val large = height >= ANCHOR_MIN_HEIGHT_FRACTION * pageHeightPt &&
            (height >= ANCHOR_LARGE_HEIGHT_FRACTION * pageHeightPt ||
                width >= ANCHOR_LARGE_WIDTH_FRACTION * pageWidthPt)
        if (!large) return false
        if (hasSideBySideWords(rect, words)) return true
        return width >= ANCHOR_WIDE_BOTTOM_WIDTH_FRACTION * pageWidthPt &&
            rect.top >= ANCHOR_WIDE_BOTTOM_TOP_FRACTION * pageHeightPt
    }

    private fun hasSideBySideWords(
        rect: PdfRectBox,
        words: List<PdfWord>
    ): Boolean {
        var sideWords = 0
        for (word in words) {
            val overlapTop = maxOf(word.topY, rect.top)
            val overlapBottom = minOf(word.bottomY, rect.bottom)
            if (overlapBottom - overlapTop < ANCHOR_SIDE_MIN_OVERLAP_PT) continue
            if (word.rightPt <= rect.left + ANCHOR_SIDE_EDGE_TOLERANCE_PT ||
                word.leftPt >= rect.right - ANCHOR_SIDE_EDGE_TOLERANCE_PT
            ) {
                sideWords++
                if (sideWords >= ANCHOR_SIDE_MIN_WORDS) return true
            }
        }
        return false
    }

    private fun isPureColumnTablePage(blocks: List<DocxBlock>): Boolean {
        if (blocks.size != 1) return false
        val table = blocks[0] as? DocxBlock.Table ?: return false
        val grid = table.columnWidthsTwips
        return table.rows.size == 1 && grid.size == 3 &&
            grid[0] == grid[2] && grid[1] > 0
    }

    private fun hasOversizedColumnTableRow(
        blocks: List<DocxBlock>,
        usableHeightTwips: Int,
        contentWidthTwips: Int,
        widensColumns: Boolean
    ): Boolean {
        for (block in blocks) {
            if (block !is DocxBlock.Table) continue
            val grid = block.columnWidthsTwips
            if (block.rows.size != 1 || grid.size != 3 || grid[0] != grid[2] || grid[1] <= 0) {
                continue
            }
            val candidateTable = if (widensColumns) widenColumnTable(block) else block
            val tableHeight = PageHeightFitter.estimateBlocksHeightTwips(
                listOf(candidateTable),
                contentWidthTwips
            )
            if (tableHeight > usableHeightTwips) return true
        }
        return false
    }

    /**
     * PDFBox's PDFTextStripper invokes writeString() once per word. Collect each
     * word as a [PdfWord] with its own geometry so [PdfPageLayout] can drop
     * figure labels before grouping words into lines and columns.
     */
    private class WordCollector : PDFTextStripper() {
        private data class ClipRect(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float
        )

        val words = mutableListOf<PdfWord>()

        var preferHorizontalSize = false
        var splitScanColumnGutter = false
        var scanPageWidthPt = 0f

        private var lastRight: Float? = null
        private var lastBaseline: Float? = null
        private val formClips = ArrayList<ClipRect?>()
        private var pageRotation = 0
        private var cropLowerLeftX = 0f
        private var cropLowerLeftY = 0f
        private var cropHeight = 0f

        override fun processPage(page: PDPage) {
            try {
                pageRotation = ((page.rotation % 360) + 360) % 360
                val box = page.cropBox
                if (box != null) {
                    cropLowerLeftX = box.lowerLeftX
                    cropLowerLeftY = box.lowerLeftY
                    cropHeight = box.height
                }
            } catch (e: Exception) {
                pageRotation = 0
            }
            formClips.clear()
            try {
                super.processPage(page)
            } finally {
                formClips.clear()
            }
        }

        override fun showForm(form: PDFormXObject) {
            formClips.add(computeFormClip(form))
            try {
                super.showForm(form)
            } finally {
                formClips.removeAt(formClips.lastIndex)
            }
        }

        override fun showTransparencyGroup(form: PDTransparencyGroup) {
            formClips.add(computeFormClip(form))
            try {
                super.showTransparencyGroup(form)
            } finally {
                formClips.removeAt(formClips.lastIndex)
            }
        }

        private fun computeFormClip(form: PDFormXObject): ClipRect? {
            if (pageRotation != 0) return null
            val bbox = try {
                form.getBBox()
            } catch (e: Exception) {
                null
            } ?: return null
            val formMatrix = try {
                form.getMatrix()
            } catch (e: Exception) {
                null
            } ?: return null
            val ctm = try {
                getGraphicsState().getCurrentTransformationMatrix()
            } catch (e: Exception) {
                null
            } ?: return null
            val combined = try {
                ctm.clone().also { it.concatenate(formMatrix) }
            } catch (e: Exception) {
                null
            } ?: return null
            val corners = floatArrayOf(
                bbox.lowerLeftX, bbox.lowerLeftY,
                bbox.upperRightX, bbox.lowerLeftY,
                bbox.lowerLeftX, bbox.upperRightY,
                bbox.upperRightX, bbox.upperRightY
            )
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (index in 0 until 4) {
                val x = corners[index * 2]
                val y = corners[index * 2 + 1]
                val tx = combined.getScaleX() * x + combined.getShearX() * y +
                    combined.getTranslateX()
                val ty = combined.getShearY() * x + combined.getScaleY() * y +
                    combined.getTranslateY()
                if (!tx.isFinite() || !ty.isFinite()) return null
                if (tx < minX) minX = tx
                if (tx > maxX) maxX = tx
                if (ty < minY) minY = ty
                if (ty > maxY) maxY = ty
            }
            val left = minX - cropLowerLeftX
            val right = maxX - cropLowerLeftX
            val top = cropHeight - (maxY - cropLowerLeftY)
            val bottom = cropHeight - (minY - cropLowerLeftY)
            if (!left.isFinite() || !right.isFinite() ||
                !top.isFinite() || !bottom.isFinite() ||
                right <= left || bottom <= top
            ) {
                return null
            }
            return ClipRect(left, top, right, bottom)
        }

        private fun isInsideFormClips(position: TextPosition): Boolean {
            if (formClips.isEmpty()) return true
            val x = try {
                position.xDirAdj
            } catch (e: Exception) {
                return true
            }
            val y = try {
                position.yDirAdj
            } catch (e: Exception) {
                return true
            }
            val width = try {
                position.widthDirAdj
            } catch (e: Exception) {
                0f
            }
            val height = try {
                position.heightDir
            } catch (e: Exception) {
                0f
            }
            if (!x.isFinite() || !y.isFinite()) return true
            val left = if (width.isFinite() && width >= 0f) x else if (width.isFinite()) x + width else x
            val right = if (width.isFinite() && width >= 0f) x + width else x
            val glyphHeight = if (height.isFinite() && height > 0f) height else 0f
            val top = y - glyphHeight
            val bottom = y
            for (clip in formClips) {
                if (clip == null) continue
                if (right < clip.left - FORM_CLIP_EPSILON_PT ||
                    left > clip.right + FORM_CLIP_EPSILON_PT ||
                    bottom < clip.top - FORM_CLIP_EPSILON_PT ||
                    top > clip.bottom + FORM_CLIP_EPSILON_PT
                ) {
                    return false
                }
            }
            return true
        }

        override fun processTextPosition(position: TextPosition) {
            if (!isInsideFormClips(position)) return
            try {
                applyGlyphNameMapping(position)
            } catch (e: Exception) {
                // Keep PDFBox's original unicode when glyph lookup fails.
            }
            super.processTextPosition(position)
        }

        private fun applyGlyphNameMapping(position: TextPosition) {
            val font = position.font as? PDSimpleFont ?: return
            val codes = try {
                position.characterCodes
            } catch (e: Exception) {
                null
            }
            val code = codes?.firstOrNull()?.toInt()?.and(0xFF) ?: return
            val glyphName = try {
                font.encoding?.getName(code)
            } catch (e: Exception) {
                null
            }
            val mapped = GlyphNameUnicode.map(glyphName) ?: return
            val currentUnicode = try {
                position.unicode
            } catch (e: Exception) {
                null
            }
            if (!shouldApplyGlyphMapping(font.name, currentUnicode)) return
            setPositionUnicode(position, mapped)
        }

        private fun shouldApplyGlyphMapping(
            fontName: String?,
            currentUnicode: String?
        ): Boolean {
            val base = fontName ?: ""
            if (base.contains("cambria", ignoreCase = true) ||
                base.contains("calibri", ignoreCase = true)
            ) {
                return true
            }
            if (currentUnicode.isNullOrBlank()) return true
            if (currentUnicode.length == 1 && currentUnicode[0].code < 0x20) return true
            return false
        }

        private fun setPositionUnicode(position: TextPosition, value: String) {
            val field = unicodeField ?: return
            try {
                field.set(position, value)
            } catch (e: ReflectiveOperationException) {
                // Reflection unavailable; keep the original unicode.
            } catch (e: RuntimeException) {
                // Field access blocked; keep the original unicode.
            }
        }

        private companion object {
            private val unicodeField: Field? = try {
                TextPosition::class.java.getDeclaredField("unicode").apply {
                    isAccessible = true
                }
            } catch (e: ReflectiveOperationException) {
                null
            } catch (e: RuntimeException) {
                null
            }
        }

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val word = text?.replace("\r", "")?.replace("\n", "")?.trim() ?: return
            if (word.isEmpty()) return
            val segments = splitWordByHorizontalGaps(word, textPositions)
            if (segments != null) {
                for (segment in segments) {
                    addWordWithFontSplitting(segment.second, segment.first)
                }
                return
            }
            addWordWithFontSplitting(word, textPositions)
        }

        private fun addWordWithFontSplitting(
            word: String,
            textPositions: MutableList<TextPosition>?
        ) {
            val chunks = splitWordByFontFamily(word, textPositions)
            if (chunks != null) {
                for (chunk in chunks) {
                    val chunkText = chunk.second
                    if (chunkText.isBlank()) continue
                    val style = styleFromPositions(chunk.first, preferHorizontalSize)
                    addWord(chunkText, chunk.first, style)
                }
            } else {
                val style = styleFromPositions(textPositions, preferHorizontalSize)
                addWord(word, textPositions, style)
            }
        }

        private fun splitWordByHorizontalGaps(
            word: String,
            textPositions: MutableList<TextPosition>?
        ): List<Pair<MutableList<TextPosition>, String>>? {
            if (textPositions == null || textPositions.size < 2) return null
            var maxFontSize = 0f
            for (position in textPositions) {
                val size = effectivePositionSize(position, preferHorizontalSize)
                if (size.isFinite() && size > maxFontSize) maxFontSize = size
            }
            val threshold = maxOf(8f, 1.2f * maxFontSize)
            val scanCenterMin = if (splitScanColumnGutter &&
                scanPageWidthPt.isFinite() && scanPageWidthPt > 0f
            ) {
                scanPageWidthPt * SCAN_OCR_CENTER_MIN_FRACTION
            } else {
                Float.NaN
            }
            val scanCenterMax = if (scanCenterMin.isFinite()) {
                scanPageWidthPt * SCAN_OCR_CENTER_MAX_FRACTION
            } else {
                Float.NaN
            }
            val scanMinGap = maxOf(
                SCAN_OCR_CENTER_GAP_MIN_PT,
                SCAN_OCR_CENTER_GAP_FONT_FACTOR * maxFontSize
            )
            val segments = ArrayList<Pair<MutableList<TextPosition>, String>>()
            var currentPositions = ArrayList<TextPosition>()
            var currentText = StringBuilder()
            var lastXEnd: Float? = null
            for ((index, position) in textPositions.withIndex()) {
                val unicode = try {
                    position.unicode
                } catch (e: Exception) {
                    null
                }
                if (unicode == null) return null
                val blank = unicode.isBlank()
                val x0 = try {
                    position.xDirAdj
                } catch (e: Exception) {
                    Float.NaN
                }
                val width = try {
                    position.widthDirAdj
                } catch (e: Exception) {
                    Float.NaN
                }
                val x1 = if (x0.isFinite() && width.isFinite() && width >= 0f) {
                    x0 + width
                } else {
                    x0
                }
                if (!blank && x0.isFinite()) {
                    val previousEnd = lastXEnd
                    val isScanCenterGap = if (scanCenterMin.isFinite() &&
                        previousEnd != null && previousEnd.isFinite()
                    ) {
                        val gap = x0 - previousEnd
                        val midpoint = (previousEnd + x0) * 0.5f
                        gap >= scanMinGap &&
                            midpoint >= scanCenterMin &&
                            midpoint <= scanCenterMax
                    } else {
                        false
                    }
                    if (currentPositions.isNotEmpty() &&
                        ((previousEnd != null && previousEnd.isFinite() &&
                            x0 - previousEnd > threshold) ||
                            isScanCenterGap)
                    ) {
                        segments.add(currentPositions to currentText.toString())
                        currentPositions = ArrayList()
                        currentText = StringBuilder()
                    }
                }
                if (x1.isFinite()) {
                    val previousEnd = lastXEnd
                    lastXEnd = if (previousEnd == null || !previousEnd.isFinite()) {
                        x1
                    } else {
                        maxOf(previousEnd, x1)
                    }
                }
                currentPositions.add(position)
                currentText.append(unicode)
            }
            if (currentPositions.isNotEmpty()) {
                segments.add(currentPositions to currentText.toString())
            }
            if (segments.size <= 1) return null
            val reconstructed = buildString {
                for (segment in segments) append(segment.second)
            }
            if (reconstructed != word && reconstructed.trim() != word) return null
            val normalized = segments.map { (positions, segmentText) ->
                positions to segmentText.trim()
            }.filter { it.second.isNotBlank() }
            if (normalized.isEmpty()) return null
            return normalized
        }

        private fun splitWordByFontFamily(
            word: String,
            textPositions: MutableList<TextPosition>?
        ): List<Pair<MutableList<TextPosition>, String>>? {
            if (textPositions == null || textPositions.isEmpty()) return null
            val chunks = ArrayList<Pair<MutableList<TextPosition>, String>>()
            var chunkPositions = ArrayList<TextPosition>()
            var chunkText = StringBuilder()
            var chunkFamily: String? = null
            var chunkStyleKey: PositionStyleKey? = null
            var chunkSize = 0f
            var chunkY = Float.NaN
            val combined = StringBuilder()
            for (position in textPositions) {
                val unicode = try {
                    position.unicode
                } catch (e: Exception) {
                    null
                }
                if (unicode == null) return null
                val fontName = try {
                    position.font?.name
                } catch (e: Exception) {
                    null
                }
                val family = PdfFontStyle.mapFamily(fontName ?: "")
                val styleKey = positionStyleKey(position)
                val size = effectivePositionSize(position, preferHorizontalSize)
                val y = try {
                    position.yDirAdj
                } catch (e: Exception) {
                    Float.NaN
                }
                val hasChunk = chunkPositions.isNotEmpty()
                val familyChanged = hasChunk && family != chunkFamily
                val styleChanged = hasChunk && styleKey != chunkStyleKey
                val sizeChanged = hasChunk && size > 0f && chunkSize > 0f &&
                    abs(size - chunkSize) / chunkSize > 0.15f
                val baselineChanged = hasChunk && y.isFinite() && chunkY.isFinite() &&
                    abs(y - chunkY) >= 1.2f
                if (familyChanged || styleChanged || sizeChanged || baselineChanged) {
                    chunks.add(chunkPositions to chunkText.toString())
                    chunkPositions = ArrayList()
                    chunkText = StringBuilder()
                    chunkFamily = null
                    chunkStyleKey = null
                    chunkSize = 0f
                    chunkY = Float.NaN
                }
                if (chunkPositions.isEmpty()) {
                    chunkFamily = family
                    chunkStyleKey = styleKey
                    chunkSize = size
                    chunkY = y
                } else {
                    if (chunkSize <= 0f && size > 0f) chunkSize = size
                    if (!chunkY.isFinite() && y.isFinite()) chunkY = y
                }
                chunkPositions.add(position)
                chunkText.append(unicode)
                combined.append(unicode)
            }
            if (chunkPositions.isNotEmpty()) {
                chunks.add(chunkPositions to chunkText.toString())
            }
            if (chunks.size <= 1) return null
            val combinedText = combined.toString()
            if (combinedText != word && combinedText.trim() != word) return null
            val normalized = chunks
                .map { (positions, chunk) -> positions to chunk.trim() }
                .filter { it.second.isNotBlank() }
            if (normalized.size <= 1) return null
            return normalized
        }

        private fun normalizeDirection(value: Float): Float {
            val normalized = value % 360f
            return if (normalized < 0f) normalized + 360f else normalized
        }

        private fun isLocallyRotatedPosition(
            position: TextPosition,
            pageRotation: Int
        ): Boolean {
            return try {
                val dir = normalizeDirection(position.dir)
                val page = normalizeDirection(pageRotation.toFloat())
                val local = normalizeDirection(dir - page)
                local > 1f && local < 359f
            } catch (e: Exception) {
                false
            }
        }

        private fun rotatedGlyphBox(
            position: TextPosition,
            pageRotation: Int
        ): FloatArray? {
            return try {
                val matrix = position.textMatrix ?: return null
                val tx = matrix.translateX
                val ty = matrix.translateY
                val pageWidth = position.pageWidth
                val pageHeight = position.pageHeight
                if (!tx.isFinite() || !ty.isFinite() ||
                    !pageWidth.isFinite() || !pageHeight.isFinite()
                ) {
                    return null
                }
                val originX: Float
                val originY: Float
                when (pageRotation) {
                    90 -> {
                        originX = ty
                        originY = tx
                    }
                    180 -> {
                        originX = pageWidth - tx
                        originY = ty
                    }
                    270 -> {
                        originX = pageHeight - ty
                        originY = pageWidth - tx
                    }
                    else -> {
                        originX = tx
                        originY = pageHeight - ty
                    }
                }
                fun mapVector(dx: Float, dy: Float): FloatArray {
                    return when (pageRotation) {
                        90 -> floatArrayOf(dy, dx)
                        180 -> floatArrayOf(-dx, dy)
                        270 -> floatArrayOf(-dy, -dx)
                        else -> floatArrayOf(dx, -dy)
                    }
                }
                val a = matrix.scaleX
                val b = matrix.shearY
                val c = matrix.shearX
                val d = matrix.scaleY
                val u = mapVector(a, b)
                val uNorm = kotlin.math.sqrt(u[0] * u[0] + u[1] * u[1])
                if (!uNorm.isFinite() || uNorm <= 1e-4f) return null
                val ux = u[0] / uNorm
                val uy = u[1] / uNorm
                val v = mapVector(c, d)
                val vNorm = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1])
                val vx: Float
                val vy: Float
                if (vNorm.isFinite() && vNorm > 1e-4f) {
                    vx = v[0] / vNorm
                    vy = v[1] / vNorm
                } else {
                    vx = -uy
                    vy = ux
                }
                val dir = normalizeDirection(position.dir)
                val pdfNorm = kotlin.math.sqrt(a * a + b * b)
                val component = if (pdfNorm.isFinite() && pdfNorm > 1e-4f) {
                    val ax = abs(a) / pdfNorm
                    val ay = abs(b) / pdfNorm
                    val raw = if (dir == 90f || dir == 270f) ay else ax
                    if (raw.isFinite() && raw > 1e-4f) raw else 1f
                } else {
                    1f
                }
                val widthDir = position.widthDirAdj
                val advance = if (widthDir.isFinite() && widthDir >= 0f) {
                    widthDir / component
                } else {
                    0f
                }
                val rawHeight = position.heightDir
                val fontSize = try {
                    val inPt = position.fontSizeInPt
                    if (inPt.isFinite() && inPt > 0f) inPt else position.fontSize
                } catch (e: Exception) {
                    0f
                }
                val height = when {
                    rawHeight.isFinite() && rawHeight > 0f -> rawHeight
                    fontSize.isFinite() && fontSize > 0f -> fontSize
                    else -> 11f
                }
                val uxEnd = originX + ux * advance
                val uyEnd = originY + uy * advance
                val vxEnd = originX + vx * height
                val vyEnd = originY + vy * height
                val uvxEnd = uxEnd + vx * height
                val uvyEnd = uyEnd + vy * height
                val minX = minOf(originX, uxEnd, vxEnd, uvxEnd)
                val maxX = maxOf(originX, uxEnd, vxEnd, uvxEnd)
                val minY = minOf(originY, uyEnd, vyEnd, uvyEnd)
                val maxY = maxOf(originY, uyEnd, vyEnd, uvyEnd)
                if (!minX.isFinite() || !maxX.isFinite() ||
                    !minY.isFinite() || !maxY.isFinite()
                ) {
                    null
                } else {
                    floatArrayOf(minX, minY, maxX, maxY)
                }
            } catch (e: Exception) {
                null
            }
        }

        private fun addWord(
            word: String,
            textPositions: MutableList<TextPosition>?,
            style: RunStyle
        ) {
            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            var hasGeometry = false
            var firstBaseline: Float? = null
            var nonBlankBaseline: Float? = null
            var nonBlankLeft = Float.POSITIVE_INFINITY
            var nonBlankRight = Float.NEGATIVE_INFINITY
            var nonBlankTop = Float.POSITIVE_INFINITY
            var nonBlankBottom = Float.NEGATIVE_INFINITY
            var hasNonBlankGeometry = false
            var positionFontSize = 0f
            val styleSize = style.sizePt?.takeIf { it.isFinite() && it > 0f } ?: 0f

            val positions = textPositions
            val rotatedWord = positions?.any {
                isLocallyRotatedPosition(it, pageRotation)
            } == true
            if (positions != null && rotatedWord) {
                for (position in positions) {
                    try {
                        val box = rotatedGlyphBox(position, pageRotation) ?: continue
                        val boxLeft = box[0]
                        val boxTop = box[1]
                        val boxRight = box[2]
                        val boxBottom = box[3]
                        if (boxLeft < left) left = boxLeft
                        if (boxRight > right) right = boxRight
                        if (boxTop < top) top = boxTop
                        if (boxBottom > bottom) bottom = boxBottom
                        val unicode = try {
                            position.unicode
                        } catch (e: Exception) {
                            null
                        }
                        if (!unicode.isNullOrBlank()) {
                            if (!hasNonBlankGeometry) {
                                nonBlankLeft = boxLeft
                                nonBlankTop = boxTop
                                hasNonBlankGeometry = true
                            }
                            if (boxRight > nonBlankRight) nonBlankRight = boxRight
                            if (boxTop < nonBlankTop) nonBlankTop = boxTop
                            if (boxBottom > nonBlankBottom) nonBlankBottom = boxBottom
                        }
                        val posSize = try {
                            val inPt = position.fontSizeInPt
                            if (inPt.isFinite() && inPt > 0f) inPt else position.fontSize
                        } catch (e: Exception) {
                            0f
                        }
                        if (posSize.isFinite() && posSize > positionFontSize) {
                            positionFontSize = posSize
                        }
                        hasGeometry = true
                    } catch (e: Exception) {
                        // Skip malformed glyph geometry; keep collecting the word.
                    }
                }
            } else if (positions != null) {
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
                        val unicode = try {
                            position.unicode
                        } catch (e: Exception) {
                            null
                        }
                        val nonBlank = !unicode.isNullOrBlank()
                        if (nonBlank) {
                            if (!hasNonBlankGeometry) {
                                nonBlankLeft = x0
                                hasNonBlankGeometry = true
                            }
                            nonBlankRight = x1
                        }
                        val topCandidate = y - height
                        if (topCandidate < top) top = topCandidate
                        if (y > bottom) bottom = y
                        if (firstBaseline == null) firstBaseline = y
                        if (nonBlankBaseline == null && nonBlank) {
                            nonBlankBaseline = y
                        }
                        if (effectivePosSize > positionFontSize) positionFontSize = effectivePosSize
                        hasGeometry = true
                    } catch (e: Exception) {
                        // Skip malformed glyph geometry; keep collecting the word.
                    }
                }
            }

            if (hasNonBlankGeometry && nonBlankLeft.isFinite() && nonBlankRight.isFinite()) {
                left = nonBlankLeft
                right = nonBlankRight
                if (rotatedWord) {
                    if (nonBlankTop.isFinite()) top = nonBlankTop
                    if (nonBlankBottom.isFinite()) bottom = nonBlankBottom
                }
            }
            if (rotatedWord && bottom.isFinite()) {
                firstBaseline = bottom
                nonBlankBaseline = bottom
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

            if (positions != null) {
                var pageWidth = Float.NaN
                var pageHeight = Float.NaN
                for (position in positions) {
                    try {
                        val width = position.pageWidth
                        val height = position.pageHeight
                        if (width.isFinite() && height.isFinite() &&
                            width > 0f && height > 0f
                        ) {
                            pageWidth = width
                            pageHeight = height
                            break
                        }
                    } catch (e: Exception) {
                        // Ignore positions without page geometry.
                    }
                }
                if (pageWidth.isFinite() && pageHeight.isFinite() &&
                    (safeRight < -PAGE_BOUNDS_EPSILON_PT ||
                        safeLeft > pageWidth + PAGE_BOUNDS_EPSILON_PT ||
                        safeBottom < -PAGE_BOUNDS_EPSILON_PT ||
                        safeTop > pageHeight + PAGE_BOUNDS_EPSILON_PT)
                ) {
                    return
                }
            }

            val run = DocxRun(
                text = word,
                bold = style.bold,
                italic = style.italic,
                sizePt = style.sizePt,
                fontFamily = style.fontFamily,
                charSpacingTwips = style.charSpacingTwips
            )
            words.add(
                PdfWord(
                    run = run,
                    leftPt = safeLeft,
                    rightPt = safeRight,
                    baselineY = safeBaseline,
                    topY = safeTop,
                    bottomY = safeBottom,
                    fontSizePt = fontSize,
                    rotated = rotatedWord
                )
            )
            lastRight = safeRight
            lastBaseline = safeBaseline
        }
    }

    private fun positionStyleKey(position: TextPosition): PositionStyleKey {
        val font = try {
            position.font
        } catch (e: Exception) {
            null
        }
        val fontName = try {
            font?.name
        } catch (e: Exception) {
            null
        }
        var fontWeight = -1f
        var italicAngle = 0f
        try {
            val descriptor = font?.fontDescriptor
            if (descriptor != null) {
                val weight = descriptor.fontWeight
                if (weight.isFinite()) fontWeight = weight
                val angle = descriptor.italicAngle
                if (angle.isFinite()) italicAngle = angle
            }
        } catch (e: Exception) {
            // Descriptor metadata is optional; fall back to name-based detection.
        }
        return PositionStyleKey(
            fontName = PdfFontStyle.normalizeName(fontName),
            bold = PdfFontStyle.isBold(fontName, fontWeight),
            italic = PdfFontStyle.isItalic(fontName, italicAngle)
        )
    }

    private fun styleFromPositions(
        textPositions: MutableList<TextPosition>?,
        preferHorizontalSize: Boolean = false
    ): RunStyle {
        val position = textPositions?.firstOrNull { pos -> !pos.unicode.isNullOrBlank() }
            ?: textPositions?.firstOrNull()
        if (position == null) {
            val fallbackFamily = PdfFontStyle.mapFamily(null)
            return RunStyle(
                bold = false,
                italic = false,
                sizePt = null,
                fontFamily = fallbackFamily,
                charSpacingTwips = PdfFontStyle.characterSpacingTwips(
                    fallbackFamily,
                    sizePt = null
                )
            )
        }

        val font = try {
            position.font
        } catch (e: Exception) {
            null
        }
        val fontName = try {
            font?.name
        } catch (e: Exception) {
            null
        }
        var fontWeight = -1f
        var italicAngle = 0f
        try {
            val descriptor = font?.fontDescriptor
            if (descriptor != null) {
                val weight = descriptor.fontWeight
                if (weight.isFinite()) fontWeight = weight
                val angle = descriptor.italicAngle
                if (angle.isFinite()) italicAngle = angle
            }
        } catch (e: Exception) {
            // Descriptor metadata is optional; fall back to name-based detection.
        }

        val bold = PdfFontStyle.isBold(fontName, fontWeight)
        val italic = PdfFontStyle.isItalic(fontName, italicAngle)

        val effectiveSize = effectivePositionSize(position, preferHorizontalSize)
        val sizePt = if (effectiveSize > 0f) effectiveSize else null

        val fontFamily = PdfFontStyle.mapFamily(fontName)
        val charSpacing = if (fontFamily == "Courier New") {
            PdfFontStyle.monospaceCharacterSpacingTwips(
                averageGlyphAdvance(textPositions),
                sizePt ?: 0f
            )
        } else {
            PdfFontStyle.characterSpacingTwips(fontFamily, sizePt, fontName)
        }
        return RunStyle(
            bold = bold,
            italic = italic,
            sizePt = sizePt,
            fontFamily = fontFamily,
            charSpacingTwips = charSpacing
        )
    }

    // PDFBox-Android 2.0.27 TextPosition exposes raw values that are easy to
    // misread: fontSize is only the Tf operand, while getXScale()/getYScale()
    // come from the text rendering matrix (parameters * Tm * CTM) and already
    // include that font size (and tolerate rotation). They are effective point
    // sizes, not multipliers, so do not multiply them by fontSize again.
    // Prefer yScale so horizontal scaling (Tz) does not inflate w:sz; fallback
    // to xScale, then the int-truncated fontSizeInPt, then raw fontSize.
    private fun effectivePositionSize(
        position: TextPosition,
        preferHorizontal: Boolean = false
    ): Float {
        val rawSize = try {
            if (preferHorizontal) {
                val horizontal = abs(position.xScale)
                if (horizontal.isFinite() && horizontal > 0f) {
                    horizontal
                } else {
                    PdfFontStyle.effectiveFontSizePt(
                        fontSize = position.fontSize,
                        fontSizeInPt = position.fontSizeInPt,
                        xScale = position.xScale,
                        yScale = position.yScale
                    )
                }
            } else {
                PdfFontStyle.effectiveFontSizePt(
                    fontSize = position.fontSize,
                    fontSizeInPt = position.fontSizeInPt,
                    xScale = position.xScale,
                    yScale = position.yScale
                )
            }
        } catch (e: Exception) {
            0f
        }
        if (!rawSize.isFinite() || rawSize <= 0f) return 0f
        val clamped = rawSize.coerceIn(4f, 96f)
        return PdfFontStyle.roundHalfPointSize(clamped)
    }

    private fun averageGlyphAdvance(textPositions: MutableList<TextPosition>?): Float {
        if (textPositions == null) return 0f
        var total = 0f
        var count = 0
        for (position in textPositions) {
            val unicode = try {
                position.unicode
            } catch (e: Exception) {
                null
            }
            if (unicode.isNullOrBlank()) continue
            val width = try {
                position.widthDirAdj
            } catch (e: Exception) {
                Float.NaN
            }
            if (!width.isFinite() || width <= 0f) continue
            total += width
            count++
        }
        if (count == 0) return 0f
        val average = total / count
        return if (average.isFinite() && average > 0f) average else 0f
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

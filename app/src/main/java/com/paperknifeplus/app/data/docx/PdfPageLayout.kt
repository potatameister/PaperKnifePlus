package com.paperknifeplus.app.data.docx

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One extracted PDF word (the unit emitted by PDFTextStripper's writeString)
 * with its geometry in top-left display points.
 */
data class PdfWord(
    val run: DocxRun,
    val leftPt: Float,
    val rightPt: Float,
    val baselineY: Float,
    val topY: Float,
    val bottomY: Float,
    val fontSizePt: Float,
    val rotated: Boolean = false
)

/** Axis-aligned rectangle in top-left display points. */
data class PdfRectBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/** A figure region paired with the image that should be inserted for it. */
data class PdfFigureBox(
    val rect: PdfRectBox,
    val image: DocxImage
)

/** A detected horizontal/vertical rule placed in page text space. */
data class PdfRuleBox(
    val rect: PdfRectBox,
    val thicknessPt: Float
)

/**
 * Pure-Kotlin layout pass that turns positioned PDF words into
 * [DocxParagraph]s: it drops words inside figure regions before grouping,
 * groups words into segments by row, detects an optional two-column split and
 * emits paragraphs in reading order via [PdfTextLayout].
 */
object PdfPageLayout {

    private const val DEFAULT_FONT_SIZE = 11f
    private const val LINE_HEIGHT_FACTOR = 1.2f
    private const val FIGURE_PADDING_PT = 2f
    private const val FIGURE_OVERLAP_FRACTION = 0.55f
    private const val RULE_MIN_THICKNESS_PT = 0.25f
    private const val RULE_MAX_THICKNESS_PT = 6f
    private const val RULE_DEFAULT_THICKNESS_PT = 0.5f
    private const val RULE_FIGURE_PADDING_PT = 1.5f
    private const val RULE_FIGURE_OVERLAP_FRACTION = 0.5f
    private const val CLOSING_PUNCTUATION = ".,;:!?%)]}"
    private const val MONO_FONT_FAMILY = "Courier New"
    private const val SERIF_FONT_FAMILY = "Times New Roman"
    private const val NARROW_MONO_SPACE_GAP_FACTOR = 0.75f
    private const val NARROW_MONO_SPACE_GAP_PT = 2.6f
    private const val MONO_CHAR_WIDTH_FACTOR = 0.6f
    private const val MONO_MEASURED_MIN_CHAR_FACTOR = 0.25f
    private const val MONO_MEASURED_MAX_CHAR_FACTOR = 1.0f
    private const val MONO_MEASURED_MIN_CHAR_PT = 0.5f
    private const val MONO_MIN_FONT_SIZE = 4f
    private const val MIXED_MONO_FIT_MARGIN_TWIPS = 2
    private const val VERT_ALIGN_MAX_FONT_RATIO = 0.85f
    private const val VERT_ALIGN_MIN_OFFSET_PT = 1.2f
    private const val VERT_ALIGN_MIN_OFFSET_FONT_FACTOR = 0.15f
    private const val VERT_ALIGN_GLUE_GAP_PT = 1.5f
    private const val BULLET_MARKER_MIN_OFFSET_PT = 0.5f
    private const val BULLET_MARKER_CHARS = "\u2022\u00B7\u2023\u25E6\u25AA\u2043*"
    // Small script glyphs (e.g. 6pt footnote markers on a 9pt line) can sit
    // further from the baseline than the normal row tolerance.
    private const val SCRIPT_ROW_GAP_FACTOR = 0.5f
    private const val ROW_COLUMN_PARTITION_GAP_PT = 6f
    private const val SPACE_INSERT_MIN_GAP_PT = 0.2f
    private const val COLUMN_SPLIT_EXCLUSION_PT = 3f
    private const val COLUMN_CANDIDATE_MIN_BOTH_ROWS_FRACTION = 0.25f
    private const val COLUMN_CANDIDATE_MIN_PEAK_BALANCE = 0.4f
    private const val COLUMN_CANDIDATE_MAX_CROSS_FRACTION = 0.25f
    private const val COLUMN_CANDIDATE_MIN_WIDTH_BALANCE = 0.55f
    private const val COLUMN_CANDIDATE_ASYM_MIN_PEAK_BALANCE = 0.45f
    private const val COLUMN_CANDIDATE_ASYM_MIN_WIDTH_BALANCE = 0.35f
    private const val COLUMN_CANDIDATE_ASYM_MIN_SIDE_WIDTH_PT = 120f
    private const val COLUMN_CANDIDATE_LOW_PEAK_MIN_BALANCE = 0.25f
    private const val COLUMN_CANDIDATE_LOW_PEAK_MIN_WEAKER_PEAK = 8
    private const val COLUMN_CANDIDATE_LOW_PEAK_MIN_BOTH_ROWS_FRACTION = 0.2f
    private const val COLUMN_CANDIDATE_BASELINE_TOLERANCE_PT = 2f
    private const val COLUMN_CANDIDATE_BASELINE_FONT_FACTOR = 0.75f
    private const val COLUMN_CANDIDATE_CROSS_MARGIN_PT = 1f
    private const val COLUMN_CANDIDATE_ROW_EDGE_SLACK_PT = 0.5f
    private const val BAND_CLUSTER_GAP_FACTOR = 4.5f
    private const val BAND_CLUSTER_MIN_GAP_PT = 45f
    private const val BAND_EXPAND_LINE_HEIGHT_FACTOR = 2.0f
    private const val BAND_ESTIMATED_LINE_HEIGHT_FACTOR = 1.4f
    private const val BAND_ESTIMATED_LINE_HEIGHT_MIN_PT = 9f
    private const val BAND_ESTIMATED_LINE_HEIGHT_MAX_PT = 36f
    private const val NEAR_SPANNING_MIN_RADIUS_PT = 24f
    private const val NEAR_SPANNING_FONT_FACTOR = 3.0f
    private const val MIN_COLUMN_IMAGE_WIDTH_PT = 72f
    private const val EMU_PER_POINT = 12700.0
    private const val CHUNK_RECT_MIN_GAP_PT = 1f
    private const val CHUNK_RECT_MAX_GAP_PT = 400f
    private const val RECT_BOUNDARY_BIAS_PT = 2.5f
    private const val TEXT_DESCENT_FACTOR = 0.2242f
    private const val TEXT_ASCENT_FACTOR = 0.7758f
    private const val LINE_PITCH_FALLBACK_FACTOR = 1.107f
    private const val LINE_PITCH_SAMPLE_MAX_FACTOR = 1.8f
    private const val PAGE_PITCH_MIN_PT = 3f
    private const val PAGE_PITCH_MAX_PT = 30f
    private const val PAGE_PITCH_MIN_SAMPLES = 3
    private const val SCALED_FIGURE_BOTTOM_PAD_PT = 0.5f
    private const val MAX_CHUNK_RECT_SPACE_TWIPS = 12000
    private const val RULE_MERGE_MAX_CENTER_DIFF_PT = 1f
    private const val RULE_MERGE_MAX_X_GAP_PT = 2f
    private const val RULE_MIN_INDENT_TWIPS = 160
    private const val RIGHT_COLUMN_SOURCE_LEADING_MIN_PT = 1f
    private const val TEXT_BOUNDARY_MIN_GAP_PT = 8f
    private const val TEXT_BOUNDARY_MAX_GAP_PT = 100f
    private const val TEXT_BOUNDARY_MIN_EXTRA_PT = 8f
    private const val MAX_TEXT_BOUNDARY_SPACE_TWIPS = 1440
    private const val MAX_RIGHT_COLUMN_LEADING_SPACE_TWIPS = 0
    private const val SPAN_HEADING_MIN_SPACE_BEFORE_TWIPS = 1000
    private const val SPAN_HEADING_MAX_LEADING_SPACE_TWIPS = 80
    private const val DECORATIVE_MARGIN_SIDE_FRACTION = 0.85f
    private const val DECORATIVE_MARGIN_LEFT_FRACTION = 0.15f
    private const val DECORATIVE_MARGIN_TOP_FRACTION = 0.13f
    private const val DECORATIVE_MARGIN_MAX_MIN_DIM_PT = 130f
    private val CAPTION_REGEX = Regex(
        """^(Figure|Fig\.|Table|Listing|Algorithm)\s+[0-9A-Za-z]+""",
        RegexOption.IGNORE_CASE
    )
    private const val FLOW_ROW_BASELINE_FACTOR = 0.4f
    private const val FLOW_ROW_MIN_TOLERANCE_PT = 1.5f
    private const val ROW_FONT_RATIO_CAP = 2f
    private const val SAME_ROW_BASELINE_EPSILON_PT = 0.05f
    private const val SAME_ROW_BASELINE_JITTER_FACTOR = 0.1f
    private const val DISTINCT_BASELINE_FONT_FACTOR = 0.5f
    private const val COLUMN_PRIMARY_MIN_FRACTION = 0.30f
    private const val COLUMN_PRIMARY_MAX_FRACTION = 0.70f
    private const val COLUMN_PRIMARY_WIDTH_LIMIT_FRACTION = 0.60f
    private const val COLUMN_SIDEBAR_MIN_FRACTION = 0.15f
    private const val COLUMN_SIDEBAR_MAX_FRACTION = 0.85f
    private const val COLUMN_SIDEBAR_WIDTH_LIMIT_FRACTION = 0.85f
    private const val COLUMN_CANDIDATE_SIDEBAR_MIN_WIDTH_PT = 100f
    private const val COLUMN_CANDIDATE_SIDEBAR_MIN_WIDTH_BALANCE = 0.25f
    private const val COLUMN_CANDIDATE_SIDEBAR_MAX_WIDTH_BALANCE = 0.35f
    private const val ROTATED_LINE_MAX_GAP_FACTOR = 2f
    private const val ROTATED_LINE_MIN_GAP_PT = 12f
    private const val TABULAR_BAND_MIN_ROWS = 2
    private const val TABULAR_BAND_MAX_ROW_GAP_FACTOR = 2.5f
    private const val TABULAR_COLUMN_ALIGN_MIN_TOLERANCE_PT = 3f
    private const val TABULAR_COLUMN_ALIGN_FONT_FACTOR = 0.35f

    /**
     * True when [rect] is a small figure fully inside an outer margin band
     * (right, left, bottom or top), such as a repeated logo or decorative
     * strip. These are anchored instead of flowed with page content.
     */
    fun isDecorativeMarginFigure(
        rect: PdfRectBox,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): Boolean {
        if (!pageWidthPt.isFinite() || !pageHeightPt.isFinite() ||
            pageWidthPt <= 0f || pageHeightPt <= 0f
        ) {
            return false
        }
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if (!left.isFinite() || !top.isFinite() ||
            !right.isFinite() || !bottom.isFinite()
        ) {
            return false
        }
        val width = right - left
        val height = bottom - top
        if (width <= 0f || height <= 0f) return false
        if (min(width, height) > DECORATIVE_MARGIN_MAX_MIN_DIM_PT) return false
        val inRightBand = left >= pageWidthPt * DECORATIVE_MARGIN_SIDE_FRACTION
        val inLeftBand = right <= pageWidthPt * DECORATIVE_MARGIN_LEFT_FRACTION
        val inBottomBand = top >= pageHeightPt * DECORATIVE_MARGIN_SIDE_FRACTION
        val inTopBand = bottom <= pageHeightPt * DECORATIVE_MARGIN_TOP_FRACTION
        return inRightBand || inLeftBand || inBottomBand || inTopBand
    }

    private data class Word(
        val run: DocxRun,
        val left: Float,
        val right: Float,
        val baseline: Float,
        val top: Float,
        val bottom: Float,
        val fontSize: Float,
        val rotated: Boolean = false
    ) {
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    internal data class ColumnCandidateSegment(
        val left: Float,
        val right: Float,
        val baseline: Float,
        val fontSize: Float
    )

    private data class Segment(
        val runs: List<DocxRun>,
        val left: Float,
        val right: Float,
        val baseline: Float,
        val top: Float,
        val bottom: Float,
        val fontSize: Float,
        val text: String
    ) {
        val centerX: Float get() = (left + right) * 0.5f

        fun toLine(): PdfTextLine {
            return PdfTextLine(
                runs = runs,
                leftPt = left,
                rightPt = right,
                baselineY = baseline,
                topY = top,
                bottomY = bottom,
                fontSizePt = fontSize,
                text = text
            )
        }
    }

    private data class BuiltSegments(
        val segments: List<Segment>,
        val split: Float?,
        val bands: List<ClosedFloatingPointRange<Float>>
    )

    private data class FlowGroup(
        val lines: List<PdfTextLine>,
        val leftBound: Float,
        val rightBound: Float
    )

    private data class Rect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    private data class Figure(
        val rect: Rect,
        val image: DocxImage
    )

    private data class Rule(
        val rect: Rect,
        val thicknessPt: Float
    )

    private sealed class ChunkSpan {
        abstract val top: Float
        abstract val bottom: Float

        data class Text(
            override val top: Float,
            override val bottom: Float,
            val firstBaseline: Float,
            val lastBaseline: Float,
            val firstFontSize: Float,
            val lastFontSize: Float,
            val linePitchPt: Float,
            val isMonospace: Boolean
        ) : ChunkSpan()

        data class Rect(
            override val top: Float,
            override val bottom: Float
        ) : ChunkSpan()
    }

    private data class FlowBuildResult(
        val blocks: List<DocxBlock>,
        val lastSpan: ChunkSpan?
    )

    private sealed class FlowItem {
        abstract val top: Float
        abstract val left: Float

        data class Text(val segment: Segment) : FlowItem() {
            override val top: Float get() = segment.top
            override val left: Float get() = segment.left
        }

        data class FigureItem(val figure: Figure) : FlowItem() {
            override val top: Float get() = figure.rect.top
            override val left: Float get() = figure.rect.left
        }

        data class RuleItem(val rule: Rule) : FlowItem() {
            override val top: Float get() = rule.rect.top
            override val left: Float get() = rule.rect.left
        }
    }

    private sealed class SpanItem {
        abstract val top: Float
        abstract val bottom: Float
        abstract val left: Float

        data class Text(val segments: List<Segment>) : SpanItem() {
            override val top: Float get() = segments.minOf { it.top }
            override val bottom: Float get() = segments.maxOf { it.bottom }
            override val left: Float get() = segments.minOf { it.left }
        }

        data class FigureItem(val figure: Figure) : SpanItem() {
            override val top: Float get() = figure.rect.top
            override val bottom: Float get() = figure.rect.bottom
            override val left: Float get() = figure.rect.left
        }

        data class RuleItem(val rule: Rule) : SpanItem() {
            override val top: Float get() = rule.rect.top
            override val bottom: Float get() = rule.rect.bottom
            override val left: Float get() = rule.rect.left
        }
    }

    fun buildParagraphs(
        words: List<PdfWord>,
        figures: List<PdfRectBox>,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<DocxParagraph> {
        val sanitized = sanitizeWords(words)
        if (sanitized.isEmpty()) return emptyList()
        val figureRects = sanitizeFigures(figures)
        val kept = if (figureRects.isEmpty()) {
            sanitized
        } else {
            sanitized.filter { word -> !isInsideAnyFigure(word, figureRects) }
        }
        if (kept.isEmpty()) return emptyList()

        val paragraphs = ArrayList<DocxParagraph>()
        val horizontalWords = kept.filter { !it.rotated }
        if (horizontalWords.isNotEmpty()) {
            val built = buildSegments(horizontalWords)
            val segments = built.segments
            if (segments.isNotEmpty()) {
                val contentLeft = segments.minOf { it.left }
                val contentRight = segments.maxOf { it.right }
                val split = built.split

                val groups = if (split == null) {
                    val lines = orderSegmentsByBaseline(segments).map { it.toLine() }
                    listOf(FlowGroup(lines, contentLeft, contentRight))
                } else {
                    buildTwoColumnGroups(
                        segments,
                        split,
                        contentLeft,
                        contentRight,
                        built.bands
                    )
                }
                val pagePitchRatio = computePagePitchRatio(segments, split)

                for (group in groups) {
                    if (group.lines.isEmpty()) continue
                    paragraphs.addAll(
                        PdfTextLayout.buildParagraphs(
                            group.lines,
                            pageWidthPt,
                            pageHeightPt,
                            group.leftBound,
                            group.rightBound,
                            fallbackPitchRatio = pagePitchRatio
                        )
                    )
                }
            }
        }
        val rotatedWords = kept.filter { it.rotated }
        if (rotatedWords.isNotEmpty()) {
            paragraphs.addAll(buildRotatedParagraphs(rotatedWords))
        }
        return paragraphs
    }

    fun buildBlocks(
        words: List<PdfWord>,
        figures: List<PdfFigureBox>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        rules: List<PdfRuleBox> = emptyList(),
        preserveColumns: Boolean = false,
        exclusionRects: List<PdfRectBox> = emptyList(),
        allowColumns: Boolean = true,
        collapseSideBySideFigures: Boolean = false
    ): List<DocxBlock> {
        val sanitizedWords = sanitizeWords(words)
        val sanitizedFigures = sanitizeFigureBoxes(figures)
        val figureRects = sanitizedFigures.map { it.rect }
        val exclusionRectsSanitized = sanitizeFigures(exclusionRects)
        val textExclusionRects = if (exclusionRectsSanitized.isEmpty()) {
            figureRects
        } else {
            figureRects + exclusionRectsSanitized
        }
        val sanitizedRules = sanitizeRules(rules, figureRects)
        val kept = if (textExclusionRects.isEmpty()) {
            sanitizedWords
        } else {
            sanitizedWords.filter { word -> !isInsideAnyFigure(word, textExclusionRects) }
        }
        val horizontalWords = kept.filter { !it.rotated }
        val rotatedWords = kept.filter { it.rotated }
        val rotatedBlocks = buildRotatedParagraphs(rotatedWords).map {
            DocxBlock.Paragraph(it)
        }
        val built = if (horizontalWords.isEmpty()) {
            BuiltSegments(emptyList(), null, emptyList())
        } else {
            buildSegments(horizontalWords, detectColumns = allowColumns)
        }
        val segments = built.segments
        if (segments.isEmpty()) {
            if (sanitizedFigures.isEmpty() && sanitizedRules.isEmpty()) {
                return rotatedBlocks
            }
            val items = ArrayList<FlowItem>(sanitizedFigures.size + sanitizedRules.size)
            for (figure in sanitizedFigures) items.add(FlowItem.FigureItem(figure))
            for (rule in sanitizedRules) items.add(FlowItem.RuleItem(rule))
            val finalizedBlocks = buildFlowBlocksWithResult(
                items,
                0f,
                pageWidthPt,
                pageWidthPt,
                pageHeightPt,
                pageWidthPt,
                ruleIndentBounds = null,
                collapseSideBySideFigures = collapseSideBySideFigures
            ).blocks
            val combined = if (preserveColumns && finalizedBlocks.isNotEmpty()) {
                listOf(singleColumnStartBlock()) + finalizedBlocks
            } else {
                finalizedBlocks
            }
            return combined + rotatedBlocks
        }

        val contentLeft = segments.minOf { it.left }
        val contentRight = segments.maxOf { it.right }
        val split = built.split
        val bands = built.bands
        val pagePitchRatio = computePagePitchRatio(segments, split)
        if (split == null) {
            val blocks = buildSingleColumnBlocks(
                segments,
                sanitizedFigures,
                sanitizedRules,
                contentLeft,
                contentRight,
                pageWidthPt,
                pageHeightPt,
                pagePitchRatio,
                collapseSideBySideFigures
            )
            val combined = if (preserveColumns && blocks.isNotEmpty()) {
                listOf(singleColumnStartBlock()) + blocks
            } else {
                blocks
            }
            return combined + rotatedBlocks
        }
        val spaceTwips = computeColumnSpaceTwips(segments, split, bands)
        if (!preserveColumns) {
            return buildTwoColumnBlocks(
                segments,
                sanitizedFigures,
                sanitizedRules,
                split,
                contentLeft,
                contentRight,
                spaceTwips,
                bands,
                pageWidthPt,
                pageHeightPt,
                pagePitchRatio
            ) + rotatedBlocks
        }
        val layout = buildTwoColumnLayout(
            segments,
            sanitizedFigures,
            sanitizedRules,
            split,
            bands
        )
        return buildPreservedColumnBlocks(
            layout,
            split,
            contentLeft,
            contentRight,
            spaceTwips,
            pageWidthPt,
            pageHeightPt,
            pagePitchRatio
        ) + rotatedBlocks
    }

    private fun singleColumnStartBlock(): DocxBlock.ColumnsStart {
        return DocxBlock.ColumnsStart(
            columns = DocxColumns(count = 1),
            continuous = true
        )
    }

    private fun buildSingleColumnBlocks(
        segments: List<Segment>,
        figures: List<Figure>,
        rules: List<Rule>,
        contentLeft: Float,
        contentRight: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        fallbackPitchRatio: Float? = null,
        collapseSideBySideFigures: Boolean = false
    ): List<DocxBlock> {
        val items = ArrayList<FlowItem>(segments.size + figures.size + rules.size)
        for (segment in segments) items.add(FlowItem.Text(segment))
        for (figure in figures) items.add(FlowItem.FigureItem(figure))
        for (rule in rules) items.add(FlowItem.RuleItem(rule))
        val maxImageWidthPt = (contentRight - contentLeft).coerceAtLeast(1f)
        val columnRightEdge = max(contentRight, pageWidthPt - contentLeft)
        val columnRightEdgePt = if (columnRightEdge.isFinite()) columnRightEdge else null
        return buildFlowBlocksWithResult(
            items,
            contentLeft,
            contentRight,
            pageWidthPt,
            pageHeightPt,
            maxImageWidthPt,
            columnRightEdgePt = columnRightEdgePt,
            fallbackPitchRatio = fallbackPitchRatio,
            collapseSideBySideFigures = collapseSideBySideFigures
        ).blocks
    }

    private data class TwoColumnLayout(
        val bands: Array<Array<ArrayList<FlowItem>>>,
        val spanItems: List<SpanItem>
    )

    private data class ColumnGeometry(
        val leftWidthPt: Float,
        val rightWidthPt: Float,
        val leftRightPt: Float,
        val rightLeftPt: Float,
        val asymmetric: Boolean
    )

    private fun buildTwoColumnLayout(
        segments: List<Segment>,
        figures: List<Figure>,
        rules: List<Rule>,
        split: Float,
        bands: List<ClosedFloatingPointRange<Float>>
    ): TwoColumnLayout {
        val (spanningSegments, nonSpanningSegments) =
            classifySpanningSegments(segments, split, bands)
        val contentLeft = segments.minOfOrNull { it.left } ?: 0f
        val contentRight = segments.maxOfOrNull { it.right } ?: 0f
        val contentWidth = contentRight - contentLeft
        val splitNearCenter = contentWidth.isFinite() && contentWidth > 0f &&
            split.isFinite() &&
            abs(split - (contentLeft + contentRight) * 0.5f) <= contentWidth * 0.10f
        val tabularRows = if (splitNearCenter) {
            detectSpanningTabularRows(nonSpanningSegments, split)
        } else {
            emptyList()
        }
        val tabularSegments = tabularRows.flatten()
        val tabularSet: Set<Segment> = if (tabularSegments.isEmpty()) {
            emptySet()
        } else {
            tabularSegments.toHashSet()
        }
        val remainingNonSpanning = if (tabularSet.isEmpty()) {
            nonSpanningSegments
        } else {
            nonSpanningSegments.filterNot { it in tabularSet }
        }
        val proximitySegments = if (tabularSegments.isEmpty()) {
            spanningSegments
        } else {
            spanningSegments + tabularSegments
        }

        val crossingRects = ArrayList<Rect>()
        for (figure in figures) {
            if (crossesColumnSplit(figure.rect.left, figure.rect.right, split)) {
                crossingRects.add(figure.rect)
            }
        }
        for (rule in rules) {
            if (crossesColumnSplit(rule.rect.left, rule.rect.right, split)) {
                crossingRects.add(rule.rect)
            }
        }

        fun rectIsSpanning(rect: Rect): Boolean {
            return isRectSpanningAcrossColumns(
                rect,
                split,
                bands,
                proximitySegments,
                crossingRects
            )
        }

        val spanItems = ArrayList<SpanItem>()
        for (group in buildSpanGroups(spanningSegments)) {
            spanItems.add(SpanItem.Text(group))
        }
        val spanningFigures = ArrayList<Figure>()
        val nonSpanningFigures = ArrayList<Figure>()
        for (figure in figures) {
            if (rectIsSpanning(figure.rect)) {
                spanningFigures.add(figure)
            } else {
                nonSpanningFigures.add(figure)
            }
        }
        for (figure in spanningFigures) {
            spanItems.add(SpanItem.FigureItem(figure))
        }
        val spanningRules = ArrayList<Rule>()
        val nonSpanningRules = ArrayList<Rule>()
        for (rule in rules) {
            if (rectIsSpanning(rule.rect)) {
                spanningRules.add(rule)
            } else {
                nonSpanningRules.add(rule)
            }
        }
        for (rule in spanningRules) {
            spanItems.add(SpanItem.RuleItem(rule))
        }
        for (chunk in splitTabularRowsByRules(tabularRows, spanningRules)) {
            val chunkSegments = chunk.flatten()
            if (chunkSegments.isNotEmpty()) {
                spanItems.add(SpanItem.Text(chunkSegments))
            }
        }
        spanItems.sortWith(
            compareBy<SpanItem> { it.top }
                .thenBy {
                    when (it) {
                        is SpanItem.Text -> 0
                        is SpanItem.FigureItem -> 1
                        is SpanItem.RuleItem -> 2
                    }
                }
                .thenBy { it.left }
        )

        val spanBottoms = spanItems.map { it.bottom }
        val bandCount = spanItems.size + 1
        val bands = Array(bandCount) {
            arrayOf(ArrayList<FlowItem>(), ArrayList<FlowItem>())
        }
        for (segment in remainingNonSpanning) {
            val col = if (segment.centerX < split) 0 else 1
            val bandId = bandFor(segment.top, spanBottoms, bandCount)
            bands[bandId][col].add(FlowItem.Text(segment))
        }
        for (figure in nonSpanningFigures) {
            val centerX = (figure.rect.left + figure.rect.right) * 0.5f
            val col = if (centerX < split) 0 else 1
            val bandId = bandFor(figure.rect.top, spanBottoms, bandCount)
            bands[bandId][col].add(FlowItem.FigureItem(figure))
        }
        for (rule in nonSpanningRules) {
            val centerX = (rule.rect.left + rule.rect.right) * 0.5f
            val col = if (centerX < split) 0 else 1
            val bandId = bandFor(rule.rect.top, spanBottoms, bandCount)
            bands[bandId][col].add(FlowItem.RuleItem(rule))
        }
        return TwoColumnLayout(bands, spanItems)
    }

    private fun crossesColumnSplit(left: Float, right: Float, split: Float): Boolean {
        return left < split - 1f && right > split + 1f
    }

    private fun nearSpanningRadius(fontSize: Float): Float {
        return max(NEAR_SPANNING_MIN_RADIUS_PT, NEAR_SPANNING_FONT_FACTOR * fontSize)
    }

    private fun isVerticallyNear(
        top: Float,
        bottom: Float,
        otherTop: Float,
        otherBottom: Float,
        radius: Float
    ): Boolean {
        val center = (top + bottom) * 0.5f
        val otherCenter = (otherTop + otherBottom) * 0.5f
        if (abs(center - otherCenter) <= radius) return true
        val gap = max(0f, max(top, otherTop) - min(bottom, otherBottom))
        return gap <= radius
    }

    private fun classifySpanningSegments(
        segments: List<Segment>,
        split: Float,
        bands: List<ClosedFloatingPointRange<Float>>
    ): Pair<List<Segment>, List<Segment>> {
        val count = segments.size
        val inBand = BooleanArray(count) { index ->
            bands.isEmpty() || isInBands(segments[index].baseline, bands)
        }
        val spanningFlags = BooleanArray(count)
        for (index in 0 until count) {
            val segment = segments[index]
            if (crossesColumnSplit(segment.left, segment.right, split)) {
                spanningFlags[index] = true
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (index in 0 until count) {
                if (spanningFlags[index] || inBand[index]) continue
                val segment = segments[index]
                val radius = nearSpanningRadius(segment.fontSize)
                for (otherIndex in 0 until count) {
                    if (otherIndex == index) continue
                    if (!spanningFlags[otherIndex] || inBand[otherIndex]) continue
                    val other = segments[otherIndex]
                    if (isVerticallyNear(
                            segment.top,
                            segment.bottom,
                            other.top,
                            other.bottom,
                            radius
                        )
                    ) {
                        spanningFlags[index] = true
                        changed = true
                        break
                    }
                }
            }
        }
        val spanning = ArrayList<Segment>()
        val nonSpanning = ArrayList<Segment>()
        for (index in 0 until count) {
            if (spanningFlags[index]) {
                spanning.add(segments[index])
            } else {
                nonSpanning.add(segments[index])
            }
        }
        return spanning to nonSpanning
    }

    private fun isRectSpanningAcrossColumns(
        rect: Rect,
        split: Float,
        bands: List<ClosedFloatingPointRange<Float>>,
        spanningSegments: List<Segment>,
        crossingRects: List<Rect>
    ): Boolean {
        if (crossesColumnSplit(rect.left, rect.right, split)) return true
        if (bands.isEmpty()) return false
        val centerY = (rect.top + rect.bottom) * 0.5f
        if (isInBands(centerY, bands)) return false
        for (segment in spanningSegments) {
            if (isVerticallyNear(
                    rect.top,
                    rect.bottom,
                    segment.top,
                    segment.bottom,
                    nearSpanningRadius(segment.fontSize)
                )
            ) {
                return true
            }
        }
        val rectRadius = nearSpanningRadius(DEFAULT_FONT_SIZE)
        for (other in crossingRects) {
            if (other === rect) continue
            if (isVerticallyNear(
                    rect.top,
                    rect.bottom,
                    other.top,
                    other.bottom,
                    rectRadius
                )
            ) {
                return true
            }
        }
        return false
    }

    private fun buildTwoColumnBlocks(
        segments: List<Segment>,
        figures: List<Figure>,
        rules: List<Rule>,
        split: Float,
        contentLeft: Float,
        contentRight: Float,
        spaceTwips: Int,
        bands: List<ClosedFloatingPointRange<Float>>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        fallbackPitchRatio: Float? = null
    ): List<DocxBlock> {
        val layout = buildTwoColumnLayout(segments, figures, rules, split, bands)
        val geometry = columnGeometry(contentLeft, contentRight, split, spaceTwips)
        val blocks = ArrayList<DocxBlock>()
        var lastGroupSpan: ChunkSpan? = null
        for (band in layout.bands.indices) {
            val incomingSpan = lastGroupSpan
            val col0 = buildFlowBlocksWithResult(
                layout.bands[band][0],
                contentLeft,
                geometry.leftRightPt,
                pageWidthPt,
                pageHeightPt,
                geometry.leftWidthPt,
                incomingSpan,
                fallbackPitchRatio = fallbackPitchRatio
            )
            val col1 = buildFlowBlocksWithResult(
                layout.bands[band][1],
                geometry.rightLeftPt,
                contentRight,
                pageWidthPt,
                pageHeightPt,
                geometry.rightWidthPt,
                incomingSpan,
                fallbackPitchRatio = fallbackPitchRatio
            )
            if (col0.blocks.isNotEmpty() || col1.blocks.isNotEmpty()) {
                blocks.addAll(col0.blocks)
                blocks.addAll(
                    adjustRightColumnLeadingSpace(
                        col0.blocks,
                        col1.blocks
                    )
                )
                lastGroupSpan = laterChunkSpan(col0.lastSpan, col1.lastSpan)
            }
            if (band < layout.spanItems.size) {
                val spanResult = buildSpanBlocks(
                    layout.spanItems[band],
                    contentLeft,
                    contentRight,
                    pageWidthPt,
                    pageHeightPt,
                    lastGroupSpan,
                    fallbackPitchRatio
                )
                if (spanResult.blocks.isNotEmpty()) {
                    blocks.addAll(spanResult.blocks)
                    lastGroupSpan = spanResult.lastSpan ?: lastGroupSpan
                }
            }
        }
        applyCompactRuleFlags(blocks)
        return blocks
    }

    private fun buildPreservedColumnBlocks(
        layout: TwoColumnLayout,
        split: Float,
        contentLeft: Float,
        contentRight: Float,
        spaceTwips: Int,
        pageWidthPt: Float,
        pageHeightPt: Float,
        fallbackPitchRatio: Float? = null
    ): List<DocxBlock> {
        val blocks = ArrayList<DocxBlock>()
        val geometry = columnGeometry(contentLeft, contentRight, split, spaceTwips)
        var lastGroupSpan: ChunkSpan? = null

        for (band in layout.bands.indices) {
            val incomingSpan = lastGroupSpan
            val col0 = buildFlowBlocksWithResult(
                layout.bands[band][0],
                contentLeft,
                geometry.leftRightPt,
                pageWidthPt,
                pageHeightPt,
                geometry.leftWidthPt,
                incomingSpan,
                fallbackPitchRatio = fallbackPitchRatio
            )
            val col1 = buildFlowBlocksWithResult(
                layout.bands[band][1],
                geometry.rightLeftPt,
                contentRight,
                pageWidthPt,
                pageHeightPt,
                geometry.rightWidthPt,
                incomingSpan,
                fallbackPitchRatio = fallbackPitchRatio
            )
            if (col0.blocks.isNotEmpty() || col1.blocks.isNotEmpty()) {
                val rightBlocks = if (col1.blocks.isNotEmpty()) {
                    val sourceLeadingTwips = sourceColumnLeadingTwips(
                        layout.bands[band][0],
                        layout.bands[band][1],
                        col0.blocks,
                        col1.blocks
                    )
                    adjustRightColumnLeadingSpace(
                        col0.blocks,
                        col1.blocks,
                        sourceLeadingTwips
                    )
                } else {
                    emptyList()
                }
                val gutterTwips = spaceTwips.coerceAtLeast(1)
                val gridWidths = if (geometry.asymmetric) {
                    val contentWidthTwips = ((contentRight - contentLeft) * 20f)
                        .roundToInt()
                        .coerceAtLeast(3)
                    val leftTwips = (geometry.leftWidthPt * 20f)
                        .roundToInt()
                        .coerceAtLeast(1)
                    val rightTwips = (contentWidthTwips - gutterTwips - leftTwips)
                        .coerceAtLeast(1)
                    listOf(leftTwips, gutterTwips, rightTwips)
                } else {
                    val columnTwips = (geometry.leftWidthPt * 20f)
                        .roundToInt()
                        .coerceAtLeast(1)
                    listOf(columnTwips, gutterTwips, columnTwips)
                }
                val row = DocxTableRow(
                    cells = listOf(
                        DocxTableCell(blocks = col0.blocks, widthTwips = gridWidths[0]),
                        DocxTableCell(blocks = emptyList(), widthTwips = gridWidths[1]),
                        DocxTableCell(blocks = rightBlocks, widthTwips = gridWidths[2])
                    )
                )
                blocks.add(
                    DocxBlock.Table(
                        columnWidthsTwips = gridWidths,
                        rows = listOf(row)
                    )
                )
                lastGroupSpan = laterChunkSpan(col0.lastSpan, col1.lastSpan)
            }
            if (band < layout.spanItems.size) {
                val spanResult = buildSpanBlocks(
                    layout.spanItems[band],
                    contentLeft,
                    contentRight,
                    pageWidthPt,
                    pageHeightPt,
                    lastGroupSpan,
                    fallbackPitchRatio = fallbackPitchRatio
                )
                if (spanResult.blocks.isNotEmpty()) {
                    blocks.addAll(spanResult.blocks)
                    lastGroupSpan = spanResult.lastSpan ?: lastGroupSpan
                }
            }
        }
        applyCompactRuleFlags(blocks)
        return blocks
    }

    private data class FlowOrderUnit(
        val sortY: Float,
        val left: Float,
        val order: Int,
        val items: List<FlowItem>
    )

    private data class TabularRowInfo(
        val segments: List<Segment>,
        val leftSegments: List<Segment>,
        val rightSegments: List<Segment>,
        val baseline: Float,
        val top: Float,
        val bottom: Float,
        val fontSize: Float,
        val candidate: Boolean
    )

    private fun rowBaselineThreshold(minFont: Float, maxFont: Float): Float {
        val normalThreshold = max(
            FLOW_ROW_MIN_TOLERANCE_PT,
            FLOW_ROW_BASELINE_FACTOR * maxFont
        )
        if (minFont > 0f && maxFont > minFont * ROW_FONT_RATIO_CAP) {
            return max(
                FLOW_ROW_MIN_TOLERANCE_PT,
                FLOW_ROW_BASELINE_FACTOR * minFont
            )
        }
        return if (minFont > 0f &&
            minFont < VERT_ALIGN_MAX_FONT_RATIO * maxFont
        ) {
            max(normalThreshold, maxFont * SCRIPT_ROW_GAP_FACTOR)
        } else {
            normalThreshold
        }
    }

    private fun <T> groupByBaselineRows(
        items: List<T>,
        baselineOf: (T) -> Float,
        fontSizeOf: (T) -> Float,
        leftOf: (T) -> Float
    ): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.withIndex().sortedWith(
            compareBy<IndexedValue<T>> {
                val baseline = baselineOf(it.value)
                if (baseline.isFinite()) baseline else Float.MAX_VALUE
            }
                .thenBy { leftOf(it.value) }
                .thenBy { it.index }
        )
        val rows = ArrayList<MutableList<IndexedValue<T>>>()
        var rowRefBaseline = 0f
        var rowMinFont = 0f
        var rowMaxFont = 0f
        var hasRow = false
        for (entry in sorted) {
            val baseline = baselineOf(entry.value)
            val font = fontSizeOf(entry.value)
                .takeIf { it.isFinite() && it > 0f } ?: DEFAULT_FONT_SIZE
            if (hasRow) {
                val maxFont = max(font, rowMaxFont)
                val minFont = min(font, rowMinFont)
                val threshold = rowBaselineThreshold(minFont, maxFont)
                if (baseline.isFinite() && rowRefBaseline.isFinite() &&
                    abs(baseline - rowRefBaseline) <= threshold
                ) {
                    rows.last().add(entry)
                    if (font < rowMinFont) rowMinFont = font
                    if (font > rowMaxFont) rowMaxFont = font
                    continue
                }
            }
            rows.add(mutableListOf(entry))
            rowRefBaseline = baseline
            rowMinFont = font
            rowMaxFont = font
            hasRow = true
        }
        return rows.map { row ->
            row.sortedWith(
                compareBy<IndexedValue<T>> { leftOf(it.value) }
                    .thenBy {
                        val baseline = baselineOf(it.value)
                        if (baseline.isFinite()) baseline else Float.MAX_VALUE
                    }
                    .thenBy { it.index }
            ).map { it.value }
        }
    }

    private fun orderSegmentsByBaseline(segments: List<Segment>): List<Segment> {
        if (segments.size <= 1) return segments
        val rows = groupByBaselineRows(
            segments,
            baselineOf = { it.baseline },
            fontSizeOf = { it.fontSize },
            leftOf = { it.left }
        )
        val result = ArrayList<Segment>(segments.size)
        for (row in rows) result.addAll(row)
        return result
    }

    private fun orderFlowItems(items: List<FlowItem>): List<FlowItem> {
        if (items.size <= 1) return items
        val units = ArrayList<FlowOrderUnit>(items.size)
        val textEntries = items.withIndex()
            .filter { it.value is FlowItem.Text }
            .map { IndexedValue(it.index, (it.value as FlowItem.Text)) }
        if (textEntries.isNotEmpty()) {
            val rows = groupByBaselineRows(
                textEntries,
                baselineOf = { it.value.segment.baseline },
                fontSizeOf = { it.value.segment.fontSize },
                leftOf = { it.value.left }
            )
            for (row in rows) {
                if (row.isEmpty()) continue
                val rowItems = row.map { it.value }
                val sortY = rowItems.minOf { it.top }
                val left = rowItems.minOf { it.left }
                val order = row.minOf { it.index }
                units.add(FlowOrderUnit(sortY, left, order, rowItems))
            }
        }
        for (entry in items.withIndex()) {
            if (entry.value is FlowItem.Text) continue
            val item = entry.value
            units.add(FlowOrderUnit(item.top, item.left, entry.index, listOf(item)))
        }
        units.sortWith(
            compareBy<FlowOrderUnit> {
                if (it.sortY.isFinite()) it.sortY else Float.MAX_VALUE
            }
                .thenBy { if (it.left.isFinite()) it.left else Float.MAX_VALUE }
                .thenBy { it.order }
        )
        val result = ArrayList<FlowItem>(items.size)
        for (unit in units) result.addAll(unit.items)
        return result
    }

    private fun detectSpanningTabularRows(
        segments: List<Segment>,
        split: Float
    ): List<List<Segment>> {
        if (segments.isEmpty()) return emptyList()
        val grouped = groupByBaselineRows(
            segments,
            baselineOf = { it.baseline },
            fontSizeOf = { it.fontSize },
            leftOf = { it.left }
        )
        if (grouped.size < TABULAR_BAND_MIN_ROWS) return emptyList()
        val rows = grouped.map { row ->
            val left = ArrayList<Segment>()
            val right = ArrayList<Segment>()
            var crosses = false
            for (segment in row) {
                if (crossesColumnSplit(segment.left, segment.right, split)) {
                    crosses = true
                    break
                }
                if (segment.centerX < split) left.add(segment) else right.add(segment)
            }
            val baselines = row.mapNotNull { it.baseline.takeIf { b -> b.isFinite() } }
            val baseline = if (baselines.isNotEmpty()) {
                baselines.sum() / baselines.size
            } else {
                Float.NaN
            }
            val font = row.maxOfOrNull { segment ->
                segment.fontSize.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_FONT_SIZE
            } ?: DEFAULT_FONT_SIZE
            val top = row.minOf { it.top }
            val bottom = row.maxOf { it.bottom }
            TabularRowInfo(
                segments = row,
                leftSegments = left,
                rightSegments = right,
                baseline = baseline,
                top = top,
                bottom = bottom,
                fontSize = font,
                candidate = !crosses && left.size >= 2 && right.size >= 2
            )
        }
        fun tolerance(a: Segment, b: Segment): Float {
            val font = max(a.fontSize, b.fontSize)
            return max(
                TABULAR_COLUMN_ALIGN_MIN_TOLERANCE_PT,
                TABULAR_COLUMN_ALIGN_FONT_FACTOR * font
            )
        }
        fun sameColumn(a: Segment, b: Segment): Boolean {
            if (!a.left.isFinite() || !a.right.isFinite() ||
                !b.left.isFinite() || !b.right.isFinite()
            ) {
                return false
            }
            val overlap = min(a.right, b.right) - max(a.left, b.left)
            if (overlap > 0f) return true
            val tol = tolerance(a, b)
            return abs(a.left - b.left) <= tol || abs(a.right - b.right) <= tol
        }
        fun columnsMatch(reference: TabularRowInfo, row: TabularRowInfo): Boolean {
            if (reference.leftSegments.size != row.leftSegments.size ||
                reference.rightSegments.size != row.rightSegments.size
            ) {
                return false
            }
            for (index in reference.leftSegments.indices) {
                if (!sameColumn(reference.leftSegments[index], row.leftSegments[index])) {
                    return false
                }
            }
            for (index in reference.rightSegments.indices) {
                if (!sameColumn(reference.rightSegments[index], row.rightSegments[index])) {
                    return false
                }
            }
            return true
        }
        fun rowsAdjacent(previous: TabularRowInfo, current: TabularRowInfo): Boolean {
            val gap = abs(current.baseline - previous.baseline)
            if (!gap.isFinite() || gap <= 0f) return false
            val maxGap = max(
                12f,
                TABULAR_BAND_MAX_ROW_GAP_FACTOR *
                    max(previous.fontSize, current.fontSize)
            )
            return gap <= maxGap
        }
        fun segmentsMatchColumns(cells: List<Segment>, columns: List<Segment>): Boolean {
            if (cells.isEmpty() || cells.size > columns.size) return false
            var colIndex = 0
            for (cell in cells) {
                var matched = false
                while (colIndex < columns.size) {
                    if (sameColumn(cell, columns[colIndex])) {
                        matched = true
                        colIndex++
                        break
                    }
                    colIndex++
                }
                if (!matched) return false
            }
            return true
        }
        fun rowMatchesBandColumns(row: TabularRowInfo, reference: TabularRowInfo): Boolean {
            if (!row.candidate) return false
            return segmentsMatchColumns(row.leftSegments, reference.leftSegments) &&
                segmentsMatchColumns(row.rightSegments, reference.rightSegments)
        }

        val runs = ArrayList<IntRange>()
        var index = 0
        while (index < rows.size) {
            if (!rows[index].candidate) {
                index++
                continue
            }
            var last = index
            var next = index + 1
            while (next < rows.size) {
                val candidate = rows[next]
                if (!candidate.candidate) break
                if (!columnsMatch(rows[index], candidate)) break
                if (!rowsAdjacent(rows[next - 1], candidate)) break
                last = next
                next++
            }
            if (last - index + 1 >= TABULAR_BAND_MIN_ROWS) {
                runs.add(index..last)
            }
            index = if (last >= index) last + 1 else index + 1
        }
        if (runs.isEmpty()) return emptyList()
        val accepted = BooleanArray(rows.size)
        for (run in runs) {
            var start = run.first
            var end = run.last
            val reference = rows[run.first]
            while (start - 1 >= 0) {
                val neighbor = rows[start - 1]
                if (neighbor.baseline >= rows[start].baseline) break
                if (!rowsAdjacent(neighbor, rows[start])) break
                if (!rowMatchesBandColumns(neighbor, reference)) break
                start--
            }
            while (end + 1 < rows.size) {
                val neighbor = rows[end + 1]
                if (neighbor.baseline <= rows[end].baseline) break
                if (!rowsAdjacent(rows[end], neighbor)) break
                if (!rowMatchesBandColumns(neighbor, reference)) break
                end++
            }
            for (rowIndex in start..end) accepted[rowIndex] = true
        }
        val result = ArrayList<List<Segment>>()
        for (rowIndex in rows.indices) {
            if (accepted[rowIndex]) result.add(rows[rowIndex].segments)
        }
        return result
    }

    private fun splitTabularRowsByRules(
        rows: List<List<Segment>>,
        spanningRules: List<Rule>
    ): List<List<List<Segment>>> {
        if (rows.isEmpty()) return emptyList()
        if (spanningRules.isEmpty()) return listOf(rows)
        val chunks = ArrayList<MutableList<List<Segment>>>()
        var current = ArrayList<List<Segment>>()
        for ((index, row) in rows.withIndex()) {
            if (index > 0) {
                val previous = rows[index - 1]
                val previousBottom = previous.maxOfOrNull { it.bottom } ?: Float.NaN
                val nextTop = row.minOfOrNull { it.top } ?: Float.NaN
                val splitHere = spanningRules.any { rule ->
                    val center = (rule.rect.top + rule.rect.bottom) * 0.5f
                    center.isFinite() && previousBottom.isFinite() && nextTop.isFinite() &&
                        center > previousBottom - 1f && center < nextTop + 1f
                }
                if (splitHere && current.isNotEmpty()) {
                    chunks.add(current)
                    current = ArrayList()
                }
            }
            current.add(row)
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    private fun buildFlowBlocksWithResult(
        items: List<FlowItem>,
        contentLeft: Float,
        contentRight: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        maxImageWidthPt: Float,
        incomingSpan: ChunkSpan? = null,
        columnRightEdgePt: Float? = null,
        ruleIndentBounds: Pair<Float, Float>? = contentLeft to contentRight,
        fallbackPitchRatio: Float? = null,
        collapseSideBySideFigures: Boolean = false
    ): FlowBuildResult {
        if (items.isEmpty()) return FlowBuildResult(emptyList(), null)
        val sorted = orderFlowItems(items)
        val blocks = ArrayList<DocxBlock>()
        val pending = ArrayList<Segment>()
        var previousSpan: ChunkSpan? = incomingSpan
        var lastSpan: ChunkSpan? = null

        fun emitChunk(chunkBlocks: List<DocxBlock>, span: ChunkSpan) {
            if (chunkBlocks.isEmpty()) return
            val prev = previousSpan
            val extra = if (prev != null) boundarySpacingTwips(prev, span) else 0
            val adjusted = if (extra > 0) applySpaceBefore(chunkBlocks, extra) else chunkBlocks
            blocks.addAll(adjusted)
            lastSpan = span
            previousSpan = span
        }

        fun flushText() {
            if (pending.isEmpty()) return
            val lines = pending.map { it.toLine() }
            pending.clear()
            val paragraphs = PdfTextLayout.buildParagraphs(
                lines,
                pageWidthPt,
                pageHeightPt,
                contentLeft,
                contentRight,
                columnRightEdgePt,
                fallbackPitchRatio
            )
            if (paragraphs.isEmpty()) return
            val chunkBlocks = paragraphs.map { DocxBlock.Paragraph(it) }
            emitChunk(chunkBlocks, textChunkSpan(lines))
        }

        var itemIndex = 0
        while (itemIndex < sorted.size) {
            val item = sorted[itemIndex]
            if (collapseSideBySideFigures &&
                item is FlowItem.FigureItem &&
                !isAnchoredImage(item.figure.image)
            ) {
                val group = ArrayList<FlowItem.FigureItem>()
                group.add(item)
                var groupTop = item.figure.rect.top
                var groupBottom = item.figure.rect.bottom
                var nextIndex = itemIndex + 1
                while (nextIndex < sorted.size) {
                    val next = sorted[nextIndex]
                    if (next !is FlowItem.FigureItem ||
                        isAnchoredImage(next.figure.image)
                    ) {
                        break
                    }
                    val nextRect = next.figure.rect
                    val nextHeight = nextRect.bottom - nextRect.top
                    val groupHeight = groupBottom - groupTop
                    val overlap = min(groupBottom, nextRect.bottom) -
                        max(groupTop, nextRect.top)
                    val minHeight = min(groupHeight, nextHeight)
                    val horizDisjoint = group.all { member ->
                        val mr = member.figure.rect
                        nextRect.left >= mr.right - 2f ||
                            nextRect.right <= mr.left + 2f
                    }
                    if (minHeight <= 0f || overlap < 0.5f * minHeight ||
                        !horizDisjoint
                    ) {
                        break
                    }
                    group.add(next)
                    groupTop = min(groupTop, nextRect.top)
                    groupBottom = max(groupBottom, nextRect.bottom)
                    nextIndex++
                }
                if (group.size >= 2) {
                    flushText()
                    val bandHeightTwips = ((groupBottom - groupTop) * 20f)
                        .roundToInt().coerceAtLeast(1)
                    val spacer = DocxBlock.Paragraph(
                        DocxParagraph(
                            runs = emptyList(),
                            lineSpacingTwips = bandHeightTwips,
                            lineSpacingRule = DocxLineRule.EXACT
                        )
                    )
                    val anchors = group.map { member ->
                        val rect = member.figure.rect
                        val image = member.figure.image
                        val widthTwips = ((rect.right - rect.left) * 20f)
                            .roundToInt().coerceAtLeast(1)
                        val heightTwips = ((rect.bottom - rect.top) * 20f)
                            .roundToInt().coerceAtLeast(1)
                        DocxBlock.Image(
                            image.copy(
                                widthEmu = widthTwips.toLong() * 635L,
                                heightEmu = heightTwips.toLong() * 635L,
                                anchorXTwips = (rect.left * 20f).roundToInt(),
                                anchorYTwips = (rect.top * 20f).roundToInt(),
                                keepNext = false,
                                spaceBeforeTwips = 0,
                                indentLeftTwips = null
                            )
                        )
                    }
                    emitChunk(
                        listOf(spacer) + anchors,
                        ChunkSpan.Rect(groupTop, groupBottom)
                    )
                    itemIndex = nextIndex
                    continue
                }
            }
            when (item) {
                is FlowItem.Text -> pending.add(item.segment)
                is FlowItem.FigureItem -> {
                    flushText()
                    val sourceImage = inlineFigureImage(item.figure, contentLeft)
                    val block = scaleImageBlock(sourceImage, maxImageWidthPt)
                    emitChunk(
                        listOf(block),
                        ChunkSpan.Rect(
                            item.figure.rect.top,
                            figureChunkBottom(
                                item.figure.rect,
                                item.figure.image,
                                block.image
                            )
                        )
                    )
                }
                is FlowItem.RuleItem -> {
                    flushText()
                    val block = toRuleBlock(item.rule, ruleIndentBounds)
                    emitChunk(
                        listOf(block),
                        ChunkSpan.Rect(item.rule.rect.top, item.rule.rect.bottom)
                    )
                }
            }
            itemIndex++
        }
        flushText()
        applyCaptionKeepNext(blocks)
        applyCompactRuleFlags(blocks)
        return FlowBuildResult(blocks, lastSpan)
    }

    private fun applyCompactRuleFlags(blocks: MutableList<DocxBlock>) {
        for (index in blocks.indices) {
            val rule = blocks[index] as? DocxBlock.Rule ?: continue
            if (rule.compact) continue
            if (isTabbedRowNeighbor(blocks, index, -1) &&
                isTabbedRowNeighbor(blocks, index, 1)
            ) {
                blocks[index] = rule.copy(compact = true, spaceBeforeTwips = 0)
            }
        }
    }

    private fun isTabbedRowNeighbor(
        blocks: List<DocxBlock>,
        index: Int,
        step: Int
    ): Boolean {
        var neighborIndex = index + step
        while (neighborIndex in blocks.indices) {
            val neighbor = blocks[neighborIndex]
            if (neighbor is DocxBlock.ColumnBreak || neighbor is DocxBlock.ColumnsStart) {
                neighborIndex += step
                continue
            }
            return isTabbedBlockBoundary(neighbor, step)
        }
        return false
    }

    private fun isTabbedBlockBoundary(block: DocxBlock, step: Int): Boolean {
        return when (block) {
            is DocxBlock.Paragraph -> isTabbedRowParagraph(block.paragraph)
            is DocxBlock.Table -> {
                val rows = if (step < 0) block.rows.asReversed() else block.rows
                for (row in rows) {
                    val cells = if (step < 0) row.cells.asReversed() else row.cells
                    for (cell in cells) {
                        val boundary = cellBoundaryBlock(cell.blocks, step)
                        if (boundary != null) {
                            return isTabbedBlockBoundary(boundary, step)
                        }
                    }
                }
                false
            }
            else -> false
        }
    }

    private fun cellBoundaryBlock(blocks: List<DocxBlock>, step: Int): DocxBlock? {
        val ordered = if (step < 0) blocks.asReversed() else blocks
        for (block in ordered) {
            if (block is DocxBlock.ColumnsStart || block is DocxBlock.ColumnBreak) continue
            return block
        }
        return null
    }

    private fun isTabbedRowParagraph(paragraph: DocxParagraph): Boolean {
        return paragraph.tabStopsTwips.isNotEmpty() ||
            paragraph.runs.any { it.text.contains('\t') }
    }

    private fun buildSpanBlocks(
        span: SpanItem,
        contentLeft: Float,
        contentRight: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        incomingSpan: ChunkSpan? = null,
        fallbackPitchRatio: Float? = null
    ): FlowBuildResult {
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(1f)
        return when (span) {
            is SpanItem.Text -> {
                val items = ArrayList<FlowItem>(span.segments.size)
                for (segment in span.segments) items.add(FlowItem.Text(segment))
                buildFlowBlocksWithResult(
                    items,
                    contentLeft,
                    contentRight,
                    pageWidthPt,
                    pageHeightPt,
                    contentWidth,
                    incomingSpan,
                    fallbackPitchRatio = fallbackPitchRatio
                )
            }
            is SpanItem.FigureItem -> {
                val block = scaleImageBlock(
                    inlineFigureImage(span.figure, contentLeft),
                    contentWidth
                )
                val spanBox = ChunkSpan.Rect(
                    span.figure.rect.top,
                    figureChunkBottom(
                        span.figure.rect,
                        span.figure.image,
                        block.image
                    )
                )
                FlowBuildResult(
                    applyIncomingSpanSpacing(listOf(block), incomingSpan, spanBox),
                    spanBox
                )
            }
            is SpanItem.RuleItem -> {
                val spanBox = ChunkSpan.Rect(span.rule.rect.top, span.rule.rect.bottom)
                val block = toRuleBlock(span.rule, contentLeft to contentRight)
                FlowBuildResult(
                    applyIncomingSpanSpacing(listOf(block), incomingSpan, spanBox),
                    spanBox
                )
            }
        }
    }

    private fun isAnchoredImage(image: DocxImage): Boolean {
        return image.anchorXTwips != null && image.anchorYTwips != null
    }

    private fun inlineFigureImage(figure: Figure, contentLeft: Float): DocxImage {
        val image = figure.image
        if (image.anchorXTwips != null || image.anchorYTwips != null) {
            return image.copy(indentLeftTwips = null)
        }
        if (!contentLeft.isFinite() || !figure.rect.left.isFinite()) return image
        val indentTwips = ((figure.rect.left - contentLeft) * 20f).roundToInt()
        return image.copy(indentLeftTwips = indentTwips)
    }

    private fun columnImageWidthPt(
        contentLeft: Float,
        contentRight: Float,
        spaceTwips: Int
    ): Float {
        val contentWidth = contentRight - contentLeft
        val columnWidth = (contentWidth - spaceTwips / 20f) / 2f
        return columnWidth.coerceAtLeast(MIN_COLUMN_IMAGE_WIDTH_PT)
    }

    private fun columnGeometry(
        contentLeft: Float,
        contentRight: Float,
        split: Float,
        spaceTwips: Int
    ): ColumnGeometry {
        val contentWidth = contentRight - contentLeft
        val gutter = spaceTwips / 20f
        val equalWidth = columnImageWidthPt(contentLeft, contentRight, spaceTwips)
        val center = (contentLeft + contentRight) / 2f
        val asymmetric = split.isFinite() &&
            contentWidth > 0f &&
            abs(split - center) > contentWidth * 0.10f
        if (!asymmetric) {
            return ColumnGeometry(
                leftWidthPt = equalWidth,
                rightWidthPt = equalWidth,
                leftRightPt = contentLeft + equalWidth,
                rightLeftPt = contentRight - equalWidth,
                asymmetric = false
            )
        }
        val leftWidth = (split - contentLeft - gutter / 2f)
            .coerceAtLeast(MIN_COLUMN_IMAGE_WIDTH_PT)
        val rightWidth = (contentRight - split - gutter / 2f)
            .coerceAtLeast(MIN_COLUMN_IMAGE_WIDTH_PT)
        return ColumnGeometry(
            leftWidthPt = leftWidth,
            rightWidthPt = rightWidth,
            leftRightPt = contentLeft + leftWidth,
            rightLeftPt = contentRight - rightWidth,
            asymmetric = true
        )
    }

    private fun figureChunkBottom(
        rect: Rect,
        sourceImage: DocxImage,
        renderedImage: DocxImage
    ): Float {
        if (renderedImage.heightEmu >= sourceImage.heightEmu) return rect.bottom
        val scaledHeightPt = (renderedImage.heightEmu.toDouble() / EMU_PER_POINT).toFloat()
        val sourceHeightPt = rect.bottom - rect.top
        if (!scaledHeightPt.isFinite() || !sourceHeightPt.isFinite()) return rect.bottom
        if (scaledHeightPt >= sourceHeightPt) return rect.bottom
        return rect.top + scaledHeightPt - SCALED_FIGURE_BOTTOM_PAD_PT
    }

    private fun scaleImageBlock(image: DocxImage, maxWidthPt: Float): DocxBlock.Image {
        if (!maxWidthPt.isFinite() || maxWidthPt <= 0f) return DocxBlock.Image(image)
        val maxWidthEmu = (maxWidthPt.toDouble() * EMU_PER_POINT).toLong()
        if (maxWidthEmu <= 0L || image.widthEmu <= maxWidthEmu) return DocxBlock.Image(image)
        val scale = maxWidthEmu.toDouble() / image.widthEmu.toDouble()
        val scaledHeight = max(1L, (image.heightEmu.toDouble() * scale).toLong())
        return DocxBlock.Image(
            image.copy(
                widthEmu = maxWidthEmu,
                heightEmu = scaledHeight
            )
        )
    }

    private fun applyCaptionKeepNext(blocks: MutableList<DocxBlock>): List<DocxBlock> {
        for (index in blocks.indices) {
            val block = blocks[index]
            if (block !is DocxBlock.Image || block.image.keepNext) continue
            var nextIndex = index + 1
            while (nextIndex < blocks.size && blocks[nextIndex] is DocxBlock.Rule) {
                nextIndex++
            }
            val next = blocks.getOrNull(nextIndex)
            if (next is DocxBlock.Paragraph && isCaptionText(paragraphBlockText(next.paragraph))) {
                blocks[index] = DocxBlock.Image(block.image.copy(keepNext = true))
            }
        }
        return blocks
    }

    private fun paragraphBlockText(paragraph: DocxParagraph): String {
        return paragraph.runs.joinToString("") { it.text }
    }

    private fun isCaptionText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.isNotEmpty() && CAPTION_REGEX.containsMatchIn(trimmed)
    }

    private fun computePagePitchRatio(
        segments: List<Segment>,
        split: Float?
    ): Float? {
        val ratios = ArrayList<Float>()
        fun collectColumn(column: List<Segment>) {
            if (column.size < 2) return
            val sorted = column.sortedWith(
                compareBy<Segment> { it.baseline }.thenBy { it.left }
            )
            for (index in 1 until sorted.size) {
                val previous = sorted[index - 1]
                val current = sorted[index]
                val diff = current.baseline - previous.baseline
                if (!diff.isFinite() ||
                    diff < PAGE_PITCH_MIN_PT ||
                    diff > PAGE_PITCH_MAX_PT
                ) {
                    continue
                }
                val maxFont = max(previous.fontSize, current.fontSize)
                if (!maxFont.isFinite() || maxFont <= 0f) continue
                val ratio = diff / maxFont
                if (ratio.isFinite() && ratio > 0f) ratios.add(ratio)
            }
        }
        if (split == null) {
            collectColumn(segments)
        } else {
            collectColumn(segments.filter { it.centerX < split })
            collectColumn(segments.filter { it.centerX >= split })
        }
        if (ratios.size < PAGE_PITCH_MIN_SAMPLES) return null
        ratios.sort()
        val mid = ratios.size / 2
        return if (ratios.size % 2 == 1) {
            ratios[mid]
        } else {
            (ratios[mid - 1] + ratios[mid]) / 2f
        }.takeIf { it.isFinite() && it > 0f }
    }

    private fun computeColumnSpaceTwips(
        segments: List<Segment>,
        split: Float,
        bands: List<ClosedFloatingPointRange<Float>>
    ): Int {
        val bandSegments = if (bands.isNotEmpty()) {
            segments.filter { isInBands(it.baseline, bands) }
        } else {
            emptyList()
        }
        val gutter = if (bandSegments.isNotEmpty()) {
            gutterFromSegments(bandSegments, split)
                ?: gutterFromSegments(segments, split)
                ?: 24f
        } else {
            gutterFromSegments(segments, split) ?: 24f
        }
        return (gutter * 20f).roundToInt().coerceIn(120, 960)
    }

    private fun gutterFromSegments(segments: List<Segment>, split: Float): Float? {
        val leftRights = ArrayList<Float>()
        val rightLefts = ArrayList<Float>()
        for (segment in segments) {
            if (segment.left < split - 1f && segment.right > split + 1f) continue
            if (segment.centerX < split) {
                if (segment.right.isFinite()) leftRights.add(segment.right)
            } else {
                if (segment.left.isFinite()) rightLefts.add(segment.left)
            }
        }
        if (leftRights.isEmpty() || rightLefts.isEmpty()) return null
        leftRights.sort()
        rightLefts.sort()
        val leftRight = upperEdgeQuantileValue(leftRights, 0.97f)
        val rightLeft = lowerEdgeQuantileValue(rightLefts, 0.03f)
        val rawGutter = rightLeft - leftRight
        return if (rawGutter.isFinite()) rawGutter.coerceIn(6f, 48f) else null
    }

    private fun upperEdgeQuantileValue(sorted: List<Float>, fraction: Float): Float {
        if (sorted.isEmpty()) return Float.NaN
        if (sorted.size == 1) return sorted[0]
        val drop = max(1, floor(sorted.size * (1f - fraction)).toInt())
        val index = (sorted.size - 1 - drop).coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private fun lowerEdgeQuantileValue(sorted: List<Float>, fraction: Float): Float {
        if (sorted.isEmpty()) return Float.NaN
        if (sorted.size <= 2) return sorted[0]
        val index = max(1, floor(sorted.size * fraction).toInt())
            .coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private fun toRuleBlock(
        rule: Rule,
        indentBounds: Pair<Float, Float>? = null
    ): DocxBlock.Rule {
        var indentLeft = 0
        var indentRight = 0
        if (indentBounds != null) {
            val contentLeft = indentBounds.first
            val contentRight = indentBounds.second
            if (contentLeft.isFinite() && contentRight.isFinite() &&
                contentRight > contentLeft &&
                rule.rect.left.isFinite() && rule.rect.right.isFinite()
            ) {
                indentLeft = ((rule.rect.left - contentLeft) * 20f)
                    .roundToInt()
                indentRight = ((contentRight - rule.rect.right) * 20f)
                    .roundToInt()
                // Keep tiny positive insets as full-width rules, but preserve
                // signed negative indents so rules extending past the text
                // column keep their source horizontal extent.
                if (indentLeft in 1 until RULE_MIN_INDENT_TWIPS) indentLeft = 0
                if (indentRight in 1 until RULE_MIN_INDENT_TWIPS) indentRight = 0
                val contentWidthTwips = ((contentRight - contentLeft) * 20f)
                    .roundToInt()
                    .coerceAtLeast(0)
                if (indentLeft + indentRight > contentWidthTwips) {
                    if (indentLeft >= contentWidthTwips) {
                        indentLeft = contentWidthTwips
                        indentRight = 0
                    } else {
                        indentRight = contentWidthTwips - indentLeft
                    }
                }
            }
        }
        return DocxBlock.Rule(
            thicknessPt = rule.thicknessPt.coerceIn(
                RULE_MIN_THICKNESS_PT,
                RULE_MAX_THICKNESS_PT
            ),
            indentLeftTwips = indentLeft,
            indentRightTwips = indentRight
        )
    }

    private fun bandFor(top: Float, spanBottoms: List<Float>, bandCount: Int): Int {
        var bandId = 0
        for (bottom in spanBottoms) {
            if (bottom <= top + 1.5f) bandId++
        }
        return bandId.coerceIn(0, bandCount - 1)
    }

    private fun laterChunkSpan(a: ChunkSpan?, b: ChunkSpan?): ChunkSpan? {
        if (a == null) return b
        if (b == null) return a
        return if (a.bottom >= b.bottom) a else b
    }

    private fun applyIncomingSpanSpacing(
        chunkBlocks: List<DocxBlock>,
        incomingSpan: ChunkSpan?,
        chunkSpan: ChunkSpan
    ): List<DocxBlock> {
        if (chunkBlocks.isEmpty() || incomingSpan == null) return chunkBlocks
        val extra = boundarySpacingTwips(incomingSpan, chunkSpan)
        return if (extra > 0) applySpaceBefore(chunkBlocks, extra) else chunkBlocks
    }

    private fun boundarySpacingTwips(previous: ChunkSpan, next: ChunkSpan): Int {
        if (previous is ChunkSpan.Text && next is ChunkSpan.Text) {
            return textBoundarySpacingTwips(previous, next)
        }
        if (!previous.bottom.isFinite() || !next.top.isFinite()) return 0
        if (previous is ChunkSpan.Text && next is ChunkSpan.Rect) {
            if (!previous.lastBaseline.isFinite() || !previous.linePitchPt.isFinite()) return 0
            val gap = next.top - previous.lastBaseline -
                TEXT_DESCENT_FACTOR * previous.linePitchPt
            if (!gap.isFinite()) return 0
            return (max(0f, gap) * 20f).roundToInt()
                .coerceIn(0, MAX_CHUNK_RECT_SPACE_TWIPS)
        }
        if (previous is ChunkSpan.Rect && next is ChunkSpan.Text) {
            if (!next.firstBaseline.isFinite() || !next.linePitchPt.isFinite()) return 0
            val gap = next.firstBaseline - previous.bottom -
                TEXT_ASCENT_FACTOR * next.linePitchPt
            if (!gap.isFinite()) return 0
            return (max(0f, gap) * 20f).roundToInt()
                .coerceIn(0, MAX_CHUNK_RECT_SPACE_TWIPS)
        }
        val rawGap = next.top - previous.bottom
        if (!rawGap.isFinite() || rawGap <= CHUNK_RECT_MIN_GAP_PT) return 0
        if (rawGap > CHUNK_RECT_MAX_GAP_PT) return MAX_CHUNK_RECT_SPACE_TWIPS
        // Rect boundaries include a little inherent vertical padding in the
        // source geometry; subtract it before converting the gap to spacing.
        val gap = max(0f, rawGap - RECT_BOUNDARY_BIAS_PT)
        return (gap * 20f).roundToInt().coerceIn(0, MAX_CHUNK_RECT_SPACE_TWIPS)
    }

    private fun textBoundarySpacingTwips(
        previous: ChunkSpan.Text,
        next: ChunkSpan.Text
    ): Int {
        if (previous.isMonospace && next.isMonospace) return 0
        if (!previous.lastBaseline.isFinite() || !next.firstBaseline.isFinite()) return 0
        val gap = next.firstBaseline - previous.lastBaseline
        if (!gap.isFinite() || gap <= TEXT_BOUNDARY_MIN_GAP_PT ||
            gap >= TEXT_BOUNDARY_MAX_GAP_PT
        ) {
            return 0
        }
        val expected = max(previous.lastFontSize, next.firstFontSize) * LINE_HEIGHT_FACTOR
        val extra = gap - expected
        if (!extra.isFinite() || extra <= TEXT_BOUNDARY_MIN_EXTRA_PT) return 0
        return (extra * 20f).roundToInt().coerceAtMost(MAX_TEXT_BOUNDARY_SPACE_TWIPS)
    }

    private fun capLeadingSpaceBefore(blocks: List<DocxBlock>, maxTwips: Int): List<DocxBlock> {
        if (blocks.isEmpty()) return blocks
        val first = blocks[0]
        val updated = when (first) {
            is DocxBlock.Paragraph -> {
                val paragraph = first.paragraph
                if (paragraph.spaceBeforeTwips <= maxTwips) {
                    first
                } else {
                    DocxBlock.Paragraph(
                        paragraph.copy(spaceBeforeTwips = maxTwips)
                    )
                }
            }
            is DocxBlock.Image -> {
                if (first.image.spaceBeforeTwips <= maxTwips) {
                    first
                } else {
                    DocxBlock.Image(first.image.copy(spaceBeforeTwips = maxTwips))
                }
            }
            is DocxBlock.Rule -> {
                if (first.spaceBeforeTwips <= maxTwips) {
                    first
                } else {
                    first.copy(spaceBeforeTwips = maxTwips)
                }
            }
            else -> first
        }
        if (updated === first) return blocks
        val result = ArrayList<DocxBlock>(blocks.size)
        result.add(updated)
        for (index in 1 until blocks.size) result.add(blocks[index])
        return result
    }

    private fun adjustRightColumnLeadingSpace(
        col0Blocks: List<DocxBlock>,
        col1Blocks: List<DocxBlock>,
        sourceLeadingTwips: Int = 0
    ): List<DocxBlock> {
        val headingGapTwips = headingColumnLeadingSpaceTwips(col0Blocks, col1Blocks)
        if (headingGapTwips > 0) {
            return setFirstBlockSpaceBefore(col1Blocks, headingGapTwips)
        }
        if (sourceLeadingTwips > 0) {
            return setFirstBlockSpaceBefore(col1Blocks, sourceLeadingTwips)
        }
        return capLeadingSpaceBefore(col1Blocks, MAX_RIGHT_COLUMN_LEADING_SPACE_TWIPS)
    }

    private fun sourceColumnLeadingTwips(
        col0Items: List<FlowItem>,
        col1Items: List<FlowItem>,
        col0Blocks: List<DocxBlock>,
        col1Blocks: List<DocxBlock>
    ): Int {
        if (col0Blocks.firstOrNull() !is DocxBlock.Paragraph) return 0
        if (col1Blocks.firstOrNull() !is DocxBlock.Paragraph) return 0
        val col0Baseline = firstTextBaseline(col0Items) ?: return 0
        val col1Baseline = firstTextBaseline(col1Items) ?: return 0
        val diff = col1Baseline - col0Baseline
        if (!diff.isFinite() || diff <= RIGHT_COLUMN_SOURCE_LEADING_MIN_PT) return 0
        return (diff * 20f).roundToInt().coerceAtLeast(0)
    }

    private fun firstTextBaseline(items: List<FlowItem>): Float? {
        val sorted = items.sortedWith(
            compareBy<FlowItem> { it.top }.thenBy { it.left }
        )
        for (item in sorted) {
            if (item !is FlowItem.Text) continue
            val baseline = item.segment.baseline
            if (baseline.isFinite()) return baseline
        }
        return null
    }

    private fun headingColumnLeadingSpaceTwips(
        col0Blocks: List<DocxBlock>,
        col1Blocks: List<DocxBlock>
    ): Int {
        val col0Paragraph = (col0Blocks.firstOrNull() as? DocxBlock.Paragraph)?.paragraph
            ?: return 0
        if (col0Paragraph.spaceBeforeTwips < SPAN_HEADING_MIN_SPACE_BEFORE_TWIPS) return 0
        val col1Paragraph = col1Blocks
            .firstOrNull { it is DocxBlock.Paragraph } as? DocxBlock.Paragraph ?: return 0
        val prevSize = col0Paragraph.runs
            .firstOrNull { it.text.isNotBlank() }?.sizePt ?: return 0
        val nextSize = col1Paragraph.paragraph.runs
            .firstOrNull { it.text.isNotBlank() }?.sizePt ?: return 0
        if (!prevSize.isFinite() || !nextSize.isFinite() || nextSize <= 0f) return 0
        if (prevSize <= nextSize + 0.5f) return 0
        val gapPt = (prevSize * 1.104f) - (nextSize * 1.107f)
        return (gapPt * 20f).roundToInt()
            .coerceIn(0, SPAN_HEADING_MAX_LEADING_SPACE_TWIPS)
    }

    private fun setFirstBlockSpaceBefore(
        blocks: List<DocxBlock>,
        twips: Int
    ): List<DocxBlock> {
        if (blocks.isEmpty()) return blocks
        val first = blocks[0]
        val updated = when (first) {
            is DocxBlock.Paragraph ->
                DocxBlock.Paragraph(first.paragraph.copy(spaceBeforeTwips = twips))
            is DocxBlock.Image ->
                DocxBlock.Image(first.image.copy(spaceBeforeTwips = twips))
            is DocxBlock.Rule -> first.copy(spaceBeforeTwips = twips)
            else -> first
        }
        if (updated === first) return blocks
        val result = ArrayList<DocxBlock>(blocks.size)
        result.add(updated)
        for (index in 1 until blocks.size) result.add(blocks[index])
        return result
    }

    private fun applySpaceBefore(blocks: List<DocxBlock>, extraTwips: Int): List<DocxBlock> {
        if (extraTwips <= 0 || blocks.isEmpty()) return blocks
        val first = blocks[0]
        val updated = when (first) {
            is DocxBlock.Paragraph -> {
                val paragraph = first.paragraph
                DocxBlock.Paragraph(
                    paragraph.copy(spaceBeforeTwips = paragraph.spaceBeforeTwips + extraTwips)
                )
            }
            is DocxBlock.Image -> DocxBlock.Image(first.image.copy(spaceBeforeTwips = extraTwips))
            is DocxBlock.Rule -> first.copy(spaceBeforeTwips = extraTwips)
            else -> first
        }
        if (updated === first) return blocks
        val result = ArrayList<DocxBlock>(blocks.size)
        result.add(updated)
        for (index in 1 until blocks.size) result.add(blocks[index])
        return result
    }

    private fun textChunkSpan(lines: List<PdfTextLine>): ChunkSpan.Text {
        val first = lines.first()
        val last = lines.last()
        val firstFontSize = safeFontSize(first.fontSizePt)
        val lastFontSize = safeFontSize(last.fontSizePt)
        val firstBaseline = safeBaseline(first, firstFontSize)
        val lastBaseline = safeBaseline(last, lastFontSize)
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (line in lines) {
            val fontSize = safeFontSize(line.fontSizePt)
            val baseline = safeBaseline(line, fontSize)
            val lineTop = if (line.topY.isFinite()) min(line.topY, baseline) else baseline - fontSize
            val lineBottom = if (line.bottomY.isFinite()) max(line.bottomY, baseline) else baseline
            if (lineTop < top) top = lineTop
            if (lineBottom > bottom) bottom = lineBottom
        }
        val safeTop = if (top.isFinite()) top else firstBaseline - firstFontSize
        val safeBottom = if (bottom.isFinite()) bottom else lastBaseline
        var monoChars = 0
        var nonMonoChars = 0
        for (line in lines) {
            for (run in line.runs) {
                val count = run.text.count { !it.isWhitespace() }
                if (count == 0) continue
                if (isMonospaceRun(run)) {
                    monoChars += count
                } else {
                    nonMonoChars += count
                }
            }
        }
        val isMonospace = monoChars > 0 && monoChars > nonMonoChars
        return ChunkSpan.Text(
            top = safeTop,
            bottom = safeBottom,
            firstBaseline = firstBaseline,
            lastBaseline = lastBaseline,
            firstFontSize = firstFontSize,
            lastFontSize = lastFontSize,
            linePitchPt = estimateLinePitch(lines, firstFontSize, lastFontSize),
            isMonospace = isMonospace
        )
    }

    private fun estimateLinePitch(
        lines: List<PdfTextLine>,
        firstFontSize: Float,
        lastFontSize: Float
    ): Float {
        if (lines.size >= 2) {
            val diffs = ArrayList<Float>(lines.size - 1)
            for (index in 1 until lines.size) {
                val previous = lines[index - 1]
                val current = lines[index]
                val prevFont = safeFontSize(previous.fontSizePt)
                val curFont = safeFontSize(current.fontSizePt)
                val prevBaseline = safeBaseline(previous, prevFont)
                val curBaseline = safeBaseline(current, curFont)
                val diff = curBaseline - prevBaseline
                if (!diff.isFinite() || diff <= 0f) continue
                val font = max(prevFont, curFont)
                if (diff <= max(1.5f, 0.35f * font)) continue
                val maxSample = font * LINE_PITCH_SAMPLE_MAX_FACTOR
                if (diff > maxSample) continue
                diffs.add(diff.coerceAtMost(maxSample))
            }
            if (diffs.isNotEmpty()) {
                diffs.sort()
                val mid = diffs.size / 2
                val median = if (diffs.size % 2 == 1) {
                    diffs[mid]
                } else {
                    (diffs[mid - 1] + diffs[mid]) / 2f
                }
                if (median.isFinite() && median > 0f) return median
            }
        }
        val fallbackFont = max(firstFontSize, lastFontSize)
        return fallbackFont * LINE_PITCH_FALLBACK_FACTOR
    }

    private fun safeFontSize(value: Float): Float {
        return if (value.isFinite() && value > 0f) value else DEFAULT_FONT_SIZE
    }

    private fun safeBaseline(line: PdfTextLine, fontSize: Float): Float {
        if (line.baselineY.isFinite()) return line.baselineY
        if (line.bottomY.isFinite()) return line.bottomY
        if (line.topY.isFinite()) return line.topY + fontSize
        return 0f
    }

    private fun buildRotatedParagraphs(words: List<Word>): List<DocxParagraph> {
        if (words.isEmpty()) return emptyList()
        val groups = ArrayList<MutableList<IndexedValue<Word>>>()
        for ((index, word) in words.withIndex()) {
            var target: MutableList<IndexedValue<Word>>? = null
            for (group in groups) {
                if (group.any { sameRotatedLine(it.value, word) }) {
                    target = group
                    break
                }
            }
            if (target == null) {
                target = ArrayList()
                groups.add(target)
            }
            target.add(IndexedValue(index, word))
        }
        groups.sortBy { group -> group.minOf { it.index } }
        val paragraphs = ArrayList<DocxParagraph>(groups.size)
        for (group in groups) {
            val sorted = group.sortedBy { it.index }.map { it.value }
            val runs = ArrayList<DocxRun>()
            var maxFont = 0f
            for (word in sorted) {
                if (word.run.text.isBlank()) continue
                val run = word.run.copy(vertAlign = null, positionHalfPoints = null)
                val previousRun = runs.lastOrNull { it.text.isNotEmpty() }
                val previousChar = previousRun?.text?.lastOrNull()
                val nextChar = run.text.firstOrNull()
                if (previousChar != null && nextChar != null &&
                    !previousChar.isWhitespace() && !nextChar.isWhitespace()
                ) {
                    appendStyledText(runs, " ", run)
                }
                appendStyledText(runs, run.text, run)
                if (word.fontSize > maxFont) maxFont = word.fontSize
            }
            if (runs.isEmpty()) continue
            val font = if (maxFont.isFinite() && maxFont > 0f) maxFont else DEFAULT_FONT_SIZE
            paragraphs.add(
                DocxParagraph(
                    runs = runs,
                    alignment = DocxAlignment.LEFT,
                    spaceBeforeTwips = 0,
                    spaceAfterTwips = 0,
                    lineSpacingTwips = (font * 20f * LINE_PITCH_FALLBACK_FACTOR)
                        .roundToInt()
                        .coerceAtLeast(1),
                    lineSpacingRule = DocxLineRule.EXACT,
                    keepLines = false,
                    wrappedLineCount = 0
                )
            )
        }
        return paragraphs
    }

    private fun sameRotatedLine(a: Word, b: Word): Boolean {
        if (!a.rotated || !b.rotated) return false
        val aWidth = a.right - a.left
        val aHeight = a.bottom - a.top
        val bWidth = b.right - b.left
        val bHeight = b.bottom - b.top
        if (!aWidth.isFinite() || !aHeight.isFinite() ||
            !bWidth.isFinite() || !bHeight.isFinite()
        ) {
            return false
        }
        val maxFont = max(a.fontSize, b.fontSize).coerceAtLeast(1f)
        val gapLimit = max(
            ROTATED_LINE_MIN_GAP_PT,
            maxFont * ROTATED_LINE_MAX_GAP_FACTOR
        )
        val aVertical = aHeight >= aWidth
        val bVertical = bHeight >= bWidth
        if (aVertical && bVertical) {
            val overlap = min(a.right, b.right) - max(a.left, b.left)
            if (overlap <= 0f) return false
            val gap = max(a.top, b.top) - min(a.bottom, b.bottom)
            return gap <= gapLimit
        }
        if (!aVertical && !bVertical) {
            val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
            if (overlap <= 0f) return false
            val gap = max(a.left, b.left) - min(a.right, b.right)
            return gap <= gapLimit
        }
        return false
    }

    private fun sanitizeWords(words: List<PdfWord>): List<Word> {
        val result = ArrayList<Word>(words.size)
        var previousBaseline: Float? = null
        var previousRight: Float? = null
        for (raw in words) {
            val rawText = raw.run.text
            if (rawText.isBlank()) continue
            val cleanedText = rawText.trim()
            val run = raw.run.copy(text = cleanedText)

            val runFontSize = run.sizePt
                ?.takeIf { it.isFinite() && it > 0f } ?: 0f
            val fontSize = when {
                raw.fontSizePt.isFinite() && raw.fontSizePt > 0f -> raw.fontSizePt
                runFontSize > 0f -> runFontSize
                else -> DEFAULT_FONT_SIZE
            }
            val baseline = if (raw.baselineY.isFinite()) {
                raw.baselineY
            } else {
                previousBaseline?.let { it + fontSize * LINE_HEIGHT_FACTOR } ?: fontSize
            }

            var left = raw.leftPt
            var right = raw.rightPt
            if (!left.isFinite()) {
                left = previousRight?.let { it + fontSize } ?: 0f
                if (!right.isFinite()) {
                    right = left + cleanedText.length.coerceAtLeast(1) * 0.5f * fontSize
                }
            }
            if (!right.isFinite()) right = left
            if (right < left) {
                val swap = left
                left = right
                right = swap
            }
            if (!left.isFinite() || !right.isFinite()) continue

            val top = if (raw.topY.isFinite()) min(raw.topY, baseline) else baseline - fontSize
            val bottom = if (raw.bottomY.isFinite()) max(raw.bottomY, baseline) else baseline
            result.add(
                Word(
                    run = run,
                    left = left,
                    right = right,
                    baseline = baseline,
                    top = top,
                    bottom = bottom,
                    fontSize = fontSize,
                    rotated = raw.rotated
                )
            )
            previousBaseline = baseline
            previousRight = right
        }
        return result
    }

    private fun sanitizeFigures(figures: List<PdfRectBox>): List<Rect> {
        val result = ArrayList<Rect>(figures.size)
        for (figure in figures) {
            if (!figure.left.isFinite() || !figure.top.isFinite() ||
                !figure.right.isFinite() || !figure.bottom.isFinite()
            ) {
                continue
            }
            val left = min(figure.left, figure.right)
            val right = max(figure.left, figure.right)
            val top = min(figure.top, figure.bottom)
            val bottom = max(figure.top, figure.bottom)
            if (right <= left || bottom <= top) continue
            result.add(Rect(left, top, right, bottom))
        }
        return result
    }

    private fun sanitizeFigureBoxes(figures: List<PdfFigureBox>): List<Figure> {
        val result = ArrayList<Figure>(figures.size)
        for (box in figures) {
            val figure = box.rect
            if (!figure.left.isFinite() || !figure.top.isFinite() ||
                !figure.right.isFinite() || !figure.bottom.isFinite()
            ) {
                continue
            }
            val left = min(figure.left, figure.right)
            val right = max(figure.left, figure.right)
            val top = min(figure.top, figure.bottom)
            val bottom = max(figure.top, figure.bottom)
            if (right <= left || bottom <= top) continue
            result.add(Figure(Rect(left, top, right, bottom), box.image))
        }
        return result
    }

    private fun sanitizeRules(rules: List<PdfRuleBox>, figures: List<Rect>): List<Rule> {
        val result = ArrayList<Rule>(rules.size)
        for (box in rules) {
            val raw = box.rect
            if (!raw.left.isFinite() || !raw.top.isFinite() ||
                !raw.right.isFinite() || !raw.bottom.isFinite()
            ) {
                continue
            }
            val left = min(raw.left, raw.right)
            val right = max(raw.left, raw.right)
            val top = min(raw.top, raw.bottom)
            val bottom = max(raw.top, raw.bottom)
            if (right <= left) continue
            val thickness = if (box.thicknessPt.isFinite()) {
                box.thicknessPt.coerceIn(RULE_MIN_THICKNESS_PT, RULE_MAX_THICKNESS_PT)
            } else {
                RULE_DEFAULT_THICKNESS_PT
            }
            val rect = Rect(left, top, right, bottom)
            if (isRuleCoveredByFigure(rect, figures)) continue
            result.add(Rule(rect, thickness))
        }
        return mergeCollinearRules(result)
    }

    private fun mergeCollinearRules(rules: List<Rule>): List<Rule> {
        if (rules.size < 2) {
            return rules.sortedWith(compareBy<Rule> { it.rect.top }.thenBy { it.rect.left })
        }
        val merged = ArrayList<Rule>(rules.size)
        for (rule in rules) {
            var current = rule
            var index = 0
            while (index < merged.size) {
                val other = merged[index]
                if (shouldMergeRules(current, other)) {
                    current = mergeRulePair(current, other)
                    merged.removeAt(index)
                    index = 0
                } else {
                    index++
                }
            }
            merged.add(current)
        }
        return merged.sortedWith(compareBy<Rule> { it.rect.top }.thenBy { it.rect.left })
    }

    private fun shouldMergeRules(a: Rule, b: Rule): Boolean {
        val aCenter = (a.rect.top + a.rect.bottom) * 0.5f
        val bCenter = (b.rect.top + b.rect.bottom) * 0.5f
        if (!aCenter.isFinite() || !bCenter.isFinite()) return false
        if (abs(aCenter - bCenter) > RULE_MERGE_MAX_CENTER_DIFF_PT) return false
        val overlapOrGap = max(a.rect.left, b.rect.left) - min(a.rect.right, b.rect.right)
        return overlapOrGap <= RULE_MERGE_MAX_X_GAP_PT
    }

    private fun mergeRulePair(a: Rule, b: Rule): Rule {
        val left = min(a.rect.left, b.rect.left)
        val right = max(a.rect.right, b.rect.right)
        val top = min(a.rect.top, b.rect.top)
        val bottom = max(a.rect.bottom, b.rect.bottom)
        val thickness = max(a.thicknessPt, b.thicknessPt)
        return Rule(Rect(left, top, right, bottom), thickness)
    }

    private fun isRuleCoveredByFigure(rule: Rect, figures: List<Rect>): Boolean {
        val centerX = (rule.left + rule.right) * 0.5f
        val centerY = (rule.top + rule.bottom) * 0.5f
        val ruleArea = (rule.right - rule.left) * (rule.bottom - rule.top)
        for (figure in figures) {
            if (centerX >= figure.left - RULE_FIGURE_PADDING_PT &&
                centerX <= figure.right + RULE_FIGURE_PADDING_PT &&
                centerY >= figure.top - RULE_FIGURE_PADDING_PT &&
                centerY <= figure.bottom + RULE_FIGURE_PADDING_PT
            ) {
                return true
            }
            if (ruleArea.isFinite() && ruleArea > 0f) {
                val overlapX = min(rule.right, figure.right) - max(rule.left, figure.left)
                val overlapY = min(rule.bottom, figure.bottom) - max(rule.top, figure.top)
                if (overlapX > 0f && overlapY > 0f) {
                    val overlapArea = overlapX * overlapY
                    if (overlapArea / ruleArea > RULE_FIGURE_OVERLAP_FRACTION) return true
                }
            }
        }
        return false
    }

    private fun isInsideAnyFigure(word: Word, figures: List<Rect>): Boolean {
        val centerX = word.centerX
        val centerY = word.centerY
        val wordArea = (word.right - word.left) * (word.bottom - word.top)
        for (figure in figures) {
            if (centerX >= figure.left - FIGURE_PADDING_PT &&
                centerX <= figure.right + FIGURE_PADDING_PT &&
                centerY >= figure.top - FIGURE_PADDING_PT &&
                centerY <= figure.bottom + FIGURE_PADDING_PT
            ) {
                return true
            }
            if (wordArea > 0f) {
                val overlapX = min(word.right, figure.right) - max(word.left, figure.left)
                val overlapY = min(word.bottom, figure.bottom) - max(word.top, figure.top)
                if (overlapX > 0f && overlapY > 0f) {
                    val overlapArea = overlapX * overlapY
                    if (overlapArea / wordArea > FIGURE_OVERLAP_FRACTION) return true
                }
            }
        }
        return false
    }

    private fun buildSegments(
        words: List<Word>,
        detectColumns: Boolean = true
    ): BuiltSegments {
        val rows = collectRows(words)
        if (rows.isEmpty()) return BuiltSegments(emptyList(), null, emptyList())
        val preliminary = ArrayList<Segment>()
        for (row in rows) {
            appendRowSegments(
                row,
                preliminary,
                split = null,
                mergeMonoRows = false,
                bands = emptyList()
            )
        }
        val prelimLeft = preliminary.minOfOrNull { it.left }
        val prelimRight = preliminary.maxOfOrNull { it.right }
        val split = if (detectColumns && prelimLeft != null && prelimRight != null) {
            detectColumnSplit(preliminary, prelimLeft, prelimRight)
        } else {
            null
        }
        val bands = if (split != null) computeColumnBands(rows, split) else emptyList()
        val segments = ArrayList<Segment>(preliminary.size)
        for (row in rows) {
            appendRowSegments(
                row,
                segments,
                split = split,
                mergeMonoRows = true,
                bands = bands
            )
        }
        return BuiltSegments(segments, split, bands)
    }

    private fun computeColumnBands(
        rows: List<List<Word>>,
        split: Float
    ): List<ClosedFloatingPointRange<Float>> {
        val mixedBaselines = ArrayList<Float>()
        val mixedFontSizes = ArrayList<Float>()
        for (row in rows) {
            if (row.isEmpty()) continue
            var crossesSplit = false
            for (word in row) {
                if (word.right > split - COLUMN_SPLIT_EXCLUSION_PT &&
                    word.left < split + COLUMN_SPLIT_EXCLUSION_PT
                ) {
                    crossesSplit = true
                    break
                }
            }
            if (crossesSplit) continue
            val leftWords = row.filter { it.right <= split - 1f }
            val rightWords = row.filter { it.left >= split + 1f }
            if (leftWords.isEmpty() || rightWords.isEmpty()) continue
            val leftRight = leftWords.maxOf { it.right }
            val rightLeft = rightWords.minOf { it.left }
            if (rightLeft - leftRight < ROW_COLUMN_PARTITION_GAP_PT) continue
            var baselineSum = 0f
            var baselineCount = 0
            for (word in row) {
                if (word.baseline.isFinite()) {
                    baselineSum += word.baseline
                    baselineCount++
                }
                if (word.fontSize.isFinite() && word.fontSize > 0f) {
                    mixedFontSizes.add(word.fontSize)
                }
            }
            if (baselineCount > 0) {
                mixedBaselines.add(baselineSum / baselineCount)
            }
        }
        if (mixedBaselines.size < 2) return emptyList()
        mixedBaselines.sort()
        val medianFontSize = medianValue(mixedFontSizes) ?: DEFAULT_FONT_SIZE
        val estimatedLineHeight = max(
            BAND_ESTIMATED_LINE_HEIGHT_MIN_PT,
            medianFontSize * BAND_ESTIMATED_LINE_HEIGHT_FACTOR
        ).coerceAtMost(BAND_ESTIMATED_LINE_HEIGHT_MAX_PT)
        val clusterGap = max(
            BAND_CLUSTER_MIN_GAP_PT,
            BAND_CLUSTER_GAP_FACTOR * medianFontSize
        )
        val clusters = ArrayList<ClosedFloatingPointRange<Float>>()
        var clusterStart = mixedBaselines[0]
        var clusterEnd = mixedBaselines[0]
        for (index in 1 until mixedBaselines.size) {
            val baseline = mixedBaselines[index]
            if (baseline - clusterEnd > clusterGap) {
                clusters.add(clusterStart..clusterEnd)
                clusterStart = baseline
            }
            clusterEnd = baseline
        }
        clusters.add(clusterStart..clusterEnd)
        val expansion = BAND_EXPAND_LINE_HEIGHT_FACTOR * estimatedLineHeight
        val expanded = clusters
            .map { (it.start - expansion)..(it.endInclusive + expansion) }
            .sortedBy { it.start }
        val merged = ArrayList<ClosedFloatingPointRange<Float>>()
        for (range in expanded) {
            val last = merged.lastOrNull()
            if (last != null && range.start <= last.endInclusive) {
                merged[merged.lastIndex] =
                    last.start..max(last.endInclusive, range.endInclusive)
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    private fun medianValue(values: List<Float>): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2f
        }
        return if (median.isFinite()) median else null
    }

    private fun isInBands(
        value: Float,
        bands: List<ClosedFloatingPointRange<Float>>
    ): Boolean {
        if (!value.isFinite()) return false
        return bands.any { value >= it.start && value <= it.endInclusive }
    }

    private fun collectRows(words: List<Word>): List<List<Word>> {
        val sorted = words.sortedWith(
            compareBy<Word> { it.baseline }.thenBy { it.left }
        )
        val rows = ArrayList<List<Word>>()
        val rowWords = ArrayList<Word>()
        var rowRefBaseline = 0f
        var rowMinFont = 0f
        var rowMaxFont = 0f

        fun flushRow() {
            if (rowWords.isEmpty()) return
            rowWords.sortWith(compareBy<Word> { it.left }.thenBy { it.baseline })
            rows.add(ArrayList(rowWords))
            rowWords.clear()
        }

        for (word in sorted) {
            if (rowWords.isNotEmpty()) {
                val maxFont = max(word.fontSize, rowMaxFont)
                val minFont = min(word.fontSize, rowMinFont)
                val threshold = rowBaselineThreshold(minFont, maxFont)
                if (abs(word.baseline - rowRefBaseline) > threshold) {
                    flushRow()
                }
            }
            if (rowWords.isEmpty()) {
                rowRefBaseline = word.baseline
                rowMinFont = word.fontSize
                rowMaxFont = word.fontSize
            } else {
                if (word.fontSize < rowMinFont) rowMinFont = word.fontSize
                if (word.fontSize > rowMaxFont) rowMaxFont = word.fontSize
            }
            rowWords.add(word)
        }
        flushRow()
        return rows
    }

    private fun appendRowSegments(
        row: List<Word>,
        segments: MutableList<Segment>,
        split: Float?,
        mergeMonoRows: Boolean,
        bands: List<ClosedFloatingPointRange<Float>>
    ) {
        if (row.isEmpty()) return
        val rowWords = row.sortedWith(compareBy<Word> { it.left }.thenBy { it.baseline })
        val parts = if (split != null && bands.isNotEmpty()) {
            var baselineSum = 0f
            var baselineCount = 0
            for (word in rowWords) {
                if (word.baseline.isFinite()) {
                    baselineSum += word.baseline
                    baselineCount++
                }
            }
            val rowBaseline = if (baselineCount > 0) {
                baselineSum / baselineCount
            } else {
                Float.NaN
            }
            if (isInBands(rowBaseline, bands)) {
                partitionRowParts(rowWords, split)
            } else {
                listOf(rowWords)
            }
        } else {
            partitionRowParts(rowWords, split)
        }
        for (part in parts) {
            if (part.isEmpty()) continue
            if (mergeMonoRows && isMonospaceMajority(part)) {
                segments.add(buildMonospaceSegment(part))
            } else {
                appendGapSegments(part, segments)
            }
        }
    }

    private fun partitionRowParts(rowWords: List<Word>, split: Float?): List<List<Word>> {
        if (split == null) return listOf(rowWords)
        if (rowWords.any { it.left < split - 1f && it.right > split + 1f }) {
            return listOf(rowWords)
        }
        val leftWords = rowWords.filter { it.centerX < split }
        val rightWords = rowWords.filter { it.centerX >= split }
        if (leftWords.isEmpty() || rightWords.isEmpty()) return listOf(rowWords)
        val gap = rightWords.minOf { it.left } - leftWords.maxOf { it.right }
        return if (gap >= ROW_COLUMN_PARTITION_GAP_PT) {
            listOf(leftWords, rightWords)
        } else {
            listOf(rowWords)
        }
    }

    private fun isMonospaceMajority(words: List<Word>): Boolean {
        if (words.isEmpty()) return false
        var monoChars = 0
        var nonMonoChars = 0
        for (word in words) {
            val count = word.run.text.count { !it.isWhitespace() }
            if (count == 0) continue
            if (isMonospaceRun(word.run)) {
                monoChars += count
            } else {
                nonMonoChars += count
            }
        }
        return monoChars > 0 && monoChars > nonMonoChars
    }

    private fun appendGapSegments(words: List<Word>, segments: MutableList<Segment>) {
        val segWords = ArrayList<Word>()
        var segMaxFont = 0f
        var segRight = Float.NEGATIVE_INFINITY

        fun flushSegment() {
            if (segWords.isEmpty()) return
            segments.add(buildSegment(segWords))
            segWords.clear()
            segMaxFont = 0f
            segRight = Float.NEGATIVE_INFINITY
        }

        for (word in words) {
            if (segWords.isNotEmpty()) {
                val gap = word.left - segRight
                val threshold = max(6f, 1.0f * max(segMaxFont, word.fontSize))
                if (gap > threshold) flushSegment()
            }
            segWords.add(word)
            if (word.fontSize > segMaxFont) segMaxFont = word.fontSize
            if (word.right > segRight) segRight = word.right
        }
        flushSegment()
    }

    private fun isDistinctSourceBaselineBoundary(previous: Word, current: Word): Boolean {
        val baselineGap = abs(current.baseline - previous.baseline)
        if (!baselineGap.isFinite() ||
            baselineGap <= SAME_ROW_BASELINE_EPSILON_PT
        ) {
            return false
        }
        val maxFont = max(current.fontSize, previous.fontSize)
        val minFont = min(current.fontSize, previous.fontSize)
        if (!maxFont.isFinite() || maxFont <= 0f ||
            !minFont.isFinite() || minFont <= 0f
        ) {
            return baselineGap > FLOW_ROW_MIN_TOLERANCE_PT
        }
        if (baselineGap <= max(
                SAME_ROW_BASELINE_EPSILON_PT,
                minFont * SAME_ROW_BASELINE_JITTER_FACTOR
            )
        ) {
            return false
        }
        val scriptLike = maxFont <= minFont * ROW_FONT_RATIO_CAP &&
            minFont < VERT_ALIGN_MAX_FONT_RATIO * maxFont &&
            baselineGap <= maxFont * SCRIPT_ROW_GAP_FACTOR
        if (scriptLike) return false
        return baselineGap > minFont * DISTINCT_BASELINE_FONT_FACTOR
    }

    private fun buildSegment(words: List<Word>): Segment {
        val runs = ArrayList<DocxRun>()
        val textBuilder = StringBuilder()
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var fontSize = 0f
        var baselineSum = 0f
        var baselineCount = 0
        val hasNonMonospace = words.any { !isMonospaceRun(it.run) }
        val refWord = words.maxByOrNull { it.fontSize }
        val refBaseline = refWord?.baseline ?: 0f
        val refFontSize = refWord?.fontSize ?: 0f

        for ((index, word) in words.withIndex()) {
            val run = tightenMonoRunForMixedRow(word.run, hasNonMonospace)
                .copy(
                    vertAlign = null,
                    positionHalfPoints = detectPositionHalfPoints(word, refBaseline, refFontSize)
                )
            val runText = run.text
            if (index > 0 && textBuilder.isNotEmpty() && runText.isNotEmpty()) {
                val prevChar = textBuilder.last()
                val nextChar = runText.first()
                val previousWord = words[index - 1]
                val gap = word.left - previousWord.right
                if (!prevChar.isWhitespace() && !nextChar.isWhitespace()) {
                    val boundary = isDistinctSourceBaselineBoundary(previousWord, word)
                    val gapSpace = gap > SPACE_INSERT_MIN_GAP_PT &&
                        nextChar !in CLOSING_PUNCTUATION
                    val gluedSuperscript = !boundary &&
                        run.positionHalfPoints != null &&
                        gap < VERT_ALIGN_GLUE_GAP_PT
                    if ((boundary || gapSpace) && !gluedSuperscript) {
                        val spaceStyle = (if (isMonospaceRun(run) &&
                            gap < NARROW_MONO_SPACE_GAP_PT
                        ) {
                            narrowSerifSpaceStyle(run)
                        } else {
                            run
                        }).copy(vertAlign = null, positionHalfPoints = null)
                        appendStyledText(runs, " ", spaceStyle)
                        textBuilder.append(' ')
                    }
                }
            }
            appendStyledText(runs, runText, run)
            textBuilder.append(runText)
            if (word.left < left) left = word.left
            if (word.right > right) right = word.right
            if (word.top < top) top = word.top
            if (word.bottom > bottom) bottom = word.bottom
            if (word.fontSize > fontSize) fontSize = word.fontSize
            baselineSum += word.baseline
            baselineCount++
        }

        val text = textBuilder.toString()
        val baseline = if (refWord != null && refBaseline.isFinite()) {
            refBaseline
        } else if (baselineCount > 0) {
            baselineSum / baselineCount
        } else {
            0f
        }
        val safeLeft = if (left.isFinite()) left else 0f
        val safeRight = if (right.isFinite() && right >= safeLeft) right else safeLeft
        val safeTop = if (top.isFinite()) min(top, baseline) else baseline - fontSize
        val safeBottom = if (bottom.isFinite()) max(bottom, baseline) else baseline
        return Segment(
            runs = runs,
            left = safeLeft,
            right = safeRight,
            baseline = baseline,
            top = safeTop,
            bottom = safeBottom,
            fontSize = if (fontSize > 0f && fontSize.isFinite()) fontSize else DEFAULT_FONT_SIZE,
            text = text
        )
    }

    private fun buildMonospaceSegment(words: List<Word>): Segment {
        val sorted = words
            .filter { it.run.text.isNotBlank() }
            .sortedWith(compareBy<Word> { it.left }.thenBy { it.baseline })
        val measuredCharWidth = measureMonospaceCharWidth(sorted)
        val runs = ArrayList<DocxRun>()
        val textBuilder = StringBuilder()
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var fontSize = 0f
        var baselineSum = 0f
        var baselineCount = 0
        var previousRight = Float.NEGATIVE_INFINITY
        var previousStyle: DocxRun? = null
        var previousWord: Word? = null
        val hasNonMonospace = sorted.any { !isMonospaceRun(it.run) }
        val refWord = sorted.maxByOrNull { it.fontSize }
        val refBaseline = refWord?.baseline ?: 0f
        val refFontSize = refWord?.fontSize ?: 0f

        for (word in sorted) {
            val run = tightenMonoRunForMixedRow(word.run, hasNonMonospace)
                .copy(
                    vertAlign = null,
                    positionHalfPoints = detectPositionHalfPoints(word, refBaseline, refFontSize)
                )
            val runText = run.text
            if (runText.isEmpty()) continue
            val prevStyle = previousStyle
            if (prevStyle != null) {
                val gap = word.left - previousRight
                val runSize = run.sizePt?.takeIf { it.isFinite() && it > 0f } ?: 0f
                val effectiveFont = max(word.fontSize.coerceAtLeast(MONO_MIN_FONT_SIZE), runSize)
                val charWidth = if (measuredCharWidth != null) {
                    val minWidth = max(
                        MONO_MEASURED_MIN_CHAR_PT,
                        MONO_MEASURED_MIN_CHAR_FACTOR * effectiveFont
                    )
                    val maxWidth = MONO_MEASURED_MAX_CHAR_FACTOR * effectiveFont
                    measuredCharWidth.coerceIn(minWidth, maxWidth)
                } else {
                    effectiveFont * MONO_CHAR_WIDTH_FACTOR
                }
                val gluedSuperscript = run.positionHalfPoints != null &&
                    gap < VERT_ALIGN_GLUE_GAP_PT
                var spaces = if (gap > 0.2f && !gluedSuperscript) {
                    (gap / charWidth).roundToInt().coerceAtLeast(1)
                } else {
                    0
                }
                val prevWord = previousWord
                if (spaces == 0 && !gluedSuperscript && prevWord != null &&
                    isDistinctSourceBaselineBoundary(prevWord, word)
                ) {
                    spaces = 1
                }
                if (spaces > 0) {
                    val spaceText = " ".repeat(spaces)
                    val spaceStyle = (if (gap < NARROW_MONO_SPACE_GAP_FACTOR * charWidth) {
                        narrowSerifSpaceStyle(prevStyle)
                    } else {
                        prevStyle
                    }).copy(vertAlign = null, positionHalfPoints = null)
                    appendStyledText(runs, spaceText, spaceStyle)
                    textBuilder.append(spaceText)
                }
            }
            appendStyledText(runs, runText, run)
            textBuilder.append(runText)
            if (word.left < left) left = word.left
            if (word.right > right) right = word.right
            if (word.top < top) top = word.top
            if (word.bottom > bottom) bottom = word.bottom
            if (word.fontSize > fontSize) fontSize = word.fontSize
            baselineSum += word.baseline
            baselineCount++
            previousRight = if (previousRight == Float.NEGATIVE_INFINITY) {
                word.right
            } else {
                max(previousRight, word.right)
            }
            previousStyle = run
            previousWord = word
        }

        val text = textBuilder.toString()
        val baseline = if (refWord != null && refBaseline.isFinite()) {
            refBaseline
        } else if (baselineCount > 0) {
            baselineSum / baselineCount
        } else {
            0f
        }
        val safeLeft = if (left.isFinite()) left else 0f
        val safeRight = if (right.isFinite() && right >= safeLeft) right else safeLeft
        val safeTop = if (top.isFinite()) min(top, baseline) else baseline - fontSize
        val safeBottom = if (bottom.isFinite()) max(bottom, baseline) else baseline
        return Segment(
            runs = runs,
            left = safeLeft,
            right = safeRight,
            baseline = baseline,
            top = safeTop,
            bottom = safeBottom,
            fontSize = if (fontSize > 0f && fontSize.isFinite()) fontSize else DEFAULT_FONT_SIZE,
            text = text
        )
    }

    private fun measureMonospaceCharWidth(words: List<Word>): Float? {
        val ratios = ArrayList<Float>(words.size)
        for (word in words) {
            val text = word.run.text
            if (text.isBlank()) continue
            val width = word.right - word.left
            val count = text.length
            if (!width.isFinite() || width <= 0.1f || count <= 0) continue
            val ratio = width / count.toFloat()
            if (ratio.isFinite() && ratio > 0f) ratios.add(ratio)
        }
        if (ratios.isEmpty()) return null
        ratios.sort()
        val mid = ratios.size / 2
        val median = if (ratios.size % 2 == 1) {
            ratios[mid]
        } else {
            (ratios[mid - 1] + ratios[mid]) / 2f
        }
        return if (median.isFinite() && median > 0f) median else null
    }

    private fun isMonospaceRun(run: DocxRun): Boolean {
        return run.fontFamily?.trim() == MONO_FONT_FAMILY
    }

    private fun tightenMonoRunForMixedRow(run: DocxRun, hasNonMonospace: Boolean): DocxRun {
        if (!hasNonMonospace || !isMonospaceRun(run)) return run
        return run.copy(charSpacingTwips = run.charSpacingTwips - MIXED_MONO_FIT_MARGIN_TWIPS)
    }

    private fun narrowSerifSpaceStyle(style: DocxRun): DocxRun {
        if (!isMonospaceRun(style)) return style
        return style.copy(
            fontFamily = SERIF_FONT_FAMILY,
            charSpacingTwips = PdfFontStyle.characterSpacingTwips(
                SERIF_FONT_FAMILY,
                style.sizePt
            )
        )
    }

    private fun appendStyledText(target: MutableList<DocxRun>, text: String, style: DocxRun) {
        if (text.isEmpty()) return
        val last = target.lastOrNull()
        if (last != null && sameStyle(last, style)) {
            target[target.lastIndex] = last.copy(text = last.text + text)
        } else {
            target.add(style.copy(text = text))
        }
    }

    private fun detectPositionHalfPoints(
        word: Word,
        refBaseline: Float,
        refFontSize: Float
    ): Int? {
        if (!word.fontSize.isFinite() || word.fontSize <= 0f) return null
        if (!refFontSize.isFinite() || refFontSize <= 0f) return null
        val offset = refBaseline - word.baseline
        if (!offset.isFinite()) return null
        val markerWord = isBulletMarkerWord(word)
        if (markerWord &&
            word.fontSize >= VERT_ALIGN_MAX_FONT_RATIO * refFontSize
        ) {
            if (abs(offset) < BULLET_MARKER_MIN_OFFSET_PT) return null
            return (offset * 2f).roundToInt()
        }
        if (word.fontSize >= VERT_ALIGN_MAX_FONT_RATIO * refFontSize) return null
        val threshold = max(
            VERT_ALIGN_MIN_OFFSET_PT,
            VERT_ALIGN_MIN_OFFSET_FONT_FACTOR * refFontSize
        )
        val raw = when {
            offset >= threshold -> (offset * 2f).roundToInt()
            -offset >= threshold -> (offset * 2f).roundToInt()
            else -> return null
        }
        // LibreOffice draws w:position runs slightly higher than the nominal
        // half-point value, so trim one half-point from the magnitude.
        return if (raw > 0) max(0, raw - 1) else min(0, raw + 1)
    }

    private fun isBulletMarkerWord(word: Word): Boolean {
        val trimmed = word.run.text.trim()
        if (trimmed.length != 1) return false
        return BULLET_MARKER_CHARS.indexOf(trimmed[0]) >= 0
    }

    private fun sameStyle(a: DocxRun, b: DocxRun): Boolean {
        return a.bold == b.bold &&
            a.italic == b.italic &&
            a.sizePt == b.sizePt &&
            a.fontFamily == b.fontFamily &&
            a.charSpacingTwips == b.charSpacingTwips &&
            a.vertAlign == b.vertAlign &&
            a.positionHalfPoints == b.positionHalfPoints
    }

    private fun detectColumnSplit(
        segments: List<Segment>,
        contentLeft: Float,
        contentRight: Float
    ): Float? {
        val nonMonospaceSegments = segments.filter { !isMonospaceSegment(it) }
        val nonMonospaceSplit = detectColumnSplitForSegments(
            nonMonospaceSegments,
            contentLeft,
            contentRight,
            COLUMN_PRIMARY_MIN_FRACTION,
            COLUMN_PRIMARY_MAX_FRACTION,
            COLUMN_PRIMARY_WIDTH_LIMIT_FRACTION
        )
        if (nonMonospaceSplit != null) return nonMonospaceSplit
        val primarySplit = detectColumnSplitForSegments(
            segments,
            contentLeft,
            contentRight,
            COLUMN_PRIMARY_MIN_FRACTION,
            COLUMN_PRIMARY_MAX_FRACTION,
            COLUMN_PRIMARY_WIDTH_LIMIT_FRACTION
        )
        if (primarySplit != null) return primarySplit
        val sidebarSplit = detectColumnSplitForSegments(
            nonMonospaceSegments,
            contentLeft,
            contentRight,
            COLUMN_SIDEBAR_MIN_FRACTION,
            COLUMN_SIDEBAR_MAX_FRACTION,
            COLUMN_SIDEBAR_WIDTH_LIMIT_FRACTION
        )
        if (sidebarSplit != null) return sidebarSplit
        return detectColumnSplitForSegments(
            segments,
            contentLeft,
            contentRight,
            COLUMN_SIDEBAR_MIN_FRACTION,
            COLUMN_SIDEBAR_MAX_FRACTION,
            COLUMN_SIDEBAR_WIDTH_LIMIT_FRACTION
        )
    }

    private fun isMonospaceSegment(segment: Segment): Boolean {
        val runs = segment.runs.filter { it.text.isNotBlank() }
        if (runs.isEmpty()) return false
        val monoCount = runs.count { isMonospaceRun(it) }
        return monoCount > 0 && (monoCount == runs.size || monoCount * 2 > runs.size)
    }

    private fun detectColumnSplitForSegments(
        segments: List<Segment>,
        contentLeft: Float,
        contentRight: Float,
        windowMinFraction: Float,
        windowMaxFraction: Float,
        widthLimitFraction: Float
    ): Float? {
        if (!contentLeft.isFinite() || !contentRight.isFinite()) return null
        val contentWidth = contentRight - contentLeft
        if (contentWidth < 180f) return null
        val columnWidthLimit = contentWidth * widthLimitFraction
        val columnSegments = segments.filter { (it.right - it.left) <= columnWidthLimit }
        if (columnSegments.size < 4) return null

        val binCount = ceil(contentWidth).toInt().coerceAtLeast(1)
        val diff = IntArray(binCount + 1)
        for (segment in columnSegments) {
            val start = floor(segment.left - contentLeft).toInt().coerceIn(0, binCount - 1)
            val end = ceil(segment.right - contentLeft).toInt().coerceIn(0, binCount)
            if (end <= start) continue
            diff[start] += 1
            diff[end] -= 1
        }
        val coverage = IntArray(binCount)
        var running = 0
        for (index in 0 until binCount) {
            running += diff[index]
            coverage[index] = running
        }

        val windowStart = floor(contentWidth * windowMinFraction)
            .toInt()
            .coerceIn(0, binCount - 1)
        val windowEnd = ceil(contentWidth * windowMaxFraction)
            .toInt()
            .coerceIn(windowStart, binCount - 1)
        if (windowEnd < windowStart) return null

        var minCoverage = Int.MAX_VALUE
        for (index in windowStart..windowEnd) {
            if (coverage[index] < minCoverage) minCoverage = coverage[index]
        }

        var bestStart = -1
        var bestEnd = -1
        val centerBin = (windowStart + windowEnd) / 2
        var cursor = windowStart
        while (cursor <= windowEnd) {
            if (coverage[cursor] != minCoverage) {
                cursor++
                continue
            }
            val start = cursor
            while (cursor <= windowEnd && coverage[cursor] == minCoverage) cursor++
            val end = cursor - 1
            val better = when {
                bestStart < 0 -> true
                (end - start) != (bestEnd - bestStart) ->
                    (end - start) > (bestEnd - bestStart)
                else -> abs((start + end) / 2 - centerBin) <
                    abs((bestStart + bestEnd) / 2 - centerBin)
            }
            if (better) {
                bestStart = start
                bestEnd = end
            }
        }
        if (bestStart < 0) return null

        var leftPeak = 0
        for (index in 0 until bestStart) {
            if (coverage[index] > leftPeak) leftPeak = coverage[index]
        }
        var rightPeak = 0
        for (index in bestEnd + 1 until binCount) {
            if (coverage[index] > rightPeak) rightPeak = coverage[index]
        }
        if (leftPeak < 3 || rightPeak < 3) return null
        if (minCoverage >= 0.55f * leftPeak || minCoverage >= 0.55f * rightPeak) return null

        val split = contentLeft + (bestStart + bestEnd + 1) / 2f
        if (!split.isFinite() || split <= contentLeft || split >= contentRight) return null
        val candidateSegments = segments.map {
            ColumnCandidateSegment(
                left = it.left,
                right = it.right,
                baseline = it.baseline,
                fontSize = it.fontSize
            )
        }
        if (!isValidColumnCandidate(split, candidateSegments, leftPeak, rightPeak)) {
            return null
        }
        return split
    }

    /**
     * Rejects candidate column splits that actually describe a table: rows
     * rarely contain content on both sides, many segments cross the split,
     * column coverage peaks are unbalanced or column widths differ widely.
     */
    internal fun isValidColumnCandidate(
        split: Float,
        segments: List<ColumnCandidateSegment>,
        leftPeak: Int,
        rightPeak: Int
    ): Boolean {
        if (!split.isFinite() || segments.isEmpty()) return false
        val peakMax = max(leftPeak, rightPeak).toFloat()
        if (!peakMax.isFinite() || peakMax <= 0f) return false
        val peakBalance = min(leftPeak, rightPeak).toFloat() / peakMax
        if (peakBalance < COLUMN_CANDIDATE_LOW_PEAK_MIN_BALANCE) return false

        val sortedIndices = segments.indices
            .filter { segments[it].baseline.isFinite() }
            .sortedBy { segments[it].baseline }
        val rows = ArrayList<MutableList<Int>>()
        var rowRefBaseline = Float.NaN
        var rowMaxFont = 0f
        for (index in sortedIndices) {
            val segment = segments[index]
            val font = if (segment.fontSize.isFinite() && segment.fontSize > 0f) {
                segment.fontSize
            } else {
                DEFAULT_FONT_SIZE
            }
            val tolerance = max(
                COLUMN_CANDIDATE_BASELINE_TOLERANCE_PT,
                COLUMN_CANDIDATE_BASELINE_FONT_FACTOR * max(rowMaxFont, font)
            )
            if (rows.isEmpty() || abs(segment.baseline - rowRefBaseline) > tolerance) {
                rows.add(mutableListOf(index))
                rowRefBaseline = segment.baseline
                rowMaxFont = font
            } else {
                rows.last().add(index)
                if (font > rowMaxFont) rowMaxFont = font
            }
        }
        var bothRows = 0
        val soleRowCrossing = BooleanArray(segments.size)
        for (row in rows) {
            var hasLeft = false
            var hasRight = false
            for (index in row) {
                val segment = segments[index]
                if (segment.right <= split + COLUMN_CANDIDATE_ROW_EDGE_SLACK_PT) {
                    hasLeft = true
                }
                if (segment.left >= split - COLUMN_CANDIDATE_ROW_EDGE_SLACK_PT) {
                    hasRight = true
                }
            }
            if (hasLeft && hasRight) bothRows++
            if (row.size == 1) {
                val segment = segments[row[0]]
                if (segment.left < split - COLUMN_CANDIDATE_CROSS_MARGIN_PT &&
                    segment.right > split + COLUMN_CANDIDATE_CROSS_MARGIN_PT
                ) {
                    // A lone segment crossing the split is a full-width spanning
                    // line, not a table cell splitting across two columns.
                    soleRowCrossing[row[0]] = true
                }
            }
        }
        val bothRowFraction = bothRows.toFloat() / max(1, rows.size)
        if (bothRowFraction < COLUMN_CANDIDATE_LOW_PEAK_MIN_BOTH_ROWS_FRACTION) {
            return false
        }

        var crossSegments = 0
        var leftMin = Float.POSITIVE_INFINITY
        var leftMax = Float.NEGATIVE_INFINITY
        var rightMin = Float.POSITIVE_INFINITY
        var rightMax = Float.NEGATIVE_INFINITY
        var hasLeftExtent = false
        var hasRightExtent = false
        for ((index, segment) in segments.withIndex()) {
            val crosses = segment.left < split - COLUMN_CANDIDATE_CROSS_MARGIN_PT &&
                segment.right > split + COLUMN_CANDIDATE_CROSS_MARGIN_PT
            if (crosses) {
                if (!soleRowCrossing[index]) crossSegments++
                continue
            }
            if (segment.right <= split) {
                if (!segment.left.isFinite() || !segment.right.isFinite()) continue
                if (segment.left < leftMin) leftMin = segment.left
                if (segment.right > leftMax) leftMax = segment.right
                hasLeftExtent = true
            } else if (segment.left >= split) {
                if (!segment.left.isFinite() || !segment.right.isFinite()) continue
                if (segment.left < rightMin) rightMin = segment.left
                if (segment.right > rightMax) rightMax = segment.right
                hasRightExtent = true
            }
        }
        val crossFraction = crossSegments.toFloat() / max(1, segments.size)
        if (crossFraction > COLUMN_CANDIDATE_MAX_CROSS_FRACTION) return false

        val leftWidth = if (hasLeftExtent) leftMax - leftMin else null
        val rightWidth = if (hasRightExtent) rightMax - rightMin else null
        val widthBalance = if (leftWidth == null || rightWidth == null) {
            1f
        } else {
            val maxWidth = max(leftWidth, rightWidth)
            if (!maxWidth.isFinite() || maxWidth <= 0f) {
                1f
            } else {
                min(leftWidth, rightWidth) / maxWidth
            }
        }
        val defaultCandidate = peakBalance >= COLUMN_CANDIDATE_MIN_PEAK_BALANCE &&
            bothRowFraction >= COLUMN_CANDIDATE_MIN_BOTH_ROWS_FRACTION &&
            widthBalance >= COLUMN_CANDIDATE_MIN_WIDTH_BALANCE
        val asymmetricSidebarCandidate =
            peakBalance >= COLUMN_CANDIDATE_ASYM_MIN_PEAK_BALANCE &&
                bothRowFraction >= COLUMN_CANDIDATE_MIN_BOTH_ROWS_FRACTION &&
                widthBalance >= COLUMN_CANDIDATE_ASYM_MIN_WIDTH_BALANCE &&
                leftWidth != null && rightWidth != null &&
                leftWidth >= COLUMN_CANDIDATE_ASYM_MIN_SIDE_WIDTH_PT &&
                rightWidth >= COLUMN_CANDIDATE_ASYM_MIN_SIDE_WIDTH_PT
        val leftSidebarCandidate =
            peakBalance >= COLUMN_CANDIDATE_ASYM_MIN_PEAK_BALANCE &&
                bothRowFraction >= COLUMN_CANDIDATE_MIN_BOTH_ROWS_FRACTION &&
                widthBalance >= COLUMN_CANDIDATE_SIDEBAR_MIN_WIDTH_BALANCE &&
                widthBalance <= COLUMN_CANDIDATE_SIDEBAR_MAX_WIDTH_BALANCE &&
                leftWidth != null && rightWidth != null &&
                leftWidth < rightWidth &&
                leftWidth >= COLUMN_CANDIDATE_SIDEBAR_MIN_WIDTH_PT &&
                rightWidth >= COLUMN_CANDIDATE_ASYM_MIN_SIDE_WIDTH_PT
        val weakerPeak = min(leftPeak, rightPeak)
        val lowPeakCandidate = peakBalance >= COLUMN_CANDIDATE_LOW_PEAK_MIN_BALANCE &&
            weakerPeak >= COLUMN_CANDIDATE_LOW_PEAK_MIN_WEAKER_PEAK &&
            bothRowFraction >= COLUMN_CANDIDATE_LOW_PEAK_MIN_BOTH_ROWS_FRACTION &&
            widthBalance >= COLUMN_CANDIDATE_MIN_WIDTH_BALANCE
        return defaultCandidate || asymmetricSidebarCandidate ||
            leftSidebarCandidate || lowPeakCandidate
    }

    private fun buildTwoColumnGroups(
        segments: List<Segment>,
        split: Float,
        contentLeft: Float,
        contentRight: Float,
        bands: List<ClosedFloatingPointRange<Float>>
    ): List<FlowGroup> {
        val (baseSpanning, nonSpanningAll) = classifySpanningSegments(segments, split, bands)
        val contentWidth = contentRight - contentLeft
        val splitNearCenter = contentWidth.isFinite() && contentWidth > 0f &&
            split.isFinite() &&
            abs(split - (contentLeft + contentRight) * 0.5f) <= contentWidth * 0.10f
        val tabularRows = if (splitNearCenter) {
            detectSpanningTabularRows(nonSpanningAll, split)
        } else {
            emptyList()
        }
        val tabularSegments = tabularRows.flatten()
        val tabularSet: Set<Segment> = if (tabularSegments.isEmpty()) {
            emptySet()
        } else {
            tabularSegments.toHashSet()
        }
        val nonSpanning = if (tabularSet.isEmpty()) {
            nonSpanningAll
        } else {
            nonSpanningAll.filterNot { it in tabularSet }
        }
        val spanning = if (tabularSegments.isEmpty()) {
            baseSpanning
        } else {
            baseSpanning + tabularSegments
        }
        val spaceTwips = computeColumnSpaceTwips(segments, split, bands)
        val colWidthPt = columnImageWidthPt(contentLeft, contentRight, spaceTwips)
        val leftColumnRight = contentLeft + colWidthPt
        val rightColumnLeft = contentRight - colWidthPt

        val spanGroups = buildSpanGroups(spanning)
        val spanBottoms = spanGroups.map { group ->
            group.maxOf { segment -> segment.bottom }
        }

        val bandCount = spanGroups.size + 1
        val bands = Array(bandCount) {
            arrayOf(ArrayList<Segment>(), ArrayList<Segment>())
        }
        for (segment in nonSpanning) {
            val col = if (segment.centerX < split) 0 else 1
            var bandId = 0
            for (bottom in spanBottoms) {
                if (bottom <= segment.top + 1.5f) bandId++
            }
            if (bandId < 0) bandId = 0
            if (bandId >= bandCount) bandId = bandCount - 1
            bands[bandId][col].add(segment)
        }

        val flow = ArrayList<FlowGroup>()
        for (band in 0 until bandCount) {
            for (col in 0..1) {
                val bandSegments = bands[band][col]
                if (bandSegments.isEmpty()) continue
                val sorted = orderSegmentsByBaseline(bandSegments)
                val leftBound = if (col == 0) contentLeft else rightColumnLeft
                val rightBound = if (col == 0) leftColumnRight else contentRight
                flow.add(FlowGroup(sorted.map { it.toLine() }, leftBound, rightBound))
            }
            if (band < spanGroups.size) {
                val sorted = orderSegmentsByBaseline(spanGroups[band])
                flow.add(FlowGroup(sorted.map { it.toLine() }, contentLeft, contentRight))
            }
        }
        return flow
    }

    private fun buildSpanGroups(spanning: List<Segment>): List<List<Segment>> {
        if (spanning.isEmpty()) return emptyList()
        val sorted = orderSegmentsByBaseline(spanning)
        val groups = ArrayList<MutableList<Segment>>()
        var groupBottom = Float.NEGATIVE_INFINITY
        var groupMaxFont = 0f
        for (segment in sorted) {
            if (groups.isEmpty()) {
                groups.add(mutableListOf(segment))
                groupBottom = segment.bottom
                groupMaxFont = segment.fontSize
                continue
            }
            val gap = segment.top - groupBottom
            val threshold = max(10f, 1.8f * max(segment.fontSize, groupMaxFont))
            if (gap > threshold) {
                groups.add(mutableListOf(segment))
                groupBottom = segment.bottom
                groupMaxFont = segment.fontSize
            } else {
                groups.last().add(segment)
                if (segment.bottom > groupBottom) groupBottom = segment.bottom
                if (segment.fontSize > groupMaxFont) groupMaxFont = segment.fontSize
            }
        }
        return groups
    }
}

/**
 * Pure helpers for detecting repeated header/footer text and page-number
 * furniture. Kept separate from extraction so they can be unit-tested on the
 * JVM without PDFBox.
 */
object PdfFurniture {

    enum class PageNumberKind {
        PAGE_N,
        N_OF_M,
        N_SLASH_M
    }

    data class PageNumberToken(
        val start: Int,
        val end: Int,
        val token: String,
        val kind: PageNumberKind
    )

    data class PageNumberCandidate(
        val pageIndex: Int,
        val value: Int,
        val centerX: Float,
        val band: Int
    )

    private val MONTH_DATE_PATTERN = Regex(
        "(?i)\\b(?:january|february|march|april|may|june|july|august|" +
            "september|october|november|december|jan|feb|mar|apr|jun|jul|" +
            "aug|sept|sep|oct|nov|dec)\\.?\\s+\\d{1,2}(?:st|nd|rd|th)?,?\\s+" +
            "\\d{2,4}\\b"
    )
    private val PAGE_N_STRIP = Regex(
        "(?i)(?<![A-Za-z0-9])page\\s+\\d{1,4}(?![A-Za-z0-9])"
    )
    private val N_OF_M_STRIP = Regex(
        "(?i)(?<![A-Za-z0-9])\\d{1,4}\\s+of\\s+(\\d{1,4})(?![A-Za-z0-9])"
    )
    private val N_SLASH_M_STRIP = Regex(
        "(?<![A-Za-z0-9])\\d{1,4}\\s*/\\s*(\\d{1,4})(?![A-Za-z0-9])"
    )
    private val TRAILING_DIGITS_STRIP = Regex("(?:^|\\s)\\d{1,4}\\s*$")

    private val N_OF_M_TOKEN = Regex(
        "(?i)(?<![A-Za-z0-9])(\\d{1,4})(\\s+of\\s+)(\\d{1,4})(?![A-Za-z0-9])"
    )
    private val N_SLASH_M_TOKEN = Regex(
        "(?<![A-Za-z0-9])(\\d{1,4})(\\s*/\\s*)(\\d{1,4})(?![A-Za-z0-9])"
    )
    private val PAGE_N_TOKEN = Regex(
        "(?i)(?<![A-Za-z0-9])page\\s+(\\d{1,4})(?![A-Za-z0-9])"
    )

    fun normalizeKey(text: String): String {
        return buildString {
            for (ch in text) {
                if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
            }
        }
    }

    /**
     * Stable repeat key for a furniture segment: strips page-number tokens,
     * month-date-year strings and standalone trailing digits before
     * normalizing to lower-case letters/digits.
     */
    fun repeatKey(text: String): String {
        var working = MONTH_DATE_PATTERN.replace(text, " ")
        working = N_OF_M_STRIP.replace(working) { match ->
            " of" + match.groupValues[1] + " "
        }
        working = N_SLASH_M_STRIP.replace(working) { match ->
            " page" + match.groupValues[1] + " "
        }
        working = PAGE_N_STRIP.replace(working, " page ")
        working = TRAILING_DIGITS_STRIP.replace(working, " ")
        return normalizeKey(working)
    }

    fun isValidRepeatKey(key: String): Boolean {
        return key.length >= 2 && key.any { it.isLetter() }
    }

    fun findPageNumberToken(text: String): PageNumberToken? {
        val matches = ArrayList<PageNumberToken>(3)
        N_OF_M_TOKEN.find(text)?.let { match ->
            val group = match.groups[1] ?: return@let
            matches.add(
                PageNumberToken(
                    start = group.range.first,
                    end = group.range.last + 1,
                    token = group.value,
                    kind = PageNumberKind.N_OF_M
                )
            )
        }
        N_SLASH_M_TOKEN.find(text)?.let { match ->
            val group = match.groups[1] ?: return@let
            matches.add(
                PageNumberToken(
                    start = group.range.first,
                    end = group.range.last + 1,
                    token = group.value,
                    kind = PageNumberKind.N_SLASH_M
                )
            )
        }
        PAGE_N_TOKEN.find(text)?.let { match ->
            val group = match.groups[1] ?: return@let
            matches.add(
                PageNumberToken(
                    start = group.range.first,
                    end = group.range.last + 1,
                    token = group.value,
                    kind = PageNumberKind.PAGE_N
                )
            )
        }
        return matches.minByOrNull { it.start }
    }

    private const val HEADER_MARGIN_TOLERANCE_PT = 0.5f

    /**
     * Decides whether a decorative cluster on the first page of a
     * single-page opening section should stay in the page body instead of
     * being placed in the section header.
     *
     * A decoration that fits inside the top margin strip behaves like
     * letterhead/masthead furniture and keeps the existing header placement.
     * A decoration that extends into the body area is page artwork: when the
     * following section does not define its own header, placing it in the
     * opening section's header makes Word/LibreOffice inherit that header on
     * every later page, so the decoration must stay anchored to page one only.
     */
    fun shouldUseFirstPageHeaderForDecoration(
        startsOnFirstPage: Boolean,
        firstSectionPageCount: Int,
        documentPageCount: Int,
        nextSectionDefinesHeader: Boolean,
        repeatsOnOtherPages: Boolean,
        decorationBottomPt: Float,
        topMarginPt: Float
    ): Boolean {
        if (!startsOnFirstPage) return false
        if (firstSectionPageCount != 1) return false
        if (documentPageCount <= 1) return false
        if (nextSectionDefinesHeader) return false
        if (repeatsOnOtherPages) return false
        if (!decorationBottomPt.isFinite() || !topMarginPt.isFinite()) return false
        return decorationBottomPt > topMarginPt + HEADER_MARGIN_TOLERANCE_PT
    }

    /**
     * Selects a consistent page-number sequence: candidates must repeat on at
     * least half the pages, sit in the same vertical band and x band, and
     * increment by one across most pages within a plausible page-number range.
     */
    fun selectPageNumberSequence(
        candidates: List<PageNumberCandidate>,
        pageCount: Int,
        xTolerance: Float
    ): List<PageNumberCandidate> {
        if (pageCount < 2 || candidates.isEmpty()) return emptyList()
        val minPages = max(2, (pageCount + 1) / 2)
        val tolerance = if (xTolerance.isFinite() && xTolerance > 0f) {
            xTolerance
        } else {
            12f
        }
        var best: List<PageNumberCandidate> = emptyList()
        for (anchor in candidates) {
            val chosen = arrayOfNulls<PageNumberCandidate>(pageCount)
            for (candidate in candidates) {
                if (candidate.pageIndex !in 0 until pageCount) continue
                if (candidate.band != anchor.band) continue
                val dx = abs(candidate.centerX - anchor.centerX)
                if (dx > tolerance) continue
                val existing = chosen[candidate.pageIndex]
                if (existing == null ||
                    dx < abs(existing.centerX - anchor.centerX)
                ) {
                    chosen[candidate.pageIndex] = candidate
                }
            }
            val list = chosen.filterNotNull().sortedBy { it.pageIndex }
            if (list.size < minPages) continue
            val spread = list.maxOf { it.centerX } - list.minOf { it.centerX }
            if (spread > tolerance) continue
            val dominant = list
                .groupBy { it.value - it.pageIndex }
                .values
                .maxByOrNull { it.size }
                ?: continue
            val requiredSupport = max(2, (list.size * 3 + 3) / 4)
            if (dominant.size < requiredSupport) continue
            if (dominant.map { it.value }.distinct().size < 2) continue
            if (dominant.any { it.value < 1 || it.value > pageCount + 10 }) continue
            if (dominant.size > best.size) {
                best = dominant
            }
        }
        return best
    }
}

/**
 * Pure classification helpers shared by the PDF figure collector and tests.
 * Keeps transparent/white background fills out of figure boxes and decides
 * when a cluster is genuine artwork rather than a fill-only background panel.
 */
object PdfFigureRules {

    const val FILL_ALPHA_EPSILON = 0.05f
    const val WHITE_COLOR_THRESHOLD = 0.97f
    const val MAX_FILL_PANEL_PAGE_FRACTION = 0.20f
    const val MAX_WHITE_BACKPLATE_PAGE_FRACTION = 0.20f
    const val MAX_NON_IMAGE_CLUSTER_PAGE_FRACTION = 0.35f
    const val WIDE_NON_IMAGE_TABLE_WIDTH_FRACTION = 0.70f
    const val STROKE_ONLY_FORM_GRID_MAX_AREA_FRACTION = 0.02f
    const val STROKE_ONLY_FORM_GRID_MIN_BOXES = 4
    const val CLEAR_ARTWORK_MIN_BOXES = 8

    fun isTransparentFill(alpha: Float): Boolean {
        return !alpha.isFinite() || alpha <= FILL_ALPHA_EPSILON
    }

    fun isWhiteFill(components: FloatArray): Boolean {
        if (components.isEmpty()) return false
        val threshold = WHITE_COLOR_THRESHOLD
        val blackThreshold = 1f - threshold
        return when (components.size) {
            1 -> components[0].isFinite() && components[0] >= threshold
            3 -> components.all { it.isFinite() && it >= threshold }
            4 -> components.all { it.isFinite() && it <= blackThreshold }
            else -> false
        }
    }

    fun shouldIgnoreFill(alpha: Float, components: FloatArray): Boolean {
        return isTransparentFill(alpha) || isWhiteFill(components)
    }

    fun isArtworkPath(
        stroked: Boolean,
        hasCurve: Boolean,
        hasDiagonal: Boolean,
        segmentCount: Int
    ): Boolean {
        if (stroked) return true
        if (hasCurve || hasDiagonal) return true
        return segmentCount > 5
    }

    fun isSimpleFillRect(
        stroked: Boolean,
        hasCurve: Boolean,
        hasDiagonal: Boolean,
        segmentCount: Int,
        pointCount: Int
    ): Boolean {
        if (stroked) return false
        if (hasCurve || hasDiagonal) return false
        return segmentCount <= 5 && pointCount <= 4
    }

    fun isFillOnlyCluster(hasImage: Boolean, hasArtwork: Boolean): Boolean {
        return !hasImage && !hasArtwork
    }

    fun shouldDropTextForCluster(hasImage: Boolean, hasArtwork: Boolean): Boolean {
        return hasImage || hasArtwork
    }

    fun isClearlyArtworkCluster(
        boxCount: Int,
        artworkBoxes: Int,
        strokeBoxes: Int,
        complexBoxes: Int
    ): Boolean {
        if (boxCount <= 0 || artworkBoxes < CLEAR_ARTWORK_MIN_BOXES) return false
        if (artworkBoxes * 2 < boxCount) return false
        if (strokeBoxes >= 2) return true
        return complexBoxes >= CLEAR_ARTWORK_MIN_BOXES
    }

    fun isLargeSimpleFillPanel(area: Float, pageArea: Float): Boolean {
        if (!area.isFinite() || !pageArea.isFinite() || pageArea <= 0f) return false
        return area > pageArea * MAX_FILL_PANEL_PAGE_FRACTION
    }

    fun isLargeWhiteBackplate(area: Float, pageArea: Float): Boolean {
        if (!area.isFinite() || !pageArea.isFinite() || pageArea <= 0f) return false
        return area > pageArea * MAX_WHITE_BACKPLATE_PAGE_FRACTION
    }

    fun isOversizedNonImageCluster(
        areaFraction: Float,
        boxCount: Int,
        artworkBoxes: Int,
        strokeBoxes: Int,
        complexBoxes: Int
    ): Boolean {
        if (!areaFraction.isFinite() || areaFraction <= MAX_NON_IMAGE_CLUSTER_PAGE_FRACTION) {
            return false
        }
        return !isClearlyArtworkCluster(
            boxCount,
            artworkBoxes,
            strokeBoxes,
            complexBoxes
        )
    }

    fun isWideLowComplexityNonImageCluster(
        hasImage: Boolean,
        widthFraction: Float,
        boxCount: Int,
        artworkBoxes: Int,
        strokeBoxes: Int,
        complexBoxes: Int
    ): Boolean {
        if (hasImage) return false
        if (!widthFraction.isFinite() ||
            widthFraction < WIDE_NON_IMAGE_TABLE_WIDTH_FRACTION
        ) {
            return false
        }
        if (isClearlyArtworkCluster(
                boxCount,
                artworkBoxes,
                strokeBoxes,
                complexBoxes
            )
        ) {
            return false
        }
        return artworkBoxes < CLEAR_ARTWORK_MIN_BOXES
    }

    fun isTinyStrokeOnlyFormGrid(
        hasImage: Boolean,
        areaFraction: Float,
        boxCount: Int,
        artworkBoxes: Int,
        strokeBoxes: Int,
        complexBoxes: Int
    ): Boolean {
        if (hasImage) return false
        if (!areaFraction.isFinite() ||
            areaFraction >= STROKE_ONLY_FORM_GRID_MAX_AREA_FRACTION
        ) {
            return false
        }
        if (complexBoxes != 0) return false
        if (strokeBoxes < STROKE_ONLY_FORM_GRID_MIN_BOXES) return false
        if (boxCount < STROKE_ONLY_FORM_GRID_MIN_BOXES) return false
        return strokeBoxes == artworkBoxes
    }
}

/**
 * Estimates the vertical flow height of a page's blocks and trims flexible
 * spacing when a logical page would overflow the usable page height in
 * LibreOffice/Google Docs. Only pages whose estimated overflow exceeds
 * [PAGE_FIT_TRIGGER_TWIPS] are touched, so pages that already fit keep their
 * blocks byte-for-byte identical.
 */
internal object PageHeightFitter {

    private const val PAGE_FIT_TRIGGER_TWIPS = 40
    private const val PAGE_FIT_TARGET_SLACK_TWIPS = 120
    // Loose tab-aligned tables (columns plus rule-only rows) reflow taller in
    // Google Docs than LibreOffice. Keep a wider safety margin on those pages
    // by reducing exact line pitch and flexible spacing only there.
    private const val LOOSE_TABLE_GD_MARGIN_TWIPS = 2800
    private const val DEFAULT_FONT_SIZE_PT = 10f
    private const val DEFAULT_IMAGE_LINE_PITCH_TWIPS = 230f
    private const val DEFAULT_TAB_STOP_TWIPS = 720f
    private const val WIDTH_TABLE_START = 32
    private const val WIDTH_TABLE_END = 126
    private const val WIDTH_FALLBACK = 500

    private val HELVETICA = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 222, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        222, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584
    )
    private val HELVETICA_BOLD = intArrayOf(
        278, 333, 474, 556, 556, 889, 722, 278, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
        975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
        278, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611, 611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584
    )
    private val TIMES = intArrayOf(
        250, 333, 408, 500, 500, 833, 778, 333, 333, 333, 500, 564, 250, 333, 250, 278, 500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 278, 278, 564, 564, 564, 444,
        921, 722, 667, 667, 722, 611, 556, 722, 722, 333, 389, 722, 611, 889, 722, 722, 556, 722, 667, 556, 611, 722, 722, 944, 722, 722, 611, 333, 278, 333, 469, 500,
        333, 444, 500, 444, 500, 444, 333, 500, 500, 278, 278, 500, 278, 778, 500, 500, 500, 500, 333, 389, 278, 500, 500, 722, 500, 500, 444, 480, 200, 480, 541
    )
    private val TIMES_BOLD = intArrayOf(
        250, 333, 555, 500, 500, 1000, 833, 333, 333, 333, 500, 570, 250, 333, 250, 278, 500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 333, 333, 570, 570, 570, 500,
        930, 722, 667, 722, 722, 667, 611, 778, 778, 389, 500, 778, 667, 944, 722, 778, 611, 778, 722, 556, 667, 722, 722, 1000, 722, 722, 667, 333, 278, 333, 581, 500,
        333, 500, 556, 444, 556, 444, 333, 500, 556, 278, 333, 556, 278, 833, 556, 500, 556, 556, 444, 389, 333, 556, 500, 722, 500, 500, 444, 394, 220, 394, 520
    )
    private val TIMES_ITALIC = intArrayOf(
        250, 333, 420, 500, 500, 833, 778, 333, 333, 333, 500, 675, 250, 333, 250, 278, 500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 333, 333, 675, 675, 675, 500,
        920, 611, 611, 667, 722, 611, 611, 722, 722, 333, 444, 667, 556, 833, 667, 722, 611, 722, 611, 500, 556, 722, 611, 833, 611, 556, 556, 389, 278, 389, 422, 500,
        333, 500, 500, 444, 500, 444, 278, 500, 500, 278, 278, 444, 278, 722, 500, 500, 500, 500, 389, 389, 278, 500, 444, 667, 444, 444, 389, 400, 275, 400, 541
    )
    private val TIMES_BOLD_ITALIC = intArrayOf(
        250, 389, 555, 500, 500, 833, 778, 333, 333, 333, 500, 570, 250, 333, 250, 278, 500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 333, 333, 570, 570, 570, 500,
        832, 667, 667, 667, 722, 667, 667, 722, 778, 389, 500, 667, 611, 889, 722, 722, 611, 722, 667, 556, 611, 722, 667, 889, 667, 611, 611, 333, 278, 333, 570, 500,
        333, 500, 500, 444, 500, 444, 333, 500, 556, 278, 278, 500, 278, 778, 556, 500, 500, 500, 389, 389, 278, 556, 444, 667, 500, 444, 389, 348, 220, 348, 570
    )

    private sealed class FlowToken {
        data class Glyph(val ch: Char, val widthTwips: Float) : FlowToken()
        object Tab : FlowToken()
    }

    private data class SpacingCut(
        val blockIndex: Int,
        val after: Boolean,
        val amount: Int
    )

    fun estimateBlocksHeightTwips(
        blocks: List<DocxBlock>,
        contentWidthTwips: Int,
        ignoreStoredLines: Boolean = false
    ): Int {
        val width = contentWidthTwips.coerceAtLeast(1)
        var total = 0.0
        for (block in blocks) {
            total += estimateBlockHeightTwips(block, width, ignoreStoredLines)
        }
        return total.coerceAtLeast(0.0).roundToInt()
    }

    fun fitBlocksToPageHeight(
        blocks: List<DocxBlock>,
        usableHeightTwips: Int,
        contentWidthTwips: Int
    ): List<DocxBlock> {
        if (blocks.isEmpty()) return blocks
        val usable = usableHeightTwips.coerceAtLeast(1)
        val width = contentWidthTwips.coerceAtLeast(1)
        val initialHeight = estimateBlocksHeightTwips(blocks, width)
        if (initialHeight - usable <= PAGE_FIT_TRIGGER_TWIPS) return blocks

        var current = blocks
        var height = initialHeight

        // Drop trailing empty or border/rule-only spacer blocks that contribute
        // to overflow; they are layout artifacts and removing them preserves
        // the real text spacing.
        while (current.size > 1 && height > usable) {
            val last = current.lastOrNull()
            if (!isDroppableTrailingSpacer(last)) break
            val candidate = current.subList(0, current.size - 1).toList()
            val candidateHeight = estimateBlocksHeightTwips(candidate, width)
            if (candidateHeight >= height) break
            current = candidate
            height = candidateHeight
        }

        // a) Trim flexible paragraph/spacing atoms, largest first, to fit.
        if (height > usable) {
            val needed = (height - usable + PAGE_FIT_TARGET_SLACK_TWIPS).coerceAtLeast(1)
            val trimmed = trimFlexibleSpacing(current, needed)
            if (trimmed !== current) {
                current = trimmed
                height = estimateBlocksHeightTwips(current, width)
            }
        }

        // c) Cap spacer blocks whose spaceBefore alone exceeds the remaining
        // page height so they stay on the page instead of spilling onto a new
        // one.
        if (height > usable) {
            val capped = capOversizedSpacers(current, usable, width)
            if (capped !== current) current = capped
        }
        return current
    }

    /**
     * Google Docs enforces slightly taller line metrics than LibreOffice and
     * clamps line pitch to 1.15x the font size. Trim flexible spacing first,
     * then interior table-cell spacing on table-heavy pages, and finally exact
     * line pitch down to the same 1.15x floor so tight pages keep a safety
     * margin in both renderers.
     */
    fun tightenBlocksForGd(
        blocks: List<DocxBlock>,
        usableHeightTwips: Int,
        contentWidthTwips: Int,
        triggerMarginTwips: Int,
        targetMarginTwips: Int = triggerMarginTwips
    ): List<DocxBlock> {
        if (blocks.isEmpty() || triggerMarginTwips <= 0) return blocks
        val usable = usableHeightTwips.coerceAtLeast(1)
        val width = contentWidthTwips.coerceAtLeast(1)
        val multiSym = hasMultipleSymmetricColumnTables(blocks)
        val looseTable = hasLooseTabbedTable(blocks)
        val hasTable = blocks.any { it is DocxBlock.Table }
        val effectiveTriggerMargin = when {
            multiSym -> maxOf(triggerMarginTwips, targetMarginTwips)
            hasTable -> triggerMarginTwips
            else -> maxOf(triggerMarginTwips, targetMarginTwips)
        }
        val triggerTarget = (usable - effectiveTriggerMargin).coerceAtLeast(1)
        val effectiveTargetMargin = if (hasTable) {
            maxOf(triggerMarginTwips, targetMarginTwips) + 400
        } else {
            maxOf(triggerMarginTwips, targetMarginTwips)
        }
        val target = (usable - effectiveTargetMargin).coerceAtLeast(1)
        var current = blocks
        var height = estimateBlocksHeightTwips(current, width, ignoreStoredLines = true)
        if (!multiSym && !looseTable && height - triggerTarget <= PAGE_FIT_TRIGGER_TWIPS) return blocks

        if (looseTable) {
            val looseTargetMargin = maxOf(targetMarginTwips, LOOSE_TABLE_GD_MARGIN_TWIPS)
            val looseTarget = (usable - looseTargetMargin).coerceAtLeast(1)
            if (height <= looseTarget) return blocks
            val pitchReduced = reduceExactLinePitch(current, height - looseTarget, width)
            if (pitchReduced !== current) {
                current = pitchReduced
                height = estimateBlocksHeightTwips(current, width, ignoreStoredLines = true)
            }
            if (height > looseTarget) {
                val spacingTrimmed = trimFlexibleSpacing(current, height - looseTarget)
                if (spacingTrimmed !== current) current = spacingTrimmed
            }
            return current
        }

        if (multiSym) {
            val spacingTrimmed = trimFlexibleSpacing(current, Int.MAX_VALUE)
            if (spacingTrimmed !== current) current = spacingTrimmed
            val interior = trimInteriorTableSpacing(current, Int.MAX_VALUE)
            if (interior !== current) current = interior
            val reduced = reduceExactLinePitch(current, 1_000_000, width)
            if (reduced !== current) current = reduced
            val compacted = compactEmptyTableCellParagraphs(current)
            if (compacted !== current) current = compacted
            return current
        }

        val trimmed = trimFlexibleSpacing(current, height - target)
        if (trimmed !== current) {
            current = trimmed
            height = estimateBlocksHeightTwips(current, width, ignoreStoredLines = true)
        }
        if (height <= target) return current

        if (interiorSpacingTotal(current) > 1000) {
            val interiorTrimmed = trimInteriorTableSpacing(current, height - target)
            if (interiorTrimmed !== current) {
                current = interiorTrimmed
                height = estimateBlocksHeightTwips(current, width, ignoreStoredLines = true)
            }
        }
        if (height <= target) return current

        var guard = 0
        while (height > target && guard < 40) {
            val reduced = reduceExactLinePitch(current, height - target, width)
            if (reduced === current) break
            current = reduced
            height = estimateBlocksHeightTwips(current, width, ignoreStoredLines = true)
            guard++
        }
        return current
    }

    private fun tinyGdTableCellParagraph(): DocxBlock.Paragraph {
        return DocxBlock.Paragraph(
            DocxParagraph(
                runs = listOf(DocxRun(text = " ", sizePt = 1f)),
                spaceBeforeTwips = 0,
                spaceAfterTwips = 0,
                lineSpacingTwips = 1,
                lineSpacingRule = DocxLineRule.EXACT
            )
        )
    }

    private fun isBlankParagraph(block: DocxBlock): Boolean {
        if (block !is DocxBlock.Paragraph) return false
        return block.paragraph.runs.all { it.text.isBlank() }
    }

    private fun compactEmptyTableCellParagraphs(blocks: List<DocxBlock>): List<DocxBlock> {
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for (block in blocks) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            var tableChanged = false
            val newRows = block.rows.map { row ->
                var rowChanged = false
                val newCells = row.cells.map { cell ->
                    val allBlank = cell.blocks.isEmpty() ||
                        cell.blocks.all { isBlankParagraph(it) }
                    if (!allBlank) {
                        cell
                    } else {
                        val replacement = listOf(tinyGdTableCellParagraph())
                        if (cell.blocks != replacement) {
                            rowChanged = true
                            cell.copy(blocks = replacement)
                        } else {
                            cell
                        }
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
        return if (changed) result else blocks
    }

    private fun hasMultipleSymmetricColumnTables(blocks: List<DocxBlock>): Boolean {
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

    private fun hasLooseTabbedTable(blocks: List<DocxBlock>): Boolean {
        var ruleCount = 0
        var tabbedCount = 0
        for (block in blocks) {
            if (block is DocxBlock.Table) return false
            when (block) {
                is DocxBlock.Rule -> ruleCount++
                is DocxBlock.Paragraph -> {
                    val paragraph = block.paragraph
                    if (paragraph.tabStopsTwips.isNotEmpty() ||
                        paragraph.rightTabStopsTwips.isNotEmpty()
                    ) {
                        tabbedCount++
                    }
                }
                else -> Unit
            }
        }
        return ruleCount >= 8 && tabbedCount >= 8
    }

    private data class InteriorSpacingCut(
        val tableIndex: Int,
        val rowIndex: Int,
        val cellIndex: Int,
        val blockIndex: Int,
        val after: Boolean,
        val amount: Int
    )

    private data class InteriorSpacingKey(
        val tableIndex: Int,
        val rowIndex: Int,
        val cellIndex: Int,
        val blockIndex: Int,
        val after: Boolean
    )

    private fun collectInteriorSpacingCuts(blocks: List<DocxBlock>): List<InteriorSpacingCut> {
        val cuts = ArrayList<InteriorSpacingCut>()
        for ((tableIndex, block) in blocks.withIndex()) {
            if (block !is DocxBlock.Table) continue
            for ((rowIndex, row) in block.rows.withIndex()) {
                for ((cellIndex, cell) in row.cells.withIndex()) {
                    for ((blockIndex, cellBlock) in cell.blocks.withIndex()) {
                        when (cellBlock) {
                            is DocxBlock.Paragraph -> {
                                val paragraph = cellBlock.paragraph
                                val before = paragraph.spaceBeforeTwips.coerceAtLeast(0)
                                val after = paragraph.spaceAfterTwips.coerceAtLeast(0)
                                if (before > 0) cuts.add(
                                    InteriorSpacingCut(
                                        tableIndex, rowIndex, cellIndex, blockIndex,
                                        after = false, amount = before
                                    )
                                )
                                if (after > 0) cuts.add(
                                    InteriorSpacingCut(
                                        tableIndex, rowIndex, cellIndex, blockIndex,
                                        after = true, amount = after
                                    )
                                )
                            }
                            is DocxBlock.Rule -> {
                                val before = if (cellBlock.compact) {
                                    0
                                } else {
                                    cellBlock.spaceBeforeTwips.coerceAtLeast(0)
                                }
                                if (before > 0) cuts.add(
                                    InteriorSpacingCut(
                                        tableIndex, rowIndex, cellIndex, blockIndex,
                                        after = false, amount = before
                                    )
                                )
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
        return cuts
    }

    private fun interiorSpacingTotal(blocks: List<DocxBlock>): Int {
        return collectInteriorSpacingCuts(blocks).sumOf { it.amount }
    }

    /**
     * Removes all flexible paragraph/rule spacing inside table cells. Used
     * for dense fixed column-table pages that overflow only in Google Docs,
     * where top-margin relief alone cannot recover enough vertical room.
     */
    fun trimInteriorTableSpacingForGd(
        blocks: List<DocxBlock>
    ): List<DocxBlock> {
        return trimInteriorTableSpacing(blocks, Int.MAX_VALUE)
    }

    private fun trimInteriorTableSpacing(
        blocks: List<DocxBlock>,
        amount: Int
    ): List<DocxBlock> {
        if (amount <= 0) return blocks
        val cuts = collectInteriorSpacingCuts(blocks)
        if (cuts.isEmpty()) return blocks
        val sorted = cuts.sortedWith(
            compareByDescending<InteriorSpacingCut> { it.amount }
                .thenBy { it.tableIndex }
                .thenBy { it.rowIndex }
                .thenBy { it.cellIndex }
                .thenBy { it.blockIndex }
        )
        var remaining = amount
        val applied = HashMap<InteriorSpacingKey, Int>()
        for (cut in sorted) {
            if (remaining <= 0) break
            val take = minOf(cut.amount, remaining)
            if (take <= 0) continue
            applied[InteriorSpacingKey(
                cut.tableIndex, cut.rowIndex, cut.cellIndex, cut.blockIndex, cut.after
            )] = take
            remaining -= take
        }
        if (applied.isEmpty()) return blocks
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for ((tableIndex, block) in blocks.withIndex()) {
            if (block !is DocxBlock.Table) {
                result.add(block)
                continue
            }
            val newRows = block.rows.mapIndexed { rowIndex, row ->
                val newCells = row.cells.mapIndexed { cellIndex, cell ->
                    val newCellBlocks = cell.blocks.mapIndexed { blockIndex, cellBlock ->
                        when (cellBlock) {
                            is DocxBlock.Paragraph -> {
                                val beforeCut = applied[InteriorSpacingKey(
                                    tableIndex, rowIndex, cellIndex, blockIndex, false
                                )] ?: 0
                                val afterCut = applied[InteriorSpacingKey(
                                    tableIndex, rowIndex, cellIndex, blockIndex, true
                                )] ?: 0
                                if (beforeCut == 0 && afterCut == 0) {
                                    cellBlock
                                } else {
                                    val paragraph = cellBlock.paragraph
                                    val newBefore = (paragraph.spaceBeforeTwips.coerceAtLeast(0) -
                                        beforeCut).coerceAtLeast(0)
                                    val newAfter = (paragraph.spaceAfterTwips.coerceAtLeast(0) -
                                        afterCut).coerceAtLeast(0)
                                    changed = true
                                    DocxBlock.Paragraph(
                                        paragraph.copy(
                                            spaceBeforeTwips = newBefore,
                                            spaceAfterTwips = newAfter
                                        )
                                    )
                                }
                            }
                            is DocxBlock.Rule -> {
                                val beforeCut = applied[InteriorSpacingKey(
                                    tableIndex, rowIndex, cellIndex, blockIndex, false
                                )] ?: 0
                                if (beforeCut == 0) {
                                    cellBlock
                                } else {
                                    changed = true
                                    cellBlock.copy(
                                        spaceBeforeTwips =
                                            (cellBlock.spaceBeforeTwips.coerceAtLeast(0) -
                                                beforeCut).coerceAtLeast(0)
                                    )
                                }
                            }
                            else -> cellBlock
                        }
                    }
                    if (newCellBlocks === cell.blocks) cell else cell.copy(blocks = newCellBlocks)
                }
                if (newCells === row.cells) row else row.copy(cells = newCells)
            }
            result.add(if (newRows === block.rows) block else block.copy(rows = newRows))
        }
        return if (changed) result else blocks
    }

    private fun cellWidthForEstimate(
        grid: List<Int>,
        cell: DocxTableCell,
        index: Int,
        widthTwips: Int
    ): Int {
        return when {
            cell.widthTwips > 0 -> cell.widthTwips
            index < grid.size && grid[index] > 0 -> grid[index]
            grid.isNotEmpty() -> maxOf(1, widthTwips / grid.size)
            else -> widthTwips
        }
    }

    private fun linePitchFloorTwips(paragraph: DocxParagraph): Int {
        val maxFontSize = paragraph.runs.mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull() ?: DEFAULT_FONT_SIZE_PT
        val gdFloor = (maxFontSize * 23f).roundToInt()
        return maxOf(160, gdFloor)
    }

    private fun countAdjustableLines(blocks: List<DocxBlock>, widthTwips: Int): Int {
        var total = 0
        for (block in blocks) {
            when (block) {
                is DocxBlock.Paragraph -> {
                    val paragraph = block.paragraph
                    if (paragraph.lineSpacingRule == DocxLineRule.EXACT &&
                        paragraph.lineSpacingTwips > linePitchFloorTwips(paragraph)
                    ) {
                        total += estimateWrappedLineCount(paragraph, widthTwips)
                            .coerceAtLeast(1)
                    }
                }
                is DocxBlock.Table -> {
                    val grid = block.columnWidthsTwips
                    for (row in block.rows) {
                        for ((index, cell) in row.cells.withIndex()) {
                            val cellWidth = cellWidthForEstimate(
                                grid, cell, index, widthTwips
                            )
                            total += countAdjustableLines(cell.blocks, cellWidth)
                        }
                    }
                }
                else -> Unit
            }
        }
        return total
    }

    private fun reduceExactLinePitch(
        blocks: List<DocxBlock>,
        amount: Int,
        widthTwips: Int
    ): List<DocxBlock> {
        if (amount <= 0) return blocks
        val adjustableLines = countAdjustableLines(blocks, widthTwips)
        if (adjustableLines <= 0) return blocks
        val perLine = ceil(amount.toDouble() / adjustableLines.toDouble())
            .toInt().coerceAtLeast(1)
        var changed = false

        fun reduceList(list: List<DocxBlock>, width: Int): List<DocxBlock> {
            var listChanged = false
            val mapped = ArrayList<DocxBlock>(list.size)
            for (block in list) {
                when (block) {
                    is DocxBlock.Paragraph -> {
                        val paragraph = block.paragraph
                        if (paragraph.lineSpacingRule == DocxLineRule.EXACT &&
                            paragraph.lineSpacingTwips > 0
                        ) {
                            val floorTwips = linePitchFloorTwips(paragraph)
                            val reduced = paragraph.lineSpacingTwips - perLine
                            val newLine = if (reduced < floorTwips) {
                                minOf(paragraph.lineSpacingTwips, floorTwips)
                            } else {
                                reduced
                            }
                            if (newLine != paragraph.lineSpacingTwips) {
                                mapped.add(
                                    DocxBlock.Paragraph(
                                        paragraph.copy(lineSpacingTwips = newLine)
                                    )
                                )
                                listChanged = true
                            } else {
                                mapped.add(block)
                            }
                        } else {
                            mapped.add(block)
                        }
                    }
                    is DocxBlock.Table -> {
                        val grid = block.columnWidthsTwips
                        var tableChanged = false
                        val newRows = block.rows.map { row ->
                            var rowChanged = false
                            val newCells = row.cells.mapIndexed { index, cell ->
                                val cellWidth = cellWidthForEstimate(
                                    grid, cell, index, width
                                )
                                val newBlocks = reduceList(cell.blocks, cellWidth)
                                if (newBlocks !== cell.blocks) {
                                    rowChanged = true
                                    cell.copy(blocks = newBlocks)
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
                            mapped.add(block.copy(rows = newRows))
                        } else {
                            mapped.add(block)
                        }
                    }
                    else -> mapped.add(block)
                }
            }
            return if (listChanged) mapped else list
        }

        val result = reduceList(blocks, widthTwips)
        if (result !== blocks) changed = true
        return if (changed) result else blocks
    }

    private fun trimFlexibleSpacing(
        blocks: List<DocxBlock>,
        amount: Int
    ): List<DocxBlock> {
        if (amount <= 0) return blocks
        val cuts = ArrayList<SpacingCut>()
        for ((index, block) in blocks.withIndex()) {
            when (block) {
                is DocxBlock.Paragraph -> {
                    val before = block.paragraph.spaceBeforeTwips.coerceAtLeast(0)
                    val after = block.paragraph.spaceAfterTwips.coerceAtLeast(0)
                    if (before > 0) cuts.add(SpacingCut(index, false, before))
                    if (after > 0) cuts.add(SpacingCut(index, true, after))
                }
                is DocxBlock.Image -> {
                    val anchored = block.image.anchorXTwips != null &&
                        block.image.anchorYTwips != null
                    val before = if (anchored) 0 else block.image.spaceBeforeTwips.coerceAtLeast(0)
                    if (before > 0) cuts.add(SpacingCut(index, false, before))
                }
                is DocxBlock.Rule -> {
                    val before = if (block.compact) 0 else block.spaceBeforeTwips.coerceAtLeast(0)
                    if (before > 0) cuts.add(SpacingCut(index, false, before))
                }
                else -> Unit
            }
        }
        if (cuts.isEmpty()) return blocks
        cuts.sortWith(compareByDescending<SpacingCut> { it.amount }.thenBy { it.blockIndex })
        val beforeCut = IntArray(blocks.size)
        val afterCut = IntArray(blocks.size)
        var remaining = amount
        for (cut in cuts) {
            if (remaining <= 0) break
            val take = minOf(cut.amount, remaining)
            if (take <= 0) continue
            if (cut.after) {
                afterCut[cut.blockIndex] += take
            } else {
                beforeCut[cut.blockIndex] += take
            }
            remaining -= take
        }
        var changed = false
        val result = ArrayList<DocxBlock>(blocks.size)
        for ((index, block) in blocks.withIndex()) {
            val cutBefore = beforeCut[index]
            val cutAfter = afterCut[index]
            if (cutBefore == 0 && cutAfter == 0) {
                result.add(block)
                continue
            }
            val updated = when (block) {
                is DocxBlock.Paragraph -> {
                    val paragraph = block.paragraph
                    val newBefore = (paragraph.spaceBeforeTwips.coerceAtLeast(0) - cutBefore)
                        .coerceAtLeast(0)
                    val newAfter = (paragraph.spaceAfterTwips.coerceAtLeast(0) - cutAfter)
                        .coerceAtLeast(0)
                    DocxBlock.Paragraph(
                        paragraph.copy(
                            spaceBeforeTwips = newBefore,
                            spaceAfterTwips = newAfter
                        )
                    )
                }
                is DocxBlock.Image -> DocxBlock.Image(
                    block.image.copy(
                        spaceBeforeTwips = (block.image.spaceBeforeTwips.coerceAtLeast(0) -
                            cutBefore).coerceAtLeast(0)
                    )
                )
                is DocxBlock.Rule -> if (block.compact) {
                    block
                } else {
                    block.copy(
                        spaceBeforeTwips = (block.spaceBeforeTwips.coerceAtLeast(0) - cutBefore)
                            .coerceAtLeast(0)
                    )
                }
                else -> block
            }
            if (updated !== block) changed = true
            result.add(updated)
        }
        return if (changed) result else blocks
    }

    private fun capOversizedSpacers(
        blocks: List<DocxBlock>,
        usableHeightTwips: Int,
        contentWidthTwips: Int
    ): List<DocxBlock> {
        val result = ArrayList<DocxBlock>(blocks.size)
        var used = 0.0
        var changed = false
        for (block in blocks) {
            val spacerBefore = when (block) {
                is DocxBlock.Rule -> if (block.compact) 0 else block.spaceBeforeTwips.coerceAtLeast(0)
                is DocxBlock.Paragraph -> {
                    val paragraph = block.paragraph
                    if (isEmptySpacerParagraph(paragraph)) {
                        paragraph.spaceBeforeTwips.coerceAtLeast(0)
                    } else {
                        -1
                    }
                }
                else -> -1
            }
            if (spacerBefore > 0) {
                val remaining = usableHeightTwips - used
                if (spacerBefore > remaining) {
                    val withoutBeforeHeight = estimateBlockHeightTwips(
                        stripBlockLeadingSpace(block),
                        contentWidthTwips
                    )
                    val capped = (remaining - withoutBeforeHeight)
                        .roundToInt().coerceAtLeast(0)
                    val updated = setBlockLeadingSpace(block, capped)
                    result.add(updated)
                    used += estimateBlockHeightTwips(updated, contentWidthTwips)
                    changed = true
                    continue
                }
            }
            result.add(block)
            used += estimateBlockHeightTwips(block, contentWidthTwips)
        }
        return if (changed) result else blocks
    }

    private fun stripBlockLeadingSpace(block: DocxBlock): DocxBlock {
        return when (block) {
            is DocxBlock.Rule -> block.copy(spaceBeforeTwips = 0, compact = true)
            is DocxBlock.Paragraph -> DocxBlock.Paragraph(
                block.paragraph.copy(spaceBeforeTwips = 0)
            )
            else -> block
        }
    }

    private fun setBlockLeadingSpace(block: DocxBlock, twips: Int): DocxBlock {
        return when (block) {
            is DocxBlock.Rule -> block.copy(spaceBeforeTwips = twips.coerceAtLeast(0))
            is DocxBlock.Paragraph -> DocxBlock.Paragraph(
                block.paragraph.copy(spaceBeforeTwips = twips.coerceAtLeast(0))
            )
            else -> block
        }
    }

    private fun isEmptySpacerParagraph(paragraph: DocxParagraph): Boolean {
        return paragraph.runs.all { it.text.isEmpty() }
    }

    private fun isDroppableTrailingSpacer(block: DocxBlock?): Boolean {
        return when (block) {
            is DocxBlock.Rule -> true
            is DocxBlock.Paragraph -> isEmptySpacerParagraph(block.paragraph)
            else -> false
        }
    }

    private fun estimateBlockHeightTwips(
        block: DocxBlock,
        widthTwips: Int,
        ignoreStoredLines: Boolean = false
    ): Double {
        return when (block) {
            is DocxBlock.Paragraph -> estimateParagraphHeightTwips(
                block.paragraph, widthTwips, ignoreStoredLines
            )
            is DocxBlock.Image -> estimateImageHeightTwips(block.image)
            is DocxBlock.Rule -> {
                val before = if (block.compact) 0 else block.spaceBeforeTwips.coerceAtLeast(0)
                before + 1.0
            }
            is DocxBlock.Table -> estimateTableHeightTwips(block, widthTwips, ignoreStoredLines)
            is DocxBlock.ColumnsStart, DocxBlock.ColumnBreak -> 0.0
        }
    }

    private fun estimateImageHeightTwips(image: DocxImage): Double {
        val anchored = image.anchorXTwips != null && image.anchorYTwips != null
        if (anchored) return 1.0
        val before = image.spaceBeforeTwips.coerceAtLeast(0)
        val height = image.heightEmu / 635.0
        return before + maxOf(height, DEFAULT_IMAGE_LINE_PITCH_TWIPS.toDouble())
    }

    private fun estimateTableHeightTwips(
        table: DocxBlock.Table,
        widthTwips: Int,
        ignoreStoredLines: Boolean = false
    ): Double {
        val grid = table.columnWidthsTwips
        var total = 0.0
        for (row in table.rows) {
            var rowHeight = 0.0
            for ((index, cell) in row.cells.withIndex()) {
                val cellWidth = when {
                    cell.widthTwips > 0 -> cell.widthTwips
                    index < grid.size && grid[index] > 0 -> grid[index]
                    grid.isNotEmpty() -> maxOf(1, widthTwips / grid.size)
                    else -> widthTwips
                }
                var cellHeight = 0.0
                for (cellBlock in cell.blocks) {
                    cellHeight += estimateBlockHeightTwips(
                        cellBlock, cellWidth, ignoreStoredLines
                    )
                }
                if (cellHeight > rowHeight) rowHeight = cellHeight
            }
            total += rowHeight
        }
        return total
    }

    private fun estimateParagraphHeightTwips(
        paragraph: DocxParagraph,
        widthTwips: Int,
        ignoreStoredLines: Boolean = false
    ): Double {
        val runs = paragraph.runs
        val maxFontSize = runs.mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull() ?: DEFAULT_FONT_SIZE_PT
        val pitchTwips = paragraphPitchTwips(paragraph, maxFontSize)
        val before = paragraph.spaceBeforeTwips.coerceAtLeast(0)
        val after = paragraph.spaceAfterTwips.coerceAtLeast(0)
        if (!hasParagraphText(runs)) {
            return before + after + pitchTwips
        }
        val computedLines = estimateWrappedLineCount(paragraph, widthTwips)
        val storedLines = paragraph.wrappedLineCount.coerceAtLeast(0)
        val lines = if (ignoreStoredLines) {
            maxOf(1, computedLines)
        } else {
            maxOf(1, computedLines, storedLines)
        }
        return before + after + pitchTwips * lines
    }

    private fun hasParagraphText(runs: List<DocxRun>): Boolean {
        for (run in runs) {
            for (ch in run.text) {
                if (ch != '\n') return true
            }
        }
        return false
    }

    private fun paragraphPitchTwips(paragraph: DocxParagraph, maxFontSize: Float): Double {
        val line = paragraph.lineSpacingTwips
        return when {
            line > 0 && paragraph.lineSpacingRule == DocxLineRule.EXACT -> line.toDouble()
            line > 0 && paragraph.lineSpacingRule == DocxLineRule.AT_LEAST -> {
                maxOf(line.toDouble(), maxFontSize * 1.15 * 20.0)
            }
            else -> {
                val effectiveLine = if (line > 0) line else 240
                maxFontSize * 1.15 * 20.0 * (effectiveLine / 240.0)
            }
        }
    }

    private fun estimateWrappedLineCount(
        paragraph: DocxParagraph,
        widthTwips: Int
    ): Int {
        val limit = widthTwips.toDouble()
        val stops = (paragraph.tabStopsTwips + paragraph.rightTabStopsTwips)
            .filter { it > 0 }
            .distinct()
            .sorted()
        val segments = ArrayList<MutableList<FlowToken>>()
        segments.add(ArrayList())
        for (run in paragraph.runs) {
            val family = run.fontFamily
            val bold = run.bold
            val italic = run.italic
            val size = run.sizePt?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_FONT_SIZE_PT
            val charSpacing = run.charSpacingTwips
            val text = run.text
            for (ch in text) {
                when (ch) {
                    '\n' -> segments.add(ArrayList())
                    '\t' -> segments[segments.size - 1].add(FlowToken.Tab)
                    else -> {
                        val em = charWidthEm(ch, family, bold, italic)
                        val width = em / 1000.0 * size * 20.0 + charSpacing
                        segments[segments.size - 1].add(FlowToken.Glyph(ch, width.toFloat()))
                    }
                }
            }
        }
        val indentLeft = paragraph.indentLeftTwips.coerceAtLeast(0).toDouble()
        val firstIndent = paragraph.firstLineIndentTwips.toDouble()
        var totalLines = 0
        var firstSegment = true
        for (segment in segments) {
            val startIndent = indentLeft + if (firstSegment) firstIndent else 0.0
            if (segment.isEmpty()) {
                totalLines += 1
                firstSegment = false
                continue
            }
            var lines = 1
            var lineStart = 0
            var index = 0
            var curX = startIndent
            var lastBreak: Int? = null
            val count = segment.size
            while (index < count) {
                val token = segment[index]
                if (token is FlowToken.Tab) {
                    var stop = nextTabStop(curX, stops)
                    if (stop > limit + 0.5 && index > lineStart) {
                        lines += 1
                        lineStart = index
                        curX = indentLeft
                        stop = nextTabStop(curX, stops)
                        if (stop > limit) stop = curX
                    }
                    curX = stop
                    index += 1
                    continue
                }
                val glyph = token as FlowToken.Glyph
                val width = glyph.widthTwips.toDouble()
                if (glyph.ch != ' ' && curX + width > limit + 0.5 && index > lineStart) {
                    val breakIndex = lastBreak?.takeIf { it >= lineStart } ?: (index - 1)
                    val safeBreak = maxOf(breakIndex, lineStart)
                    val breakIsSpace = (segment[safeBreak] as? FlowToken.Glyph)?.ch == ' '
                    val newStart = if (safeBreak != index - 1 || breakIsSpace) {
                        safeBreak + 1
                    } else {
                        index
                    }
                    lines += 1
                    lineStart = newStart
                    curX = indentLeft
                    lastBreak = null
                    var replay = newStart
                    while (replay < index) {
                        val replayToken = segment[replay]
                        if (replayToken is FlowToken.Tab) {
                            var stop = nextTabStop(curX, stops)
                            if (stop > limit) stop = limit
                            curX = stop
                        } else {
                            val replayGlyph = replayToken as FlowToken.Glyph
                            curX += replayGlyph.widthTwips.toDouble()
                            if (replayGlyph.ch == ' ') lastBreak = replay
                        }
                        replay += 1
                    }
                    curX += width
                    index += 1
                    continue
                }
                curX += width
                if (glyph.ch == ' ' || glyph.ch == '-') lastBreak = index
                index += 1
            }
            totalLines += lines
            firstSegment = false
        }
        return totalLines.coerceAtLeast(1)
    }

    private fun nextTabStop(curX: Double, stops: List<Int>): Double {
        for (stop in stops) {
            if (stop > curX + 0.1) return stop.toDouble()
        }
        val next = (kotlin.math.floor(curX / DEFAULT_TAB_STOP_TWIPS) + 1.0) *
            DEFAULT_TAB_STOP_TWIPS
        return next
    }

    private fun charWidthEm(
        ch: Char,
        family: String?,
        bold: Boolean,
        italic: Boolean
    ): Int {
        val code = ch.code
        if (code !in WIDTH_TABLE_START..WIDTH_TABLE_END) return WIDTH_FALLBACK
        val lower = family?.lowercase().orEmpty()
        val table = when {
            lower.contains("courier") || lower.contains("mono") -> null
            lower.contains("arial") || lower.contains("helvetica") ||
                lower.contains("sans") || lower.contains("calibri") -> {
                if (bold) HELVETICA_BOLD else HELVETICA
            }
            else -> when {
                bold && italic -> TIMES_BOLD_ITALIC
                bold -> TIMES_BOLD
                italic -> TIMES_ITALIC
                else -> TIMES
            }
        }
        if (table == null) return 600
        return table[code - WIDTH_TABLE_START]
    }
}

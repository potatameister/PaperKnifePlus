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
    val fontSizePt: Float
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
    private const val MONO_CHAR_WIDTH_FACTOR = 0.6f
    private const val MONO_MIN_FONT_SIZE = 4f
    private const val ROW_COLUMN_PARTITION_GAP_PT = 6f
    private const val MIN_COLUMN_IMAGE_WIDTH_PT = 72f
    private const val EMU_PER_POINT = 12700.0
    private val CAPTION_REGEX = Regex(
        """^(Figure|Fig\.|Table|Listing|Algorithm)\s+[0-9A-Za-z]+""",
        RegexOption.IGNORE_CASE
    )

    private data class Word(
        val run: DocxRun,
        val left: Float,
        val right: Float,
        val baseline: Float,
        val top: Float,
        val bottom: Float,
        val fontSize: Float
    ) {
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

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

        val segments = buildSegments(kept)
        if (segments.isEmpty()) return emptyList()

        val contentLeft = segments.minOf { it.left }
        val contentRight = segments.maxOf { it.right }
        val split = detectColumnSplit(segments, contentLeft, contentRight)

        val groups = if (split == null) {
            val lines = segments.sortedWith(
                compareBy<Segment> { it.top }.thenBy { it.left }
            ).map { it.toLine() }
            listOf(FlowGroup(lines, contentLeft, contentRight))
        } else {
            buildTwoColumnGroups(segments, split, contentLeft, contentRight)
        }

        val paragraphs = ArrayList<DocxParagraph>()
        for (group in groups) {
            if (group.lines.isEmpty()) continue
            paragraphs.addAll(
                PdfTextLayout.buildParagraphs(
                    group.lines,
                    pageWidthPt,
                    pageHeightPt,
                    group.leftBound,
                    group.rightBound
                )
            )
        }
        return paragraphs
    }

    fun buildBlocks(
        words: List<PdfWord>,
        figures: List<PdfFigureBox>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        rules: List<PdfRuleBox> = emptyList(),
        preserveColumns: Boolean = false
    ): List<DocxBlock> {
        val sanitizedWords = sanitizeWords(words)
        val sanitizedFigures = sanitizeFigureBoxes(figures)
        val figureRects = sanitizedFigures.map { it.rect }
        val sanitizedRules = sanitizeRules(rules, figureRects)
        val kept = if (figureRects.isEmpty()) {
            sanitizedWords
        } else {
            sanitizedWords.filter { word -> !isInsideAnyFigure(word, figureRects) }
        }
        val segments = if (kept.isEmpty()) emptyList() else buildSegments(kept)
        if (segments.isEmpty()) {
            if (sanitizedFigures.isEmpty() && sanitizedRules.isEmpty()) return emptyList()
            val items = ArrayList<FlowItem>(sanitizedFigures.size + sanitizedRules.size)
            for (figure in sanitizedFigures) items.add(FlowItem.FigureItem(figure))
            for (rule in sanitizedRules) items.add(FlowItem.RuleItem(rule))
            items.sortWith(compareBy<FlowItem> { it.top }.thenBy { it.left })
            val flowBlocks = ArrayList<DocxBlock>(items.size)
            for (item in items) {
                when (item) {
                    is FlowItem.Text -> Unit
                    is FlowItem.FigureItem ->
                        flowBlocks.add(scaleImageBlock(item.figure.image, pageWidthPt))
                    is FlowItem.RuleItem -> flowBlocks.add(toRuleBlock(item.rule))
                }
            }
            val finalizedBlocks = applyCaptionKeepNext(flowBlocks)
            return if (preserveColumns && finalizedBlocks.isNotEmpty()) {
                listOf(singleColumnStartBlock()) + finalizedBlocks
            } else {
                finalizedBlocks
            }
        }

        val contentLeft = segments.minOf { it.left }
        val contentRight = segments.maxOf { it.right }
        val split = detectColumnSplit(segments, contentLeft, contentRight)
        if (split == null) {
            val blocks = buildSingleColumnBlocks(
                segments,
                sanitizedFigures,
                sanitizedRules,
                contentLeft,
                contentRight,
                pageWidthPt,
                pageHeightPt
            )
            return if (preserveColumns && blocks.isNotEmpty()) {
                listOf(singleColumnStartBlock()) + blocks
            } else {
                blocks
            }
        }
        val spaceTwips = computeColumnSpaceTwips(segments, split)
        if (!preserveColumns) {
            return buildTwoColumnBlocks(
                segments,
                sanitizedFigures,
                sanitizedRules,
                split,
                contentLeft,
                contentRight,
                spaceTwips,
                pageWidthPt,
                pageHeightPt
            )
        }
        val layout = buildTwoColumnLayout(segments, sanitizedFigures, sanitizedRules, split)
        return buildPreservedColumnBlocks(
            layout,
            split,
            contentLeft,
            contentRight,
            spaceTwips,
            pageWidthPt,
            pageHeightPt
        )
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
        pageHeightPt: Float
    ): List<DocxBlock> {
        val items = ArrayList<FlowItem>(segments.size + figures.size + rules.size)
        for (segment in segments) items.add(FlowItem.Text(segment))
        for (figure in figures) items.add(FlowItem.FigureItem(figure))
        for (rule in rules) items.add(FlowItem.RuleItem(rule))
        items.sortWith(compareBy<FlowItem> { it.top }.thenBy { it.left })

        val blocks = ArrayList<DocxBlock>()
        val pending = ArrayList<Segment>()
        val maxImageWidthPt = (contentRight - contentLeft).coerceAtLeast(1f)
        for (item in items) {
            when (item) {
                is FlowItem.Text -> pending.add(item.segment)
                is FlowItem.FigureItem -> {
                    appendTextBlocks(
                        blocks,
                        pending,
                        contentLeft,
                        contentRight,
                        pageWidthPt,
                        pageHeightPt
                    )
                    blocks.add(scaleImageBlock(item.figure.image, maxImageWidthPt))
                }
                is FlowItem.RuleItem -> {
                    appendTextBlocks(
                        blocks,
                        pending,
                        contentLeft,
                        contentRight,
                        pageWidthPt,
                        pageHeightPt
                    )
                    blocks.add(toRuleBlock(item.rule))
                }
            }
        }
        appendTextBlocks(
            blocks,
            pending,
            contentLeft,
            contentRight,
            pageWidthPt,
            pageHeightPt
        )
        return applyCaptionKeepNext(blocks)
    }

    private data class TwoColumnLayout(
        val bands: Array<Array<ArrayList<FlowItem>>>,
        val spanItems: List<SpanItem>
    )

    private fun buildTwoColumnLayout(
        segments: List<Segment>,
        figures: List<Figure>,
        rules: List<Rule>,
        split: Float
    ): TwoColumnLayout {
        val spanningSegments = ArrayList<Segment>()
        val nonSpanningSegments = ArrayList<Segment>()
        for (segment in segments) {
            if (segment.left < split - 1f && segment.right > split + 1f) {
                spanningSegments.add(segment)
            } else {
                nonSpanningSegments.add(segment)
            }
        }

        val spanItems = ArrayList<SpanItem>()
        for (group in buildSpanGroups(spanningSegments)) {
            spanItems.add(SpanItem.Text(group))
        }
        val spanningFigures = ArrayList<Figure>()
        val nonSpanningFigures = ArrayList<Figure>()
        for (figure in figures) {
            if (figure.rect.left < split - 1f && figure.rect.right > split + 1f) {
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
            if (rule.rect.left < split - 1f && rule.rect.right > split + 1f) {
                spanningRules.add(rule)
            } else {
                nonSpanningRules.add(rule)
            }
        }
        for (rule in spanningRules) {
            spanItems.add(SpanItem.RuleItem(rule))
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
        for (segment in nonSpanningSegments) {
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

    private fun buildTwoColumnBlocks(
        segments: List<Segment>,
        figures: List<Figure>,
        rules: List<Rule>,
        split: Float,
        contentLeft: Float,
        contentRight: Float,
        spaceTwips: Int,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<DocxBlock> {
        val layout = buildTwoColumnLayout(segments, figures, rules, split)
        val colWidthPt = columnImageWidthPt(contentLeft, contentRight, spaceTwips)
        val blocks = ArrayList<DocxBlock>()
        for (band in layout.bands.indices) {
            for (col in 0..1) {
                val bandItems = layout.bands[band][col]
                if (bandItems.isEmpty()) continue
                val leftBound = if (col == 0) contentLeft else split
                val rightBound = if (col == 0) split else contentRight
                blocks.addAll(
                    buildFlowBlocks(
                        bandItems,
                        leftBound,
                        rightBound,
                        pageWidthPt,
                        pageHeightPt,
                        colWidthPt
                    )
                )
            }
            if (band < layout.spanItems.size) {
                blocks.addAll(
                    buildSpanBlocks(
                        layout.spanItems[band],
                        contentLeft,
                        contentRight,
                        pageWidthPt,
                        pageHeightPt
                    )
                )
            }
        }
        return blocks
    }

    private fun buildPreservedColumnBlocks(
        layout: TwoColumnLayout,
        split: Float,
        contentLeft: Float,
        contentRight: Float,
        spaceTwips: Int,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<DocxBlock> {
        val blocks = ArrayList<DocxBlock>()
        var currentColumns: Int? = null
        val colWidthPt = columnImageWidthPt(contentLeft, contentRight, spaceTwips)

        fun ensureColumns(count: Int) {
            if (currentColumns == count) return
            val twips = if (count == 2) spaceTwips else 720
            blocks.add(
                DocxBlock.ColumnsStart(
                    columns = DocxColumns(count = count, spaceTwips = twips),
                    continuous = true
                )
            )
            currentColumns = count
        }

        for (band in layout.bands.indices) {
            val col0Blocks = buildFlowBlocks(
                layout.bands[band][0],
                contentLeft,
                split,
                pageWidthPt,
                pageHeightPt,
                colWidthPt
            )
            val col1Blocks = buildFlowBlocks(
                layout.bands[band][1],
                split,
                contentRight,
                pageWidthPt,
                pageHeightPt,
                colWidthPt
            )
            if (col0Blocks.isNotEmpty() || col1Blocks.isNotEmpty()) {
                ensureColumns(2)
                blocks.addAll(col0Blocks)
                if (col1Blocks.isNotEmpty()) {
                    blocks.add(DocxBlock.ColumnBreak)
                    blocks.addAll(col1Blocks)
                }
            }
            if (band < layout.spanItems.size) {
                val spanBlocks = buildSpanBlocks(
                    layout.spanItems[band],
                    contentLeft,
                    contentRight,
                    pageWidthPt,
                    pageHeightPt
                )
                if (spanBlocks.isNotEmpty()) {
                    ensureColumns(1)
                    blocks.addAll(spanBlocks)
                }
            }
        }
        return blocks
    }

    private fun buildFlowBlocks(
        items: List<FlowItem>,
        contentLeft: Float,
        contentRight: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        maxImageWidthPt: Float
    ): List<DocxBlock> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedWith(
            compareBy<FlowItem> { it.top }.thenBy { it.left }
        )
        val blocks = ArrayList<DocxBlock>()
        val pending = ArrayList<Segment>()
        for (item in sorted) {
            when (item) {
                is FlowItem.Text -> pending.add(item.segment)
                is FlowItem.FigureItem -> {
                    appendTextBlocks(
                        blocks,
                        pending,
                        contentLeft,
                        contentRight,
                        pageWidthPt,
                        pageHeightPt
                    )
                    blocks.add(scaleImageBlock(item.figure.image, maxImageWidthPt))
                }
                is FlowItem.RuleItem -> {
                    appendTextBlocks(
                        blocks,
                        pending,
                        contentLeft,
                        contentRight,
                        pageWidthPt,
                        pageHeightPt
                    )
                    blocks.add(toRuleBlock(item.rule))
                }
            }
        }
        appendTextBlocks(
            blocks,
            pending,
            contentLeft,
            contentRight,
            pageWidthPt,
            pageHeightPt
        )
        return applyCaptionKeepNext(blocks)
    }

    private fun buildSpanBlocks(
        span: SpanItem,
        contentLeft: Float,
        contentRight: Float,
        pageWidthPt: Float,
        pageHeightPt: Float
    ): List<DocxBlock> {
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(1f)
        return when (span) {
            is SpanItem.Text -> {
                val items = ArrayList<FlowItem>(span.segments.size)
                for (segment in span.segments) items.add(FlowItem.Text(segment))
                buildFlowBlocks(
                    items,
                    contentLeft,
                    contentRight,
                    pageWidthPt,
                    pageHeightPt,
                    contentWidth
                )
            }
            is SpanItem.FigureItem ->
                listOf(scaleImageBlock(span.figure.image, contentWidth))
            is SpanItem.RuleItem -> listOf(toRuleBlock(span.rule))
        }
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

    private fun computeColumnSpaceTwips(segments: List<Segment>, split: Float): Int {
        var leftRight = Float.NEGATIVE_INFINITY
        var rightLeft = Float.POSITIVE_INFINITY
        var hasLeft = false
        var hasRight = false
        for (segment in segments) {
            if (segment.left < split - 1f && segment.right > split + 1f) continue
            if (segment.centerX < split) {
                if (!hasLeft || segment.right > leftRight) leftRight = segment.right
                hasLeft = true
            } else {
                if (!hasRight || segment.left < rightLeft) rightLeft = segment.left
                hasRight = true
            }
        }
        val rawGutter = if (hasLeft && hasRight) rightLeft - leftRight else Float.NaN
        val gutter = if (rawGutter.isFinite()) {
            rawGutter.coerceIn(12f, 48f)
        } else {
            24f
        }
        return (gutter * 20f).roundToInt().coerceIn(120, 960)
    }

    private fun toRuleBlock(rule: Rule): DocxBlock.Rule {
        return DocxBlock.Rule(
            thicknessPt = rule.thicknessPt.coerceIn(
                RULE_MIN_THICKNESS_PT,
                RULE_MAX_THICKNESS_PT
            ),
            indentLeftTwips = 0,
            indentRightTwips = 0
        )
    }

    private fun bandFor(top: Float, spanBottoms: List<Float>, bandCount: Int): Int {
        var bandId = 0
        for (bottom in spanBottoms) {
            if (bottom <= top + 1.5f) bandId++
        }
        return bandId.coerceIn(0, bandCount - 1)
    }

    private fun appendTextBlocks(
        target: MutableList<DocxBlock>,
        pending: MutableList<Segment>,
        leftBound: Float,
        rightBound: Float,
        pageWidthPt: Float,
        pageHeightPt: Float
    ) {
        if (pending.isEmpty()) return
        val lines = pending.map { it.toLine() }
        pending.clear()
        val paragraphs = PdfTextLayout.buildParagraphs(
            lines,
            pageWidthPt,
            pageHeightPt,
            leftBound,
            rightBound
        )
        for (paragraph in paragraphs) {
            target.add(DocxBlock.Paragraph(paragraph))
        }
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
                    fontSize = fontSize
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
        return result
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

    private fun buildSegments(words: List<Word>): List<Segment> {
        val rows = collectRows(words)
        if (rows.isEmpty()) return emptyList()
        val preliminary = ArrayList<Segment>()
        for (row in rows) {
            appendRowSegments(row, preliminary, split = null, mergeMonoRows = false)
        }
        val prelimLeft = preliminary.minOfOrNull { it.left }
        val prelimRight = preliminary.maxOfOrNull { it.right }
        val split = if (prelimLeft != null && prelimRight != null) {
            detectColumnSplit(preliminary, prelimLeft, prelimRight)
        } else {
            null
        }
        val segments = ArrayList<Segment>(preliminary.size)
        for (row in rows) {
            appendRowSegments(row, segments, split = split, mergeMonoRows = true)
        }
        return segments
    }

    private fun collectRows(words: List<Word>): List<List<Word>> {
        val sorted = words.sortedWith(
            compareBy<Word> { it.baseline }.thenBy { it.left }
        )
        val rows = ArrayList<List<Word>>()
        val rowWords = ArrayList<Word>()
        var rowRefBaseline = 0f
        var rowMaxFont = 0f

        fun flushRow() {
            if (rowWords.isEmpty()) return
            rowWords.sortWith(compareBy<Word> { it.left }.thenBy { it.baseline })
            rows.add(ArrayList(rowWords))
            rowWords.clear()
        }

        for (word in sorted) {
            if (rowWords.isNotEmpty()) {
                val threshold = max(1.5f, 0.35f * max(word.fontSize, rowMaxFont))
                if (abs(word.baseline - rowRefBaseline) > threshold) {
                    flushRow()
                }
            }
            if (rowWords.isEmpty()) {
                rowRefBaseline = word.baseline
                rowMaxFont = word.fontSize
            } else if (word.fontSize > rowMaxFont) {
                rowMaxFont = word.fontSize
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
        mergeMonoRows: Boolean
    ) {
        if (row.isEmpty()) return
        val rowWords = row.sortedWith(compareBy<Word> { it.left }.thenBy { it.baseline })
        for (part in partitionRowParts(rowWords, split)) {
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
        val monoCount = words.count { isMonospaceRun(it.run) }
        return monoCount > 0 && (monoCount == words.size || monoCount * 2 > words.size)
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
                val threshold = max(10f, 1.5f * max(segMaxFont, word.fontSize))
                if (gap > threshold) flushSegment()
            }
            segWords.add(word)
            if (word.fontSize > segMaxFont) segMaxFont = word.fontSize
            if (word.right > segRight) segRight = word.right
        }
        flushSegment()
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

        for ((index, word) in words.withIndex()) {
            val run = word.run
            val runText = run.text
            if (index > 0 && textBuilder.isNotEmpty() && runText.isNotEmpty()) {
                val prevChar = textBuilder.last()
                val nextChar = runText.first()
                if (!prevChar.isWhitespace() &&
                    !nextChar.isWhitespace() &&
                    nextChar !in CLOSING_PUNCTUATION
                ) {
                    appendStyledText(runs, " ", run)
                    textBuilder.append(' ')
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
        val baseline = if (baselineCount > 0) baselineSum / baselineCount else 0f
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

        for (word in sorted) {
            val run = word.run
            val runText = run.text
            if (runText.isEmpty()) continue
            val prevStyle = previousStyle
            if (prevStyle != null) {
                val gap = word.left - previousRight
                val runSize = run.sizePt?.takeIf { it.isFinite() && it > 0f } ?: 0f
                val effectiveFont = max(word.fontSize.coerceAtLeast(MONO_MIN_FONT_SIZE), runSize)
                val charWidth = effectiveFont * MONO_CHAR_WIDTH_FACTOR
                val spaces = if (gap > 0.2f) {
                    (gap / charWidth).roundToInt().coerceAtLeast(1)
                } else {
                    0
                }
                if (spaces > 0) {
                    val spaceText = " ".repeat(spaces)
                    appendStyledText(runs, spaceText, prevStyle)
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
        }

        val text = textBuilder.toString()
        val baseline = if (baselineCount > 0) baselineSum / baselineCount else 0f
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

    private fun isMonospaceRun(run: DocxRun): Boolean {
        return run.fontFamily?.trim() == MONO_FONT_FAMILY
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

    private fun sameStyle(a: DocxRun, b: DocxRun): Boolean {
        return a.bold == b.bold &&
            a.italic == b.italic &&
            a.sizePt == b.sizePt &&
            a.fontFamily == b.fontFamily &&
            a.charSpacingTwips == b.charSpacingTwips
    }

    private fun detectColumnSplit(
        segments: List<Segment>,
        contentLeft: Float,
        contentRight: Float
    ): Float? {
        if (!contentLeft.isFinite() || !contentRight.isFinite()) return null
        val contentWidth = contentRight - contentLeft
        if (contentWidth < 180f) return null
        val columnWidthLimit = contentWidth * 0.6f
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

        val windowStart = floor(contentWidth * 0.30f).toInt().coerceIn(0, binCount - 1)
        val windowEnd = ceil(contentWidth * 0.70f).toInt().coerceIn(windowStart, binCount - 1)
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
        return split
    }

    private fun buildTwoColumnGroups(
        segments: List<Segment>,
        split: Float,
        contentLeft: Float,
        contentRight: Float
    ): List<FlowGroup> {
        val spanning = ArrayList<Segment>()
        val nonSpanning = ArrayList<Segment>()
        for (segment in segments) {
            if (segment.left < split - 1f && segment.right > split + 1f) {
                spanning.add(segment)
            } else {
                nonSpanning.add(segment)
            }
        }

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
                val sorted = bandSegments.sortedWith(
                    compareBy<Segment> { it.top }.thenBy { it.left }
                )
                val leftBound = if (col == 0) contentLeft else split
                val rightBound = if (col == 0) split else contentRight
                flow.add(FlowGroup(sorted.map { it.toLine() }, leftBound, rightBound))
            }
            if (band < spanGroups.size) {
                val sorted = spanGroups[band].sortedWith(
                    compareBy<Segment> { it.top }.thenBy { it.left }
                )
                flow.add(FlowGroup(sorted.map { it.toLine() }, contentLeft, contentRight))
            }
        }
        return flow
    }

    private fun buildSpanGroups(spanning: List<Segment>): List<List<Segment>> {
        if (spanning.isEmpty()) return emptyList()
        val sorted = spanning.sortedWith(
            compareBy<Segment> { it.top }.thenBy { it.left }
        )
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

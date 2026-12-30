package com.paperknifeplus.app.data.docx

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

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
    private const val CLOSING_PUNCTUATION = ".,;:!?%)]}"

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
        val sorted = words.sortedWith(
            compareBy<Word> { it.baseline }.thenBy { it.left }
        )
        val segments = ArrayList<Segment>()
        val rowWords = ArrayList<Word>()
        var rowRefBaseline = 0f
        var rowMaxFont = 0f

        fun flushRow() {
            if (rowWords.isEmpty()) return
            rowWords.sortWith(compareBy<Word> { it.left }.thenBy { it.baseline })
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

            for (word in rowWords) {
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
        return segments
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
            a.fontFamily == b.fontFamily
    }

    private fun detectColumnSplit(
        segments: List<Segment>,
        contentLeft: Float,
        contentRight: Float
    ): Float? {
        if (!contentLeft.isFinite() || !contentRight.isFinite()) return null
        val contentWidth = contentRight - contentLeft
        if (contentWidth < 180f || segments.size < 4) return null

        val binCount = ceil(contentWidth).toInt().coerceAtLeast(1)
        val diff = IntArray(binCount + 1)
        for (segment in segments) {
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

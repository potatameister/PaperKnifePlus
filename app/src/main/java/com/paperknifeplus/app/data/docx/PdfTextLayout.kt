package com.paperknifeplus.app.data.docx

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One physical line of PDF text with the geometry needed to infer paragraph
 * structure (alignment, indentation and spacing).
 */
data class PdfTextLine(
    val runs: List<DocxRun>,
    val leftPt: Float,
    val rightPt: Float,
    val baselineY: Float,
    val topY: Float,
    val bottomY: Float,
    val fontSizePt: Float,
    val text: String
)

/**
 * Pure-Kotlin layout pass that groups positioned PDF text lines into
 * [DocxParagraph]s with alignment, indentation and spacing.
 */
object PdfTextLayout {

    private const val DEFAULT_FONT_SIZE = 11f
    private const val LINE_HEIGHT_FACTOR = 1.2f
    private const val PARAGRAPH_GAP_FACTOR = 1.4f
    // Keep the raw source line pitch in twips (9.9626pt pitch -> 199 twips,
    // 10pt -> 200, 11pt -> 220, 8pt -> 160) so substituted font metrics match
    // the PDF line grid.
    private const val LINE_SPACING_FIT_FACTOR = 1.0f
    private const val SINGLE_LINE_BODY_MAX_FONT_SIZE = 11.5f
    private const val BOLD_SINGLE_LINE_BODY_MAX_FONT_SIZE = 10.5f
    private const val SINGLE_LINE_FALLBACK_PITCH_FACTOR = 1.107f
    private const val MAX_INDENT_TWIPS = 3600
    private const val MIN_TAB_INDENT_TWIPS = -720
    private const val CONTINUATION_STOP_TOLERANCE_PT = 4f
    private const val SHORT_LINE_PARAGRAPH_GAP_PT = 22f
    private const val FLUSH_RIGHT_EDGE_TOLERANCE_PT = 4f
    private const val MAX_SPACE_AFTER_TWIPS = 12000
    private const val MIN_EXTRA_SPACE_PT = 1.5f
    private const val MONO_FONT_FAMILY = "Courier New"
    private const val MONO_CHAR_WIDTH_FACTOR = 0.6f
    private const val MONO_MIN_FONT_SIZE = 4f
    private const val MONO_MAX_PITCH_FACTOR = 2.2f
    private const val MONO_MIN_MAX_GAP_PT = 18f
    // Google Docs clamps line pitch below 1.15x the font size up to single
    // spacing, so every positive exact pitch is pinned to at least this value
    // (in twips, 1.15 * 20 = 23 per point) to render the same height in
    // LibreOffice and Google Docs.
    private const val PROSE_MIN_PITCH_TWIPS_PER_POINT = 23f
    private const val CODE_BLOCK_LEADING_SPACES = 2
    private const val HEADING_MAX_CHARS = 120
    private val NUMBERED_START = Regex("""^(\d{1,2}|[a-zA-Z])[.)]\s""")
    private val REFERENCE_START = Regex("""^\[\d+\]\s""")
    private val NUMBERED_TABLE_ROW = Regex("""^(\d+)[ \t]{2,}(\S.*)$""")
    private val NUMBERED_TABLE_ROW_PREFIX = Regex("""^\d+[ \t]{2,}\S""")
    private val CAPTION_REGEX = Regex(
        """^(Figure|Fig\.|Table|Listing|Algorithm)\s+[0-9A-Za-z]+""",
        RegexOption.IGNORE_CASE
    )
    private val CAPTION_TRACKING_REGEX = Regex("""^(Figure|Table)\s+\d+[.:]""")
    private val BULLET_CHARS = setOf('\u2022', '\u25CF', '\u25AA', '\u25E6', '\u2023', '\u2013', '-', '*')
    private val BULLET_MARKER_CHARS = setOf(
        '\u2022', '\u00B7', '\u2023', '\u25E6', '\u25AA', '\u2043', '*'
    )

    private data class Line(
        val runs: List<DocxRun>,
        val left: Float,
        val right: Float,
        val baseline: Float,
        val top: Float,
        val bottom: Float,
        val fontSize: Float,
        val text: String,
        val isMarkerStart: Boolean
    )

    private data class BodyBounds(
        val left: Float,
        val right: Float,
        val width: Float,
        val pageCenter: Float,
        val pageWidthValid: Boolean,
        val explicitBounds: Boolean = false
    )

    private data class ParagraphDraft(
        val runs: List<DocxRun>,
        val alignment: DocxAlignment,
        val indentLeftTwips: Int,
        val firstLineIndentTwips: Int,
        val firstBaseline: Float,
        val lastBaseline: Float,
        val firstFontSize: Float,
        val lastFontSize: Float,
        val dominantFontSize: Float = firstFontSize,
        val spaceAfterTwips: Int = 0,
        val lineSpacingTwips: Int = 0,
        val lineSpacingRule: DocxLineRule = DocxLineRule.EXACT,
        val tabStopsTwips: List<Int> = emptyList(),
        val needsCommonTabStop: Boolean = false,
        val wrappedLineCount: Int = 0
    )

    fun buildParagraphs(
        lines: List<PdfTextLine>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        contentLeftPt: Float? = null,
        contentRightPt: Float? = null,
        columnRightEdgePt: Float? = null,
        fallbackPitchRatio: Float? = null
    ): List<DocxParagraph> {
        val sanitized = sanitizeLines(lines)
        if (sanitized.isEmpty()) return emptyList()

        val body = computeBody(sanitized, pageWidthPt, contentLeftPt, contentRightPt)
        val groups = groupLines(sanitized, body, columnRightEdgePt)
        val sourcePitchRatio = computeSourcePitchRatio(groups, body) ?: fallbackPitchRatio
        val drafts = groups
            .map { buildParagraphDraft(it, body, sourcePitchRatio) }
            .toMutableList()
        val commonTabStopTwips = commonSiblingTabStopTwips(drafts)
        if (commonTabStopTwips != null) {
            for (index in drafts.indices) {
                val draft = drafts[index]
                if (draft.needsCommonTabStop && draft.tabStopsTwips.isEmpty()) {
                    drafts[index] = draft.copy(
                        tabStopsTwips = listOf(commonTabStopTwips),
                        needsCommonTabStop = false
                    )
                }
            }
        }
        for (index in 1 until drafts.size) {
            val previous = drafts[index - 1]
            val current = drafts[index]
            if (isTabbedRowDraft(previous) &&
                !isTabbedRowDraft(current) &&
                current.alignment == DocxAlignment.CENTER
            ) {
                val continuationIndent = previous.tabStopsTwips
                    .lastOrNull { it > 0 }
                val currentFirstLineLeft = groups[index].firstOrNull()?.left ?: Float.NaN
                val previousStopAbsX = if (continuationIndent != null) {
                    body.left + continuationIndent / 20f
                } else {
                    Float.NaN
                }
                val nearPreviousStop = continuationIndent != null &&
                    currentFirstLineLeft.isFinite() &&
                    previousStopAbsX.isFinite() &&
                    abs(currentFirstLineLeft - previousStopAbsX) <=
                    CONTINUATION_STOP_TOLERANCE_PT
                if (continuationIndent != null && nearPreviousStop) {
                    drafts[index] = current.copy(
                        alignment = DocxAlignment.LEFT,
                        indentLeftTwips = continuationIndent,
                        firstLineIndentTwips = 0
                    )
                }
            }
        }

        for (index in 0 until drafts.size - 1) {
            val current = drafts[index]
            val next = drafts[index + 1]
            val gap = next.firstBaseline - current.lastBaseline
            val prevFont = current.lastFontSize
            val nextFont = next.firstFontSize
            val prevPitch = current.lineSpacingTwips / 20f
            val nextPitch = next.lineSpacingTwips / 20f
            val naturalPt = when {
                prevPitch > 0f && nextPitch > 0f -> nextPitch
                prevPitch > 0f && nextPitch <= 0f -> nextFont * 1.114f
                prevPitch <= 0f && nextPitch > 0f ->
                    nextPitch + max(0f, prevFont - nextFont) * 0.2f
                else -> max(prevFont, nextFont) * LINE_HEIGHT_FACTOR
            }
            val extra = gap - naturalPt
            var spaceAfter = current.spaceAfterTwips
            if (extra > MIN_EXTRA_SPACE_PT) {
                spaceAfter = (extra * 20f).roundToInt().coerceIn(0, MAX_SPACE_AFTER_TWIPS)
            }
            if (spaceAfter != current.spaceAfterTwips) {
                drafts[index] = current.copy(spaceAfterTwips = spaceAfter)
            }
        }

        return drafts.map { draft ->
            val paragraphText = draft.runs.joinToString("") { it.text }.trim()
            val caption = isCaptionText(paragraphText)
            val heading = !caption &&
                paragraphText.isNotEmpty() &&
                paragraphText.length <= HEADING_MAX_CHARS &&
                dominantBold(draft.runs)
            DocxParagraph(
                runs = draft.runs,
                alignment = draft.alignment,
                spaceBeforeTwips = 0,
                spaceAfterTwips = draft.spaceAfterTwips,
                indentLeftTwips = draft.indentLeftTwips,
                firstLineIndentTwips = draft.firstLineIndentTwips,
                lineSpacingTwips = draft.lineSpacingTwips,
                lineSpacingRule = draft.lineSpacingRule,
                keepNext = heading,
                keepLines = heading || caption,
                tabStopsTwips = draft.tabStopsTwips,
                wrappedLineCount = draft.wrappedLineCount
            )
        }
    }

    private fun sanitizeLines(lines: List<PdfTextLine>): List<Line> {
        val result = ArrayList<Line>(lines.size)
        var previousBaseline: Float? = null
        for (raw in lines) {
            val runs = raw.runs.filter { it.text.isNotEmpty() }
            if (runs.isEmpty()) continue
            val runsText = runs.joinToString("") { it.text }
            val text = (if (raw.text.isNotBlank()) raw.text else runsText).trim()
            if (text.isEmpty()) continue

            val runFontSize = runs.mapNotNull { it.sizePt }
                .filter { it.isFinite() && it > 0f }
                .maxOrNull() ?: 0f
            val rawFontSize = raw.fontSizePt
            val fontSize = when {
                rawFontSize.isFinite() && rawFontSize > 0f -> rawFontSize
                runFontSize > 0f -> runFontSize
                else -> DEFAULT_FONT_SIZE
            }

            var left = if (raw.leftPt.isFinite()) raw.leftPt else 0f
            var right = if (raw.rightPt.isFinite()) raw.rightPt else left
            if (right < left) {
                val swap = left
                left = right
                right = swap
            }
            val baseline = if (raw.baselineY.isFinite()) {
                raw.baselineY
            } else {
                previousBaseline?.let { it + fontSize * LINE_HEIGHT_FACTOR } ?: fontSize
            }
            val top = if (raw.topY.isFinite()) minOf(raw.topY, baseline) else baseline - fontSize
            val bottom = if (raw.bottomY.isFinite()) maxOf(raw.bottomY, baseline) else baseline

            result.add(
                Line(
                    runs = runs,
                    left = left,
                    right = right,
                    baseline = baseline,
                    top = top,
                    bottom = bottom,
                    fontSize = fontSize,
                    text = text,
                    isMarkerStart = isMarkerStart(text)
                )
            )
            previousBaseline = baseline
        }
        return result
    }

    private fun isMarkerStart(text: String): Boolean {
        val trimmed = text.trimStart()
        if (trimmed.isEmpty()) return false
        if (trimmed[0] in BULLET_CHARS) {
            if (trimmed.length == 1) return true
            if (trimmed[1].isWhitespace()) return true
        }
        return NUMBERED_START.containsMatchIn(trimmed)
    }

    private fun isReferenceStart(text: String): Boolean {
        return REFERENCE_START.containsMatchIn(text.trim())
    }

    private fun isNumberedTableRowStart(text: String): Boolean {
        return NUMBERED_TABLE_ROW_PREFIX.containsMatchIn(text.trim())
    }

    private fun isNumberedRowMarkerCell(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.isNotEmpty() &&
            trimmed.length <= 3 &&
            trimmed.all { it.isDigit() }
    }

    private fun isSingleLineCaptionText(text: String): Boolean {
        return CAPTION_TRACKING_REGEX.containsMatchIn(text.trim())
    }

    private fun computeBody(
        lines: List<Line>,
        pageWidthPt: Float,
        contentLeftPt: Float?,
        contentRightPt: Float?
    ): BodyBounds {
        val counts = LinkedHashMap<Int, Int>()
        for (line in lines) {
            val key = line.left.roundToInt()
            counts[key] = (counts[key] ?: 0) + 1
        }
        val minLeft = lines.minOf { it.left }
        val requiredRepeats = max(2, ceil(lines.size * 0.25f).toInt())
        val mostCommon = counts.entries
            .filter { it.value >= requiredRepeats }
            .maxByOrNull { it.value }
        val bodyLeft = mostCommon?.key?.toFloat() ?: minLeft

        val maxRight = lines.maxOf { it.right }
        val rightCounts = LinkedHashMap<Int, Int>()
        for (line in lines) {
            val key = line.right.roundToInt()
            rightCounts[key] = (rightCounts[key] ?: 0) + 1
        }
        val requiredRightRepeats = max(2, ceil(lines.size * 0.25f).toInt())
        val mostCommonRight = rightCounts.entries
            .filter { it.value >= requiredRightRepeats }
            .maxByOrNull { it.value }
        val robustRight = mostCommonRight?.key?.toFloat() ?: maxRight
        val explicitLeft = contentLeftPt
        val explicitRight = contentRightPt
        if (explicitLeft != null && explicitRight != null &&
            explicitLeft.isFinite() && explicitRight.isFinite() &&
            explicitRight > explicitLeft
        ) {
            val explicitBodyLeft = explicitLeft
            val bodyRight = when {
                mostCommonRight != null && robustRight > explicitBodyLeft -> robustRight
                explicitRight > explicitBodyLeft -> explicitRight
                else -> robustRight
            }
            return BodyBounds(
                left = explicitBodyLeft,
                right = bodyRight,
                width = (bodyRight - explicitBodyLeft).coerceAtLeast(1f),
                pageCenter = (explicitLeft + explicitRight) / 2f,
                pageWidthValid = true,
                explicitBounds = true
            )
        }

        var anchoredBodyLeft = bodyLeft
        val pageValid = pageWidthPt.isFinite() && pageWidthPt > 0f
        if (pageValid) {
            val marginGuess = pageWidthPt * 0.12f
            // If every line sits inside the usual margin and the text block is
            // narrow, anchor the body to the typical page margin.
            if (anchoredBodyLeft > marginGuess &&
                (maxRight - anchoredBodyLeft) < pageWidthPt * 0.5f
            ) {
                anchoredBodyLeft = marginGuess
            }
        }

        val bodyRight = when {
            robustRight <= anchoredBodyLeft && pageValid -> pageWidthPt
            robustRight <= anchoredBodyLeft -> anchoredBodyLeft + 1f
            pageValid -> max(robustRight, pageWidthPt * 0.88f)
            else -> robustRight
        }
        val pageCenter = if (pageValid) pageWidthPt / 2f else (anchoredBodyLeft + bodyRight) / 2f
        return BodyBounds(
            left = anchoredBodyLeft,
            right = bodyRight,
            width = (bodyRight - anchoredBodyLeft).coerceAtLeast(1f),
            pageCenter = pageCenter,
            pageWidthValid = pageValid
        )
    }

    private fun groupLines(
        lines: List<Line>,
        body: BodyBounds,
        columnRightEdgePt: Float?
    ): List<List<Line>> {
        val groups = mutableListOf<MutableList<Line>>()
        for ((index, line) in lines.withIndex()) {
            if (index == 0) {
                groups.add(mutableListOf(line))
                continue
            }
            val previous = lines[index - 1]
            val previousMono = isMonospaceLine(previous)
            val currentMono = isMonospaceLine(line)
            if (!previousMono && !currentMono && isSameBaselineRow(previous, line)) {
                groups.last().add(line)
                continue
            }
            val currentGroup = groups.last()
            val tabbedReferenceEntry = currentGroup.size >= 2 &&
                isReferenceStart(currentGroup[0].text) &&
                isSameBaseline(currentGroup[0], currentGroup[1])
            if (tabbedReferenceEntry && !isReferenceStart(line.text)) {
                currentGroup.add(line)
                continue
            }
            val previousWasTabbedRowCell = !previousMono && !currentMono &&
                index >= 2 && isSameBaselineRow(lines[index - 2], previous)
            val currentStartsNumberedTabbedRow = !currentMono &&
                index + 1 < lines.size &&
                !isMonospaceLine(lines[index + 1]) &&
                isSameBaselineRow(line, lines[index + 1]) &&
                isNumberedRowMarkerCell(line.text)
            if (previousWasTabbedRowCell ||
                currentStartsNumberedTabbedRow ||
                startsNewParagraph(previous, line, body, columnRightEdgePt, currentGroup)
            ) {
                groups.add(mutableListOf(line))
            } else {
                groups.last().add(line)
            }
        }
        return groups
    }

    private fun baselineTolerance(previous: Line, current: Line): Float {
        val maxFont = max(previous.fontSize, current.fontSize)
        val minFont = kotlin.math.min(previous.fontSize, current.fontSize)
        if (minFont.isFinite() && minFont > 0f && maxFont > minFont * 2f) {
            return max(1.5f, 0.35f * minFont)
        }
        return max(1.5f, 0.35f * maxFont)
    }

    private fun isSameBaseline(previous: Line, current: Line): Boolean {
        return abs(current.baseline - previous.baseline) <= baselineTolerance(previous, current)
    }

    private fun isSameBaselineRow(previous: Line, current: Line): Boolean {
        return isSameBaseline(previous, current) &&
            current.left >= previous.right - 1f
    }

    private fun startsNewParagraph(
        previous: Line,
        current: Line,
        body: BodyBounds,
        columnRightEdgePt: Float?,
        currentGroup: List<Line> = emptyList()
    ): Boolean {
        val previousMono = isMonospaceLine(previous)
        val currentMono = isMonospaceLine(current)
        if (previousMono && currentMono) {
            val monoGap = current.baseline - previous.baseline
            if (!monoGap.isFinite() || monoGap <= 0f) return true
            val maxGap = max(
                max(previous.fontSize, current.fontSize) * MONO_MAX_PITCH_FACTOR,
                MONO_MIN_MAX_GAP_PT
            )
            return monoGap > maxGap
        }
        if (previousMono != currentMono) return true

        if (isReferenceStart(current.text)) return true
        if (isReferenceStart(previous.text)) {
            val indentedContinuation = current.left > previous.left + max(2f, current.fontSize * 0.3f) &&
                current.left - body.left > max(6f, current.fontSize * 0.8f)
            val endsHyphen = previous.text.endsWith("-") ||
                previous.text.endsWith("\u2011")
            if (indentedContinuation || endsHyphen) return false
        }
        if (current.isMarkerStart) return true
        if (isNumberedTableRowStart(current.text) &&
            !isSameBaselineRow(previous, current)
        ) {
            return true
        }

        val gap = current.baseline - previous.baseline
        if (!gap.isFinite() || gap <= 0f) return true
        val normalSpacing = max(previous.fontSize, current.fontSize) * LINE_HEIGHT_FACTOR
        if (gap > normalSpacing * PARAGRAPH_GAP_FACTOR) return true

        val maxSize = max(previous.fontSize, current.fontSize).coerceAtLeast(0.1f)
        if (abs(current.fontSize - previous.fontSize) / maxSize > 0.15f) return true

        val previousStyle = primaryRun(previous.runs)
        val currentStyle = primaryRun(current.runs)
        if (previousStyle?.fontFamily != currentStyle?.fontFamily) return true
        if (dominantBold(previous.runs) != dominantBold(current.runs)) return true

        if (isCenteredContinuation(previous, current, body)) return false

        val endsHyphen = previous.text.endsWith("-") || previous.text.endsWith("\u2011")
        val columnRightEdge = if (columnRightEdgePt != null &&
            columnRightEdgePt.isFinite() &&
            columnRightEdgePt > body.right
        ) {
            columnRightEdgePt
        } else {
            body.right
        }
        if (!endsHyphen &&
            endsWithShortLineAfterFlushRightGroup(previous, currentGroup, columnRightEdge)
        ) {
            return true
        }
        val shortThreshold = columnRightEdge - max(previous.fontSize * 2f, body.width * 0.12f)
        if (!endsHyphen && previous.right < shortThreshold) return true

        val indentThreshold = max(6f, current.fontSize * 0.8f)
        val deltaThreshold = max(4f, current.fontSize * 0.5f)
        val currentLooksIndented = current.left - body.left > indentThreshold &&
            current.left - previous.left > deltaThreshold
        if (currentLooksIndented &&
            !(previous.isMarkerStart && current.left > previous.left) &&
            !sharesRightEdge(previous, current, body)
        ) {
            return true
        }

        return false
    }

    private fun endsWithShortLineAfterFlushRightGroup(
        previous: Line,
        group: List<Line>,
        rightEdge: Float
    ): Boolean {
        if (group.size < 2) return false
        if (!previous.right.isFinite() || !rightEdge.isFinite()) return false
        val shortGap = rightEdge - previous.right
        if (shortGap <= SHORT_LINE_PARAGRAPH_GAP_PT) return false
        var flushCount = 0
        var maxFlushRight = Float.NEGATIVE_INFINITY
        for (line in group) {
            if (!line.right.isFinite()) continue
            if (abs(line.right - rightEdge) <= FLUSH_RIGHT_EDGE_TOLERANCE_PT) {
                flushCount++
                if (line.right > maxFlushRight) maxFlushRight = line.right
            }
        }
        if (flushCount < 2) return false
        if (flushCount * 2 < group.size) return false
        return maxFlushRight.isFinite() &&
            previous.right < maxFlushRight - FLUSH_RIGHT_EDGE_TOLERANCE_PT
    }

    private fun isCenteredContinuation(
        previous: Line,
        current: Line,
        body: BodyBounds
    ): Boolean {
        val centerTol = max(2.5f, max(previous.fontSize, current.fontSize) * 0.25f)
        val previousCenter = (previous.left + previous.right) / 2f
        val currentCenter = (current.left + current.right) / 2f
        if (!previousCenter.isFinite() || !currentCenter.isFinite()) return false
        if (abs(previousCenter - currentCenter) > centerTol) return false
        val mid = (previousCenter + currentCenter) / 2f
        val pageTol = max(8f, body.width * 0.05f)
        return abs(mid - body.pageCenter) <= pageTol
    }

    private fun sharesRightEdge(previous: Line, current: Line, body: BodyBounds): Boolean {
        val tol = max(2.5f, max(previous.fontSize, current.fontSize) * 0.25f)
        val nearMarginTol = max(tol, body.width * 0.04f)
        return abs(previous.right - current.right) <= tol &&
            body.right - max(previous.right, current.right) <= nearMarginTol
    }

    private fun isMonospaceRun(run: DocxRun): Boolean {
        return run.fontFamily?.trim() == MONO_FONT_FAMILY
    }

    private fun isMonospaceLine(line: Line): Boolean {
        val nonBlankRuns = line.runs.filter { it.text.isNotBlank() }
        if (nonBlankRuns.isEmpty()) return false
        val monoCount = nonBlankRuns.count { isMonospaceRun(it) }
        return monoCount > 0 && monoCount * 2 >= nonBlankRuns.size
    }

    private fun isPureMonospaceLine(line: Line): Boolean {
        val nonBlankRuns = line.runs.filter { it.text.isNotBlank() }
        return nonBlankRuns.isNotEmpty() && nonBlankRuns.all { isMonospaceRun(it) }
    }

    private fun primaryRun(runs: List<DocxRun>): DocxRun? {
        if (runs.isEmpty()) return null
        return runs.firstOrNull { it.text.isNotBlank() } ?: runs.first()
    }

    private fun dominantFontSize(runs: List<DocxRun>, fallback: Float): Float {
        val counts = LinkedHashMap<Float, Int>()
        for (run in runs) {
            if (run.text.isBlank()) continue
            val size = run.sizePt?.takeIf { it.isFinite() && it > 0f } ?: fallback
            counts[size] = (counts[size] ?: 0) + run.text.length
        }
        return counts.maxByOrNull { it.value }?.key ?: fallback
    }

    private fun dominantBold(runs: List<DocxRun>): Boolean {
        var boldChars = 0
        var totalChars = 0
        for (run in runs) {
            if (run.text.isBlank()) continue
            val length = run.text.length
            totalChars += length
            if (run.bold) boldChars += length
        }
        return totalChars > 0 && boldChars * 2 > totalChars
    }

    private fun isCaptionText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.isNotEmpty() && CAPTION_REGEX.containsMatchIn(trimmed)
    }

    private fun computeSourcePitchRatio(groups: List<List<Line>>, body: BodyBounds): Float? {
        val ratios = ArrayList<Float>()
        for (group in groups) {
            if (group.size < 2) continue
            if (isCenteredOrRightGroup(group, body)) continue
            val maxFontSize = group.maxOf { it.fontSize }
            if (!maxFontSize.isFinite() || maxFontSize <= 0f) continue
            val spacing = computeMeasuredLineSpacingTwips(group)
            if (spacing <= 0) continue
            val ratio = spacing / (maxFontSize * 20f)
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

    private fun isCenteredOrRightGroup(group: List<Line>, body: BodyBounds): Boolean {
        val isMonoGroup = group.all { isMonospaceLine(it) }
        val hasTabRows = !isMonoGroup && (1 until group.size).any { index ->
            isSameBaseline(group[index - 1], group[index])
        }
        val alignment = if (hasTabRows) {
            DocxAlignment.LEFT
        } else {
            computeAlignment(group, body)
        }
        return alignment == DocxAlignment.CENTER || alignment == DocxAlignment.RIGHT
    }

    private fun buildParagraphDraft(
        group: List<Line>,
        body: BodyBounds,
        sourcePitchRatio: Float?
    ): ParagraphDraft {
        val runs = mutableListOf<DocxRun>()
        val isMonoGroup = group.all { isMonospaceLine(it) }
        val hasTabRows = !isMonoGroup && (1 until group.size).any { index ->
            isSameBaseline(group[index - 1], group[index])
        }
        val alignment = if (hasTabRows) {
            DocxAlignment.LEFT
        } else {
            computeAlignment(group, body)
        }
        val reflowProse = shouldReflowProse(group, body, isMonoGroup, hasTabRows, alignment)
        val tabStopPositionsTwips = mutableListOf<Int>()
        if (isMonoGroup) {
            buildMonospaceGroupRuns(runs, group)
        } else {
            for ((index, line) in group.withIndex()) {
                if (index > 0) {
                    val previousLine = group[index - 1]
                    if (hasTabRows && isSameBaseline(previousLine, line)) {
                        val lineStyle = line.runs.firstOrNull { it.text.isNotEmpty() }
                            ?: line.runs.first()
                        appendTextWithStyle(runs, "\t", lineStyle)
                        val stop = ((line.left - body.left) * 20f).roundToInt()
                        if (stop >= 0) tabStopPositionsTwips.add(stop)
                    } else if (reflowProse) {
                        // Reflow prose paragraphs so the engine wraps the text
                        // naturally instead of forcing every PDF source line
                        // break (which inflates rows when a substituted font
                        // runs wider than the original).
                        if (!isHyphenFragmentJoin(previousLine, line)) {
                            appendProseSpace(runs, line)
                        }
                    } else {
                        // Preserve the PDF line break for code, tabbed rows,
                        // centered/right blocks and other non-prose content.
                        val lineStyle = line.runs.firstOrNull { it.text.isNotEmpty() }
                            ?: line.runs.first()
                        appendTextWithStyle(runs, "\n", lineStyle)
                    }
                }
                appendRuns(runs, line.runs)
            }
        }
        var needsCommonTabStop = false
        if (!isMonoGroup && !hasTabRows && group.size == 1) {
            val replaced = splitNumberedTableRowRuns(runs)
            if (replaced != null) {
                runs.clear()
                runs.addAll(replaced)
                needsCommonTabStop = true
            }
        }
        var indentLeftTwips = 0
        var firstLineIndentTwips = 0
        if (isMonoGroup) {
            if (alignment == DocxAlignment.CENTER || alignment == DocxAlignment.RIGHT) {
                indentLeftTwips = 0
                firstLineIndentTwips = 0
            } else {
                val monoLeft = group.minOf { it.left }
                indentLeftTwips = ((monoLeft - body.left) * 20f)
                    .roundToInt()
                    .coerceIn(0, MAX_INDENT_TWIPS)
                firstLineIndentTwips = 0
            }
        } else if (hasTabRows) {
            val groupFirstLine = group.first()
            val continuationLines = group.dropWhile { isSameBaseline(groupFirstLine, it) }
            if (isReferenceStart(groupFirstLine.text) && continuationLines.isNotEmpty()) {
                val continuationLeft = continuationLines.minOf { it.left }
                val baseIndent = max(0f, continuationLeft - body.left)
                indentLeftTwips = (baseIndent * 20f).roundToInt()
                    .coerceIn(0, MAX_INDENT_TWIPS)
                var firstTwips = ((groupFirstLine.left - continuationLeft) * 20f).roundToInt()
                    .coerceIn(-MAX_INDENT_TWIPS, MAX_INDENT_TWIPS)
                if (firstTwips < 0) firstTwips = max(firstTwips, -indentLeftTwips)
                firstLineIndentTwips = firstTwips
            } else {
                val groupMinLeft = group.minOf { it.left }
                indentLeftTwips = ((groupMinLeft - body.left) * 20f)
                    .roundToInt()
                    .coerceIn(MIN_TAB_INDENT_TWIPS, MAX_INDENT_TWIPS)
                firstLineIndentTwips = 0
            }
        } else if (alignment == DocxAlignment.LEFT || alignment == DocxAlignment.JUSTIFY) {
            val first = group.first()
            val continuationLeft = if (group.size > 1) {
                group.drop(1).minOf { it.left }
            } else {
                first.left
            }
            val baseIndent = max(0f, continuationLeft - body.left)
            val firstDelta = first.left - (body.left + baseIndent)
            indentLeftTwips = (baseIndent * 20f).roundToInt().coerceIn(0, MAX_INDENT_TWIPS)
            var firstTwips = (firstDelta * 20f).roundToInt().coerceIn(-MAX_INDENT_TWIPS, MAX_INDENT_TWIPS)
            if (firstTwips < 0) firstTwips = max(firstTwips, -indentLeftTwips)
            firstLineIndentTwips = firstTwips
        }

        val tabStopsTwips = if (hasTabRows) {
            val computedStops = tabStopPositionsTwips.asSequence()
                .filter { it > 0 }
                .map { it.coerceAtMost(31680) }
                .distinct()
                .sorted()
                .toMutableList()
            if (computedStops.isNotEmpty()) {
                val columnWidthTwips = ((body.right - body.left) * 20f).roundToInt()
                val firstRow = group.takeWhile { isSameBaseline(group.first(), it) }
                val lastSegment = firstRow.last()
                val lastWidthTwips = ((lastSegment.right - lastSegment.left) * 20f).roundToInt()
                val maxLastStop = columnWidthTwips - lastWidthTwips - 2
                if (maxLastStop > 0 && computedStops.last() > maxLastStop) {
                    val previousStop = if (computedStops.size > 1) {
                        computedStops[computedStops.lastIndex - 1]
                    } else {
                        0
                    }
                    if (maxLastStop > previousStop) {
                        computedStops[computedStops.lastIndex] = maxLastStop
                    }
                }
            }
            computedStops
        } else {
            emptyList()
        }

        val firstLine = group.first()
        val lastLine = group.last()
        val measuredLineSpacing = computeMeasuredLineSpacingTwips(group)
        val maxFontSize = group.maxOf { it.fontSize }
        val lineSpacingTwips = when {
            measuredLineSpacing > 0 -> measuredLineSpacing
            group.size == 1 -> singleLineSpacingTwips(
                maxFontSize,
                sourcePitchRatio,
                isBoldSingleLine(firstLine.runs)
            )
            hasTabRows -> tabbedRowSpacingTwips(maxFontSize, sourcePitchRatio)
            else -> 0
        }
        val effectiveLineSpacingTwips = if (lineSpacingTwips > 0) {
            maxOf(lineSpacingTwips, linePitchFloorTwips(group, maxFontSize))
        } else {
            lineSpacingTwips
        }
        val widenedRuns = widenBulletMarkerSpace(runs)
        val effectiveRuns = if (group.size == 1 && isSingleLineCaptionText(firstLine.text)) {
            widenedRuns.map { run ->
                if (run.fontFamily?.trim() == "Times New Roman" &&
                    run.charSpacingTwips != 0
                ) {
                    run.copy(charSpacingTwips = 0)
                } else {
                    run
                }
            }
        } else {
            widenedRuns
        }
        return ParagraphDraft(
            runs = effectiveRuns,
            alignment = alignment,
            indentLeftTwips = indentLeftTwips,
            firstLineIndentTwips = firstLineIndentTwips,
            firstBaseline = firstLine.baseline,
            lastBaseline = lastLine.baseline,
            firstFontSize = firstLine.fontSize,
            lastFontSize = lastLine.fontSize,
            dominantFontSize = dominantFontSize(effectiveRuns, firstLine.fontSize),
            lineSpacingTwips = effectiveLineSpacingTwips,
            lineSpacingRule = DocxLineRule.EXACT,
            tabStopsTwips = tabStopsTwips,
            needsCommonTabStop = needsCommonTabStop && tabStopsTwips.isEmpty(),
            wrappedLineCount = if (reflowProse) group.size else 0
        )
    }

    /**
     * Prose paragraphs (left/justified wrapped text) are space-joined so the
     * DOCX engine re-wraps them naturally. Monospace code blocks, tabbed rows,
     * centered/right blocks and leading-indented code blocks keep their hard
     * line breaks.
     */
    private fun shouldReflowProse(
        group: List<Line>,
        body: BodyBounds,
        isMonoGroup: Boolean,
        hasTabRows: Boolean,
        alignment: DocxAlignment
    ): Boolean {
        if (isMonoGroup || hasTabRows) return false
        if (group.size < 2) return false
        if (alignment != DocxAlignment.LEFT && alignment != DocxAlignment.JUSTIFY) return false
        if (group.any { line -> line.runs.any { it.text.contains('\t') } }) return false
        if (isLeadingIndentedBlock(group, body)) return false
        return true
    }

    private fun isLeadingIndentedBlock(group: List<Line>, body: BodyBounds): Boolean {
        if (group.all { line -> leadingSpaceCount(line) >= CODE_BLOCK_LEADING_SPACES }) {
            return true
        }
        if (!body.left.isFinite()) return false
        val maxFontSize = group.maxOf { it.fontSize }
        if (!maxFontSize.isFinite() || maxFontSize <= 0f) return false
        val threshold = max(8f, maxFontSize * 0.8f)
        if (!threshold.isFinite() || threshold <= 0f) return false
        return group.all { line ->
            line.left.isFinite() && line.left - body.left >= threshold
        }
    }

    private fun leadingSpaceCount(line: Line): Int {
        val first = line.runs.firstOrNull { it.text.isNotEmpty() } ?: return 0
        return first.text.takeWhile { it == ' ' || it == '\u00A0' }.length
    }

    /**
     * A true line-end hyphen fragment ("com-" + "pile", "Springer-" + "Verlag",
     * "982-" + "1003") joins with no inserted space and keeps the hyphen, so
     * engines can still break there and compound words are not corrupted. A
     * standalone dash ("client -" + "http") is spaced normally.
     */
    private fun isHyphenFragmentJoin(previous: Line, current: Line): Boolean {
        val prevText = previous.text.trimEnd()
        if (prevText.length < 2) return false
        val last = prevText[prevText.length - 1]
        if (last != '-' && last != '\u2011') return false
        if (!prevText[prevText.length - 2].isLetterOrDigit()) return false
        val first = current.text.trimStart().firstOrNull() ?: return false
        return first.isLetterOrDigit()
    }

    private fun appendProseSpace(target: MutableList<DocxRun>, line: Line) {
        val previousRun = target.lastOrNull { it.text.isNotEmpty() }
        val nextRun = line.runs.firstOrNull { it.text.isNotEmpty() } ?: line.runs.first()
        val previousEndsBlank = previousRun?.text?.lastOrNull()?.isWhitespace() == true
        val nextStartsBlank = nextRun.text.firstOrNull()?.isWhitespace() == true
        if (previousEndsBlank || nextStartsBlank) return
        appendTextWithStyle(target, " ", nextRun)
    }

    private fun linePitchFloorTwips(group: List<Line>, fallbackFontSize: Float): Int {
        val runFontSize = group.asSequence()
            .flatMap { it.runs.asSequence() }
            .mapNotNull { it.sizePt }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull()
        val pitchFontSize = runFontSize ?: fallbackFontSize
        if (!pitchFontSize.isFinite() || pitchFontSize <= 0f) return 0
        return (pitchFontSize * PROSE_MIN_PITCH_TWIPS_PER_POINT).roundToInt()
    }

    private fun commonSiblingTabStopTwips(drafts: List<ParagraphDraft>): Int? {
        val stops = LinkedHashSet<Int>()
        for (draft in drafts) {
            if (draft.needsCommonTabStop) continue
            if (!isTabbedRowDraft(draft)) continue
            for (stop in draft.tabStopsTwips) {
                if (stop > 0) stops.add(stop)
            }
        }
        return if (stops.size == 1) stops.first() else null
    }

    private fun isTabbedRowDraft(draft: ParagraphDraft): Boolean {
        return draft.tabStopsTwips.isNotEmpty() ||
            draft.runs.any { it.text.contains('\t') }
    }

    private fun splitNumberedTableRowRuns(runs: List<DocxRun>): List<DocxRun>? {
        val fullText = runs.joinToString("") { it.text }
        val match = NUMBERED_TABLE_ROW.matchEntire(fullText) ?: return null
        val digitsLength = match.groupValues[1].length
        val contentStart = match.groups[2]?.range?.first ?: return null
        if (digitsLength <= 0 || contentStart <= digitsLength) return null
        val result = ArrayList<DocxRun>(runs.size + 2)
        var offset = 0
        var tabInserted = false
        for (run in runs) {
            if (run.text.isEmpty()) continue
            val start = offset
            val end = offset + run.text.length
            offset = end
            if (start < digitsLength) {
                val digitsEnd = minOf(end, digitsLength)
                if (digitsEnd > start) {
                    result.add(run.copy(text = fullText.substring(start, digitsEnd)))
                }
            }
            if (!tabInserted && end > digitsLength && start < contentStart) {
                result.add(run.copy(text = "\t"))
                tabInserted = true
            }
            if (end > contentStart) {
                val contentBegin = maxOf(start, contentStart)
                if (end > contentBegin) {
                    result.add(run.copy(text = fullText.substring(contentBegin, end)))
                }
            }
        }
        if (!tabInserted) return null
        return result
    }

    private fun isBoldSingleLine(runs: List<DocxRun>): Boolean {
        if (dominantBold(runs)) return true
        return primaryRun(runs)?.bold == true
    }

    private fun singleLineSpacingTwips(
        maxFontSize: Float,
        sourcePitchRatio: Float?,
        bold: Boolean
    ): Int {
        if (bold) {
            if (maxFontSize <= BOLD_SINGLE_LINE_BODY_MAX_FONT_SIZE) {
                return (maxFontSize * SINGLE_LINE_FALLBACK_PITCH_FACTOR * 20f * LINE_SPACING_FIT_FACTOR)
                    .roundToInt()
                    .coerceIn(120, 960)
            }
            return 0
        }
        if (maxFontSize <= SINGLE_LINE_BODY_MAX_FONT_SIZE) {
            if (sourcePitchRatio != null && sourcePitchRatio.isFinite() && sourcePitchRatio > 0f) {
                return (sourcePitchRatio * maxFontSize * 20f * LINE_SPACING_FIT_FACTOR)
                    .roundToInt()
                    .coerceIn(120, 960)
            }
            return (maxFontSize * SINGLE_LINE_FALLBACK_PITCH_FACTOR * 20f * LINE_SPACING_FIT_FACTOR)
                .roundToInt()
                .coerceIn(120, 960)
        }
        return 0
    }

    private fun tabbedRowSpacingTwips(maxFontSize: Float, sourcePitchRatio: Float?): Int {
        if (maxFontSize <= SINGLE_LINE_BODY_MAX_FONT_SIZE &&
            sourcePitchRatio != null &&
            sourcePitchRatio.isFinite() &&
            sourcePitchRatio > 0f
        ) {
            return (sourcePitchRatio * maxFontSize * 20f * LINE_SPACING_FIT_FACTOR)
                .roundToInt()
                .coerceIn(120, 960)
        }
        return (maxFontSize * SINGLE_LINE_FALLBACK_PITCH_FACTOR * 20f * LINE_SPACING_FIT_FACTOR)
            .roundToInt()
            .coerceIn(120, 960)
    }

    private fun computeMeasuredLineSpacingTwips(group: List<Line>): Int {
        if (group.size < 2) return 0
        val diffs = ArrayList<Float>(group.size - 1)
        for (index in 1 until group.size) {
            val previous = group[index - 1]
            val current = group[index]
            val diff = current.baseline - previous.baseline
            if (!diff.isFinite() || diff <= 0f) continue
            if (diff <= baselineTolerance(previous, current)) continue
            diffs.add(diff)
        }
        if (diffs.isEmpty()) return 0
        diffs.sort()
        val mid = diffs.size / 2
        val pitch = if (diffs.size % 2 == 1) {
            diffs[mid]
        } else {
            (diffs[mid - 1] + diffs[mid]) / 2f
        }
        if (!pitch.isFinite() || pitch <= 0f) return 0
        // Keep the raw source line pitch (pt * 20 twips) so tables and
        // captions stay on the source layout grid.
        return (pitch * 20f * LINE_SPACING_FIT_FACTOR)
            .roundToInt()
            .coerceIn(120, 960)
    }

    private fun buildMonospaceGroupRuns(target: MutableList<DocxRun>, group: List<Line>) {
        val blockLeft = group.minOf { it.left }
        val maxFontSize = group.maxOf { it.fontSize }.coerceAtLeast(MONO_MIN_FONT_SIZE)
        val charWidth = measuredMonoCharWidth(group, maxFontSize)
        for ((index, line) in group.withIndex()) {
            val spaces = if (line.left > blockLeft) {
                ((line.left - blockLeft) / charWidth).roundToInt().coerceAtLeast(0)
            } else {
                0
            }
            val prefixStyle = line.runs.firstOrNull { it.text.isNotBlank() } ?: line.runs.first()
            val prefix = StringBuilder()
            if (index > 0) prefix.append('\n')
            if (spaces > 0) prefix.append(" ".repeat(spaces))
            if (prefix.isNotEmpty()) {
                appendTextWithStyle(target, prefix.toString(), prefixStyle)
            }
            appendRuns(target, line.runs)
        }
    }

    private fun measuredMonoCharWidth(group: List<Line>, maxFontSize: Float): Float {
        val fallback = maxFontSize * MONO_CHAR_WIDTH_FACTOR
        val ratios = ArrayList<Float>(group.size)
        for (line in group) {
            val width = line.right - line.left
            if (!width.isFinite() || width <= 0.1f) continue
            if (line.text.isEmpty()) continue
            val ratio = width / line.text.length
            if (ratio.isFinite() && ratio > 0f) ratios.add(ratio)
        }
        if (ratios.isEmpty()) return fallback
        ratios.sort()
        val mid = ratios.size / 2
        val median = if (ratios.size % 2 == 1) {
            ratios[mid]
        } else {
            (ratios[mid - 1] + ratios[mid]) / 2f
        }
        if (!median.isFinite() || median <= 0f) return fallback
        val minWidth = max(0.5f, 0.25f * maxFontSize)
        val maxWidth = maxFontSize * 1.0f
        if (maxWidth <= 0f) return fallback
        return median.coerceIn(minWidth, maxWidth)
    }

    private fun widenBulletMarkerSpace(runs: List<DocxRun>): List<DocxRun> {
        val firstIndex = runs.indexOfFirst { it.text.isNotEmpty() }
        if (firstIndex < 0) return runs
        val first = runs[firstIndex]
        val trimmedStart = first.text.trimStart()
        val markerIndex = first.text.length - trimmedStart.length
        if (trimmedStart.length >= 2 &&
            trimmedStart[0] in BULLET_MARKER_CHARS &&
            trimmedStart[1] == ' ' &&
            (trimmedStart.length == 2 || trimmedStart[2] != ' ')
        ) {
            val remainder = trimmedStart.substring(2)
            if (remainder.isEmpty()) return runs
            if (isBulletMarkerText(remainder)) return runs
            val updated = first.text.substring(0, markerIndex + 1) + " " +
                first.text.substring(markerIndex + 1)
            return runs.toMutableList().also { it[firstIndex] = first.copy(text = updated) }
        }
        if (!isBulletMarkerText(first.text)) return runs
        var nextIndex = firstIndex + 1
        while (nextIndex < runs.size && runs[nextIndex].text.isEmpty()) nextIndex++
        if (nextIndex >= runs.size) return runs
        val next = runs[nextIndex]
        if (isBulletMarkerText(next.text)) return runs
        if (!next.text.startsWith(" ") || next.text.startsWith("  ")) return runs
        val updated = next.copy(text = "  " + next.text.substring(1))
        return runs.toMutableList().also { it[nextIndex] = updated }
    }

    private fun isBulletMarkerText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.length == 1 && trimmed[0] in BULLET_MARKER_CHARS
    }

    private fun appendTextWithStyle(target: MutableList<DocxRun>, text: String, style: DocxRun) {
        if (text.isEmpty()) return
        val last = target.lastOrNull()
        if (last != null && sameStyle(last, style)) {
            target[target.lastIndex] = last.copy(text = last.text + text)
        } else {
            target.add(style.copy(text = text))
        }
    }

    private fun appendRuns(target: MutableList<DocxRun>, incoming: List<DocxRun>) {
        for (run in incoming) {
            if (run.text.isEmpty()) continue
            val last = target.lastOrNull()
            if (last != null && sameStyle(last, run)) {
                target[target.lastIndex] = last.copy(text = last.text + run.text)
            } else {
                target.add(run)
            }
        }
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

    private fun computeAlignment(group: List<Line>, body: BodyBounds): DocxAlignment {
        val paragraphFontSize = group.first().fontSize
        val tol = max(2.5f, paragraphFontSize * 0.25f)

        if (group.size == 1) {
            val line = group[0]
            if (isReferenceStart(line.text)) return DocxAlignment.LEFT
            val center = (line.left + line.right) / 2f
            val leftInset = line.left - body.left
            val rightInset = body.right - line.right
            val centerTol = max(3f, line.fontSize * 0.4f)
            if (abs(center - body.pageCenter) <= centerTol &&
                leftInset > tol &&
                rightInset > tol
            ) {
                return DocxAlignment.CENTER
            }
            val rightNear = abs(body.right - line.right) <= tol
            // Pure monospace single lines stay left-aligned (code listings).
            if (rightNear && leftInset > tol * 2f && !isPureMonospaceLine(line)) {
                return DocxAlignment.RIGHT
            }
            return DocxAlignment.LEFT
        }

        if (group.any { isMonospaceLine(it) }) return DocxAlignment.LEFT
        if (isReferenceStart(group.first().text)) return DocxAlignment.LEFT

        val leftSpread = group.maxOf { it.left } - group.minOf { it.left }
        val rightSpread = group.maxOf { it.right } - group.minOf { it.right }
        val centers = group.map { (it.left + it.right) / 2f }
        val centerSpread = centers.max() - centers.min()

        if (centerSpread <= tol && leftSpread > tol * 1.5f) return DocxAlignment.CENTER
        if (group.first().isMarkerStart) return DocxAlignment.LEFT
        if (isJustified(group, body, tol)) return DocxAlignment.JUSTIFY
        if (rightSpread <= tol && leftSpread > tol * 1.5f) return DocxAlignment.RIGHT
        return DocxAlignment.LEFT
    }

    private fun isJustified(group: List<Line>, body: BodyBounds, tol: Float): Boolean {
        val minLines = if (body.explicitBounds) 2 else 3
        if (group.size < minLines) return false
        val nonLast = group.dropLast(1)
        val rights = nonLast.map { it.right }
        val maxRight = rights.max()
        val minRight = rights.min()
        val nearEdgeTol = max(6f, body.width * 0.015f)
        val matchesBodyEdge = body.right - maxRight <= nearEdgeTol &&
            maxRight - minRight <= nearEdgeTol
        val matchesRepeatedEdge = nonLast.size >= 2 && maxRight - minRight <= tol
        if (!matchesBodyEdge && !matchesRepeatedEdge) return false
        if (group.size == 2 && abs(group[1].left - group[0].left) > tol) return false
        val continuationLefts = group.drop(1).map { it.left }
        return continuationLefts.max() - continuationLefts.min() <= tol
    }
}

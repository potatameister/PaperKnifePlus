package com.paperknifeplus.app.data.docx

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Maps PDF font metadata (PostScript name, descriptor weight and italic angle)
 * onto the small set of styles supported by the DOCX writer.
 */
object PdfFontStyle {

    private val BOLD_TOKENS = setOf(
        "bold",
        "medi",
        "medium",
        "semibold",
        "demibold",
        "demi",
        "black",
        "heavy",
        "extrabold",
        "ultrabold"
    )

    private val MONO_HINTS = listOf(
        "cmtt",
        "mono",
        "courier",
        "consolas",
        "consol",
        "typewriter",
        "menlo",
        "monaco",
        "lmtt",
        "inconsolata",
        "andale",
        "firacode",
        "sourcecodepro"
    )

    private val SERIF_HINTS = listOf(
        "times",
        "nimbusrom",
        "romno",
        "roman",
        "serif",
        "georgia",
        "garamond",
        "cmr",
        "cmbx",
        "cmti",
        "cmmi",
        "lmroman",
        "libertine",
        "minion",
        "palatino",
        "cambria",
        "bookman",
        "utopia",
        "charter",
        "tinos"
    )

    private val SANS_HINTS = listOf(
        "arial",
        "helvetica",
        "sans",
        "calibri",
        "verdana",
        "segoe",
        "roboto",
        "noto",
        "liberation",
        "dejavu",
        "franklin",
        "gothic",
        "tahoma",
        "lato",
        "open",
        "ubuntu",
        "inter"
    )

    private val TOKEN_SPLIT = Regex("[^a-z0-9]+")

    fun normalizeName(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return trimmed.substringAfter('+').lowercase()
    }

    fun isBold(name: String?, weight: Float = -1f): Boolean {
        val normalized = normalizeName(name)
        if (normalized.isNotEmpty()) {
            val tokens = normalized.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
            if (tokens.any { token ->
                    token in BOLD_TOKENS || token.contains("bold") || token.contains("medi")
                }
            ) {
                return true
            }
            if (normalized.contains("bold") || normalized.contains("medi")) return true
        }
        return weight > 0f && weight >= 600f
    }

    fun isItalic(name: String?, italicAngle: Float = 0f): Boolean {
        val normalized = normalizeName(name)
        if (normalized.isNotEmpty()) {
            val tokens = normalized.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
            if (tokens.any { token ->
                    token.contains("italic") || token.contains("ital") || token.contains("oblique")
                }
            ) {
                return true
            }
            if (normalized.contains("italic") ||
                normalized.contains("oblique") ||
                normalized.contains("ital")
            ) {
                return true
            }
        }
        return italicAngle.isFinite() && abs(italicAngle) > 0.1f
    }

    fun mapFamily(name: String?): String {
        val normalized = normalizeName(name)
        if (normalized.isNotEmpty()) {
            if (containsAny(normalized, MONO_HINTS)) return "Courier New"
            if (containsAny(normalized, SERIF_HINTS)) return "Times New Roman"
            if (containsAny(normalized, SANS_HINTS)) return "Arial"
        }
        return "Times New Roman"
    }

    /**
     * Character spacing compensation in twips for the substituted DOCX font.
     *
     * When the source font name is known, the calibration depends on the
     * source serif metrics:
     * - Cambria: Times New Roman is narrower than Cambria at body sizes, so
     *   widen regular/bold with +2 twips up to 12pt; Cambria italic already
     *   matches Times New Roman widths, so use 0 twips.
     * - Times New Roman or plain Adobe Times (Times-Roman/Bold/Italic): the
     *   substituted Times New Roman matches source widths at body sizes, so
     *   use 0 twips, and large text by -2 twips.
     * - Names without a recognisable serif marker (for example NimbusRom):
     *   fall back to 0 twips body / -2 twips large. Negative body tracking is
     *   not honored by Google Docs, which then wraps lines wider than the
     *   source; prose now reflows naturally instead of compensating with
     *   tracking.
     *
     * Source font matching ignores case, spaces and hyphens so names such as
     * "Times New Roman" or "TimesNewRomanPSMT" resolve to the same calibration.
     *
     * When [sourceFontName] is null the family-based behavior is kept
     * (Times New Roman body text 0 twips, large text -2 twips).
     */
    fun characterSpacingTwips(
        fontFamily: String?,
        sizePt: Float? = null,
        sourceFontName: String? = null
    ): Int {
        if (fontFamily != "Times New Roman" && fontFamily != "Times") return 0
        val large = sizePt != null && sizePt > 12f
        val source = normalizeName(sourceFontName)
        if (source.isNotEmpty()) {
            val compact = source.filter { it.isLetterOrDigit() }
            if (compact.contains("cambria")) {
                val italic = source.contains("italic") ||
                    source.contains("oblique") ||
                    isItalic(sourceFontName)
                return when {
                    italic -> 0
                    large -> -2
                    else -> 2
                }
            }
            if (compact.contains("newroman") || compact.contains("times")) {
                return if (large) -2 else 0
            }
        }
        return if (large) -2 else 0
    }

    /**
     * Character spacing compensation in twips for a monospace font whose measured
     * glyph advance differs from Courier New's default 0.6 em advance. Returns 0
     * when the inputs are unusable or the adjustment is negligible (< 2 twips).
     */
    fun monospaceCharacterSpacingTwips(measuredCharWidthPt: Float, fontSizePt: Float): Int {
        if (!measuredCharWidthPt.isFinite() || !fontSizePt.isFinite() ||
            measuredCharWidthPt <= 0f || fontSizePt <= 0f
        ) {
            return 0
        }
        val renderedBase = fontSizePt * 0.6f
        val deltaPt = measuredCharWidthPt - renderedBase
        val twips = (deltaPt * 20f).roundToInt()
        if (abs(twips) < 2) return 0
        return twips.coerceIn(-200, 100)
    }

    /**
     * Computes the effective rendered font size in points from PDFBox-Android
     * 2.0.27 TextPosition raw values.
     *
     * [fontSize] is the raw `Tf` operand (text space; excludes `Tm`, CTM and `Tz`).
     * [xScale] and [yScale] come from the text rendering matrix
     * (`fontSize * horizontalScaling * textMatrix * ctm` via TextPosition.getXScale()
     * / getYScale()), so they already include the font size and are effective point
     * sizes, not multipliers. [yScale] is preferred because it excludes horizontal
     * scaling (`Tz`); [xScale] is the fallback. [fontSizeInPt] is an int-truncated
     * fallback in PDFBox, used only before the raw [fontSize].
     *
     * @return a positive effective point size, or `0f` when no value is usable.
     */
    fun effectiveFontSizePt(
        fontSize: Float,
        fontSizeInPt: Float,
        xScale: Float,
        yScale: Float
    ): Float {
        val vertical = positiveMagnitude(yScale)
        if (vertical > 0f) return vertical
        val horizontal = positiveMagnitude(xScale)
        if (horizontal > 0f) return horizontal
        val truncated = positiveMagnitude(fontSizeInPt)
        if (truncated > 0f) return truncated
        return positiveMagnitude(fontSize)
    }

    /**
     * Rounds a point size to the nearest half point for `w:sz`. Values whose
     * doubled size sits in [0.4, 0.5) of a half-point step round up instead of
     * down, so measured sizes like 8.233pt become 8.5pt rather than 8.0pt
     * while board sizes like 11.668pt stay at 11.5pt.
     */
    fun roundHalfPointSize(sizePt: Float): Float {
        if (!sizePt.isFinite() || sizePt <= 0f) return 0f
        val doubled = sizePt * 2f
        val lower = floor(doubled)
        val fraction = doubled - lower
        val rounded = if (fraction >= 0.4f - 0.0001f && fraction < 0.5f) {
            lower.toInt() + 1
        } else {
            doubled.roundToInt()
        }
        return rounded / 2f
    }

    private fun positiveMagnitude(value: Float): Float {
        if (!value.isFinite()) return 0f
        val magnitude = abs(value)
        return if (magnitude > 0f) magnitude else 0f
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean {
        return needles.any { haystack.contains(it) }
    }
}

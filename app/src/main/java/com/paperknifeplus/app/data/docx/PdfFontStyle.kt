package com.paperknifeplus.app.data.docx

import kotlin.math.abs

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

    private fun containsAny(haystack: String, needles: List<String>): Boolean {
        return needles.any { haystack.contains(it) }
    }
}

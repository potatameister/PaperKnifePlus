package com.paperknifeplus.app.data.docx

/**
 * Maps subset-font glyph names of the form `g<digits>` (as used by
 * Cambria/Calibri subsets in some PDFs) to their Unicode characters.
 */
object GlyphNameUnicode {

    fun map(glyphName: String?): String? {
        if (glyphName == null) return null
        if (glyphName.length < 2 || glyphName[0] != 'g') return null
        val digits = glyphName.substring(1)
        for (ch in digits) {
            if (ch !in '0'..'9') return null
        }
        val code = digits.toIntOrNull() ?: return null
        return when {
            code == 3 -> " "
            code in 4..29 -> ('A' + (code - 4)).toString()
            code in 131..156 -> ('a' + (code - 131)).toString()
            code in 882..891 -> ('0' + (code - 882)).toString()
            else -> punctuation(code)
        }
    }

    private fun punctuation(code: Int): String? {
        return when (code) {
            428 -> "&"
            481 -> ","
            482 -> ";"
            483 -> ":"
            484 -> "."
            486 -> "-"
            491 -> "?"
            495 -> "\u2019"
            498 -> "\u201C"
            499 -> "\u201D"
            512 -> "/"
            514 -> "\u2013"
            523 -> "("
            524 -> ")"
            820 -> "_"
            821 -> "'"
            938 -> "+"
            945 -> "="
            else -> null
        }
    }
}

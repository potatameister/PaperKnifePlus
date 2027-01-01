package com.paperknifeplus.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.paperknifeplus.app.R
import com.paperknifeplus.app.ui.theme.PaperPink

/**
 * Single source of truth for tool metadata.
 * Every page (Home, Tools, picker, history, tool headers) reads from here,
 * so changing an icon or color updates the whole app.
 */
object ToolCatalog {
    private val editColor = Color(0xFFF43F5E)
    private val editBg = Color(0xFFFFF1F2)
    private val optimizeColor = Color(0xFFF59E0B)
    private val optimizeBg = Color(0xFFFFFBEB)
    private val secureColor = Color(0xFF6366F1)
    private val secureBg = Color(0xFFEEF2FF)
    private val convertColor = Color(0xFF14B8A6)
    private val convertBg = Color(0xFFF0FDFA)

    val all: List<Tool> = listOf(
        // EDIT - Rose
        Tool("merge", R.string.tool_merge_name, R.string.tool_merge_desc, R.string.tool_merge_subtitle, Icons.Outlined.CallMerge, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_merge_headersub),
        Tool("split", R.string.tool_split_name, R.string.tool_split_desc, R.string.tool_split_subtitle, Icons.Outlined.CallSplit, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_split_headersub),
        Tool("delete", R.string.tool_delete_name, R.string.tool_delete_desc, R.string.tool_delete_subtitle, Icons.Outlined.DeleteOutline, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_delete_headersub),
        Tool("rearrange", R.string.tool_rearrange_name, R.string.tool_rearrange_desc, R.string.tool_rearrange_subtitle, Icons.Outlined.Reorder, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_rearrange_headersub),
        Tool("rotate", R.string.tool_rotate_name, R.string.tool_rotate_desc, R.string.tool_rotate_subtitle, Icons.Outlined.Rotate90DegreesCcw, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_rotate_headersub),
        Tool("sign", R.string.tool_sign_name, R.string.tool_sign_desc, R.string.tool_sign_subtitle, Icons.Outlined.Draw, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_sign_headersub),
        Tool("watermark", R.string.tool_watermark_name, R.string.tool_watermark_desc, R.string.tool_watermark_subtitle, Icons.Outlined.BrandingWatermark, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_watermark_headersub),
        Tool("page-numbers", R.string.tool_page_numbers_name, R.string.tool_page_numbers_desc, R.string.tool_page_numbers_subtitle, Icons.Outlined.Numbers, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_page_numbers_headersub),
        Tool("bookmarks", R.string.tool_bookmarks_name, R.string.tool_bookmarks_desc, R.string.tool_bookmarks_subtitle, Icons.Outlined.Bookmarks, ToolCategory.EDIT, editColor, editBg, headerSubtitle = R.string.tool_bookmarks_headersub),

        // OPTIMIZE - Amber
        Tool("compress", R.string.tool_compress_name, R.string.tool_compress_desc, R.string.tool_compress_subtitle, Icons.Outlined.Compress, ToolCategory.OPTIMIZE, optimizeColor, optimizeBg, headerSubtitle = R.string.tool_compress_headersub),
        Tool("grayscale", R.string.tool_grayscale_name, R.string.tool_grayscale_desc, R.string.tool_grayscale_subtitle, Icons.Outlined.FilterBAndW, ToolCategory.OPTIMIZE, optimizeColor, optimizeBg, headerSubtitle = R.string.tool_grayscale_headersub),
        Tool("repair", R.string.tool_repair_name, R.string.tool_repair_desc, R.string.tool_repair_subtitle, Icons.Outlined.Handyman, ToolCategory.OPTIMIZE, optimizeColor, optimizeBg, headerSubtitle = R.string.tool_repair_headersub),
        Tool("compare", R.string.tool_compare_name, R.string.tool_compare_desc, R.string.tool_compare_subtitle, Icons.Outlined.Difference, ToolCategory.OPTIMIZE, optimizeColor, optimizeBg, headerSubtitle = R.string.tool_compare_headersub),

        // SECURE - Indigo
        Tool("protect", R.string.tool_protect_name, R.string.tool_protect_desc, R.string.tool_protect_subtitle, Icons.Outlined.Lock, ToolCategory.SECURE, secureColor, secureBg, headerSubtitle = R.string.tool_protect_headersub),
        Tool("unlock", R.string.tool_unlock_name, R.string.tool_unlock_desc, R.string.tool_unlock_subtitle, Icons.Outlined.LockOpen, ToolCategory.SECURE, secureColor, secureBg, headerSubtitle = R.string.tool_unlock_headersub),
        Tool("metadata", R.string.tool_metadata_name, R.string.tool_metadata_desc, R.string.tool_metadata_subtitle, Icons.Outlined.Fingerprint, ToolCategory.SECURE, secureColor, secureBg, headerSubtitle = R.string.tool_metadata_headersub),

        // CONVERT - Teal
        Tool("pdf2img", R.string.tool_pdf2img_name, R.string.tool_pdf2img_desc, R.string.tool_pdf2img_subtitle, Icons.Outlined.Image, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_pdf2img_headersub),
        Tool("img2pdf", R.string.tool_img2pdf_name, R.string.tool_img2pdf_desc, R.string.tool_img2pdf_subtitle, Icons.Outlined.PictureAsPdf, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_img2pdf_headersub),
        Tool("pdf2zip", R.string.tool_pdf2zip_name, R.string.tool_pdf2zip_desc, R.string.tool_pdf2zip_subtitle, Icons.Outlined.FolderZip, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_pdf2zip_headersub),
        Tool("extract-images", R.string.tool_extract_images_name, R.string.tool_extract_images_desc, R.string.tool_extract_images_subtitle, Icons.Outlined.PhotoLibrary, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_extract_images_headersub),
        Tool("pdf2text", R.string.tool_pdf2text_name, R.string.tool_pdf2text_desc, R.string.tool_pdf2text_subtitle, Icons.Outlined.TextSnippet, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_pdf2text_headersub),
        Tool("pdf2word", R.string.tool_pdf2word_name, R.string.tool_pdf2word_desc, R.string.tool_pdf2word_subtitle, Icons.Outlined.Description, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_pdf2word_headersub),
        Tool("word2pdf", R.string.tool_word2pdf_name, R.string.tool_word2pdf_desc, R.string.tool_word2pdf_subtitle, Icons.Outlined.PictureAsPdf, ToolCategory.CONVERT, convertColor, convertBg, headerSubtitle = R.string.tool_word2pdf_headersub)
    )

    val byId: Map<String, Tool> = all.associateBy { it.id }

    val categories: List<ToolCategory> = ToolCategory.entries

    val categoryDescriptions: Map<ToolCategory, Int> = mapOf(
        ToolCategory.EDIT to R.string.cat_edit_desc,
        ToolCategory.OPTIMIZE to R.string.cat_optimize_desc,
        ToolCategory.SECURE to R.string.cat_secure_desc,
        ToolCategory.CONVERT to R.string.cat_convert_desc
    )

    val essentials: List<Tool> = listOf(
        "merge", "split", "compress", "sign", "protect", "pdf2img"
    ).mapNotNull { byId[it] }

    val core: List<Tool> = listOf(
        "merge", "compress", "protect", "pdf2text"
    ).mapNotNull { byId[it] }

    fun icon(id: String): ImageVector = byId[id]?.icon ?: Icons.Outlined.Build

    /** Resolves the accent color from the tool's stable id/category. */
    fun colorForById(toolId: String): Color = when (byId[toolId]?.category) {
        ToolCategory.EDIT -> editColor
        ToolCategory.OPTIMIZE -> optimizeColor
        ToolCategory.SECURE -> secureColor
        ToolCategory.CONVERT -> convertColor
        null -> PaperPink
    }

    @Deprecated(
        message = "Use colorForById(toolId) so colors do not depend on display strings.",
        replaceWith = ReplaceWith("colorForById(toolId)")
    )
    fun colorFor(toolNameRes: Int): Color {
        val tool = all.firstOrNull { it.name == toolNameRes }
        return tool?.let { colorForById(it.id) } ?: PaperPink
    }
}

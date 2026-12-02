package com.paperknifeplus.app.ui.components

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.paperknifeplus.app.R

/** Stable category keys; labels are resolved through resources. */
enum class ToolCategory(val key: String, @StringRes val labelRes: Int) {
    EDIT("edit", R.string.cat_edit_label),
    OPTIMIZE("optimize", R.string.cat_optimize_label),
    SECURE("secure", R.string.cat_secure_label),
    CONVERT("convert", R.string.cat_convert_label);

    companion object {
        fun fromKey(key: String): ToolCategory? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

data class ActivityEntry(
    val id: String,
    val name: String,
    val tool: String,
    val toolId: String,
    val size: String,
    val icon: ImageVector,
    val uri: Uri? = null,
    val pageCount: Int = 0,
    val mimeType: String = "application/pdf",
    val textContent: String? = null
)

data class Tool(
    val id: String,
    @StringRes val name: Int,
    @StringRes val description: Int,
    @StringRes val subtitle: Int = 0,
    val icon: ImageVector? = null,
    val category: ToolCategory,
    val color: androidx.compose.ui.graphics.Color,
    val bgColor: androidx.compose.ui.graphics.Color,
    /** Uppercase line shown under the tool name on the tool screen. */
    @StringRes val headerSubtitle: Int = 0
)

object SessionManager {
    val history = mutableStateListOf<ActivityEntry>()
    
    fun addEntry(
        name: String,
        tool: String,
        toolId: String,
        size: String,
        icon: ImageVector,
        uri: Uri? = null,
        pageCount: Int = 0,
        mimeType: String = "application/pdf",
        textContent: String? = null
    ) {
        history.add(0, ActivityEntry(
            id = System.currentTimeMillis().toString(),
            name = name,
            tool = tool,
            toolId = toolId,
            size = size,
            icon = icon,
            uri = uri,
            pageCount = pageCount,
            mimeType = mimeType,
            textContent = textContent
        ))
    }

    fun purgeHistory(retentionDays: Int) {
        if (retentionDays <= 0) return
        val cutoff = System.currentTimeMillis() - (retentionDays.toLong() * 24 * 60 * 60 * 1000)
        history.removeAll { entry ->
            val timestamp = entry.id.toLongOrNull() ?: 0L
            timestamp < cutoff
        }
    }

    fun clearHistory() {
        history.clear()
    }
}

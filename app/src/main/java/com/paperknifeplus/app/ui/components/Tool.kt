package com.paperknifeplus.app.ui.components

import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.vector.ImageVector

/** Stable category keys; display labels stay English until strings are extracted. */
enum class ToolCategory(val key: String, val label: String) {
    EDIT("edit", "Edit"),
    OPTIMIZE("optimize", "Optimize"),
    SECURE("secure", "Secure"),
    CONVERT("convert", "Convert");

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
    val name: String,
    val description: String,
    val subtitle: String = "",
    val icon: ImageVector? = null,
    val category: ToolCategory,
    val color: androidx.compose.ui.graphics.Color,
    val bgColor: androidx.compose.ui.graphics.Color,
    /** Uppercase line shown under the tool name on the tool screen. */
    val headerSubtitle: String = ""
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

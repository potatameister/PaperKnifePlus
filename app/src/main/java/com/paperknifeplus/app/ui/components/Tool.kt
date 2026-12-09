package com.paperknifeplus.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.paperknifeplus.app.R
import org.json.JSONArray
import org.json.JSONObject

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
    private const val PREFS_NAME = "pk_history"
    private const val KEY_HISTORY = "history_entries_v1"

    val history = mutableStateListOf<ActivityEntry>()

    private var appContext: Context? = null
    private var loaded = false

    /**
     * Restores persisted history. Safe to call from every Activity creation:
     * the JSON is only read once per process, after which in-memory state is
     * authoritative and writes go straight to SharedPreferences.
     */
    fun init(context: Context) {
        if (loaded) return
        appContext = context.applicationContext
        loadFromDisk()
        loaded = true
    }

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
        // Output URIs come from ACTION_CREATE_DOCUMENT. Ask for a persistable
        // read grant so history rows stay openable after a restart. Providers
        // that do not support it simply throw and are ignored.
        uri?.let { takeReadPermission(it) }

        history.add(0, ActivityEntry(
            id = nextId(),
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
        persist()
    }

    fun removeEntry(id: String) {
        if (history.removeAll { it.id == id }) persist()
    }

    fun purgeHistory(retentionDays: Int) {
        if (retentionDays <= 0) return
        val cutoff = System.currentTimeMillis() - (retentionDays.toLong() * 24 * 60 * 60 * 1000)
        val removed = history.removeAll { entry ->
            val timestamp = entry.id.toLongOrNull() ?: 0L
            timestamp < cutoff
        }
        if (removed) persist()
    }

    fun clearHistory() {
        if (history.isEmpty()) return
        history.clear()
        persist()
    }

    private fun nextId(): String {
        var timestamp = System.currentTimeMillis()
        while (history.any { it.id == timestamp.toString() }) timestamp++
        return timestamp.toString()
    }

    private fun takeReadPermission(uri: Uri) {
        val context = appContext ?: return
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
            // Not a persistable URI (e.g. cache file); in-memory access still works.
        }
    }

    private fun persist() {
        val context = appContext ?: return
        val entries = JSONArray()
        history.forEach { entry ->
            entries.put(JSONObject().apply {
                put("id", entry.id)
                put("name", entry.name)
                put("tool", entry.tool)
                put("toolId", entry.toolId)
                put("size", entry.size)
                put("pageCount", entry.pageCount)
                put("mimeType", entry.mimeType)
                entry.uri?.let { put("uri", it.toString()) }
                entry.textContent?.let { put("textContent", it) }
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, entries.toString())
            .apply()
    }

    private fun loadFromDisk() {
        val context = appContext ?: return
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY, null) ?: return

        val entries = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return
        }

        val restored = ArrayList<ActivityEntry>(entries.length())
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index) ?: continue
            val toolId = entry.optString("toolId")
            val id = entry.optString("id")
            if (toolId.isBlank() || id.isBlank()) continue

            val uri = if (entry.has("uri") && !entry.isNull("uri")) {
                try { Uri.parse(entry.optString("uri")) } catch (_: Exception) { null }
            } else null

            restored.add(
                ActivityEntry(
                    id = id,
                    name = entry.optString("name"),
                    tool = entry.optString("tool"),
                    toolId = toolId,
                    size = entry.optString("size"),
                    icon = ToolCatalog.icon(toolId),
                    uri = uri,
                    pageCount = entry.optInt("pageCount", 0),
                    mimeType = entry.optString("mimeType", "application/pdf")
                        .ifBlank { "application/pdf" },
                    textContent = if (entry.has("textContent") && !entry.isNull("textContent")) {
                        entry.optString("textContent")
                    } else null
                )
            )
        }

        history.clear()
        history.addAll(restored)
    }
}

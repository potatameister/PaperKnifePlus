package com.paperknifeplus.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.paperknifeplus.app.R
import com.paperknifeplus.app.ui.theme.PaperPink
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsView(
    isDarkMode: Boolean,
    imageLoader: ImageLoader,
    onThemeChange: (Int) -> Unit,
    onNavigateToAbout: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDarkBg = MaterialTheme.colorScheme.background == Color.Black
    
    var autoAuthor by remember { mutableStateOf(PreferencesManager.getDefaultAuthor(context)) }
    var currentTheme by remember { mutableIntStateOf(PreferencesManager.getTheme(context)) }
    var historyRetention by remember { mutableIntStateOf(PreferencesManager.getHistoryRetention(context)) }
    var currentLanguage by remember { mutableStateOf(PreferencesManager.getAppLanguage(context)) }

    val applyLanguage: (String) -> Unit = { tag ->
        currentLanguage = tag
        PreferencesManager.setAppLanguage(context, tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ per-app locale: the system recreates the activity with
            // the new configuration and records the choice in system settings.
            context.getSystemService(android.app.LocaleManager::class.java)
                ?.setApplicationLocales(
                    if (tag == "system") LocaleList.getEmptyLocaleList()
                    else LocaleList.forLanguageTags(tag)
                )
        } else {
            // API 24-32: preference is re-applied in attachBaseContext on recreate.
            (context as? android.app.Activity)?.recreate()
        }
    }
    
    var showRetentionDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showCacheConfirm by remember { mutableStateOf(false) }

    val cacheEmptyText = stringResource(R.string.settings_cache_empty)
    val cachePartialText = stringResource(R.string.settings_cache_partial)

    // Language picker options. "system" is pinned first; the remaining options
    // are sorted by their localized display name so adding a language (for
    // example French) needs no manual ordering.
    val languageOptions = listOf(
        "system" to stringResource(R.string.language_system_default),
        "en" to stringResource(R.string.language_option_english),
        "in" to stringResource(R.string.language_option_indonesian),
        "fr" to stringResource(R.string.language_option_french),
        "it" to stringResource(R.string.language_option_italian),
        "es" to stringResource(R.string.language_option_spanish),
        "zh-CN" to stringResource(R.string.language_option_chinese),
        "ja" to stringResource(R.string.language_option_japanese),
        "de" to stringResource(R.string.language_option_german),
        "hi" to stringResource(R.string.language_option_hindi),
        "pt-BR" to stringResource(R.string.language_option_portuguese)
    )
    val sortedLanguageOptions = languageOptions.sortedWith(
        compareBy({ it.first != "system" }, { it.second.lowercase() })
    )
    val currentLanguageLabel = languageOptions.firstOrNull { it.first == currentLanguage }?.second
        ?: stringResource(R.string.language_system_default)

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Standardized Header
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildAnnotatedString {
                        append(stringResource(R.string.settings_title))
                        withStyle(SpanStyle(color = PaperPink)) { append(".") }
                    },
                    fontWeight = FontWeight.Black,
                    fontSize = 28.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    letterSpacing = (-1).sp
                )
                Logo(modifier = Modifier.size(24.dp), partColor = if (isDarkBg) Color.White else Color.Black)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, top = 0.dp, end = 20.dp, bottom = 160.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                SettingsGroup(stringResource(R.string.settings_appearance)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeOption(stringResource(R.string.settings_theme_system), Icons.Outlined.SettingsSuggest, currentTheme == 0, Modifier.weight(1f)) {
                            currentTheme = 0
                            onThemeChange(0)
                        }
                        ThemeOption(stringResource(R.string.settings_theme_light), Icons.Outlined.LightMode, currentTheme == 1, Modifier.weight(1f)) {
                            currentTheme = 1
                            onThemeChange(1)
                        }
                        ThemeOption(stringResource(R.string.settings_theme_dark), Icons.Outlined.DarkMode, currentTheme == 2, Modifier.weight(1f)) {
                            currentTheme = 2
                            onThemeChange(2)
                        }
                    }
                }
            }

            item {
                SettingsGroup(stringResource(R.string.language_section_title)) {
                    SettingsItem(
                        Icons.Outlined.Translate,
                        stringResource(R.string.settings_language_title),
                        currentLanguageLabel
                    ) { showLanguageDialog = true }
                }
            }

            item {
                SettingsGroup(stringResource(R.string.settings_user_profile)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                        Text(stringResource(R.string.settings_default_author), fontSize = 10.sp, fontWeight = FontWeight.Black, color = PaperPink, letterSpacing = 1.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.settings_default_author_desc), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Spacer(Modifier.height(12.dp))
                        TextField(
                            value = autoAuthor,
                            onValueChange = { 
                                autoAuthor = it
                                PreferencesManager.setDefaultAuthor(context, it)
                            },
                            placeholder = { Text(stringResource(R.string.settings_author_placeholder), fontSize = 14.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = PaperPink,
                                cursorColor = PaperPink
                            ),
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }

            item {
                SettingsGroup(stringResource(R.string.settings_privacy_storage)) {
                    SettingsItem(Icons.Outlined.AutoDelete, stringResource(R.string.settings_auto_delete_title), when(historyRetention) {
                        0 -> stringResource(R.string.settings_retention_unlimited_summary)
                        1 -> stringResource(R.string.settings_retention_24h_summary)
                        7 -> stringResource(R.string.settings_retention_7d_summary)
                        else -> stringResource(R.string.settings_retention_30d_summary)
                    }) {
                        showRetentionDialog = true
                    }
                    SettingsItem(Icons.Outlined.DeleteSweep, stringResource(R.string.settings_clear_history_title), stringResource(R.string.settings_clear_history_desc)) {
                        showClearConfirm = true
                    }
                    SettingsItem(Icons.Outlined.DeleteForever, stringResource(R.string.settings_clear_cache_title), stringResource(R.string.settings_clear_cache_desc)) {
                        showCacheConfirm = true
                    }
                }
            }

            item {
                SettingsGroup(stringResource(R.string.settings_community)) {
                    SettingsItem(Icons.Outlined.Translate, stringResource(R.string.settings_translation_title), stringResource(R.string.settings_translation_desc)) {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(TRANSLATION_ISSUES_URL))
                            )
                        } catch (_: Exception) {
                            Toast.makeText(context, context.getString(R.string.settings_cannot_open_link), Toast.LENGTH_SHORT).show()
                        }
                    }
                    SettingsItem(Icons.Outlined.Info, stringResource(R.string.settings_about_title), stringResource(R.string.settings_about_desc)) { onNavigateToAbout("main") }
                    SettingsItem(Icons.Outlined.LocalCafe, stringResource(R.string.settings_bmc_title), stringResource(R.string.settings_bmc_desc), accentColor = Color(0xFFCA8A04)) {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/potatameister"))
                            )
                        } catch (_: Exception) {
                            Toast.makeText(context, context.getString(R.string.settings_cannot_open_link), Toast.LENGTH_SHORT).show()
                        }
                    }
                    SettingsItem(Icons.Outlined.StarOutline, stringResource(R.string.settings_hall_title), stringResource(R.string.settings_hall_desc), accentColor = Color(0xFFFFD700)) { onNavigateToAbout("hall") }
                }
            }

            item {
                Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.settings_version_footer), fontSize = 10.sp, color = Color.Gray, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                }
            }
        }
    }

    // DIALOGS
    if (showRetentionDialog) {
        AlertDialog(
            onDismissRequest = { showRetentionDialog = false },
            title = { Text(stringResource(R.string.settings_auto_delete_title), fontWeight = FontWeight.Black) },
            text = {
                Column {
                    val options = listOf(
                        0 to stringResource(R.string.settings_retention_unlimited),
                        1 to stringResource(R.string.settings_retention_24h),
                        7 to stringResource(R.string.settings_retention_7d),
                        30 to stringResource(R.string.settings_retention_30d)
                    )
                    options.forEach { (days, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                historyRetention = days
                                PreferencesManager.setHistoryRetention(context, days)
                                SessionManager.purgeHistory(days)
                                showRetentionDialog = false
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = historyRetention == days, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(R.string.settings_language_title), fontWeight = FontWeight.Black) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    sortedLanguageOptions.forEach { (tag, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                applyLanguage(tag)
                                showLanguageDialog = false
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = currentLanguage == tag, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_history_confirm_title), fontWeight = FontWeight.Black) },
            text = { Text(stringResource(R.string.settings_clear_history_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        SessionManager.clearHistory()
                        showClearConfirm = false
                        Toast.makeText(context, context.getString(R.string.settings_history_wiped), Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Gray.copy(alpha = 0.2f), contentColor = MaterialTheme.colorScheme.onSurface)
                ) { Text(stringResource(R.string.settings_wipe_everything), fontWeight = FontWeight.Black) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.settings_cancel), color = PaperPink) }
            }
        )
    }

    if (showCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showCacheConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_cache_confirm_title), fontWeight = FontWeight.Black) },
            text = { Text(stringResource(R.string.settings_clear_cache_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showCacheConfirm = false
                        scope.launch(Dispatchers.IO) {
                            val freed = clearAppCache(context, imageLoader)
                            val message = when {
                                freed < 0L -> cachePartialText
                                freed == 0L -> cacheEmptyText
                                else -> context.getString(
                                    R.string.settings_cache_freed,
                                    Formatter.formatShortFileSize(context, freed)
                                )
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Gray.copy(alpha = 0.2f), contentColor = MaterialTheme.colorScheme.onSurface)
                ) { Text(stringResource(R.string.settings_wipe_cache), fontWeight = FontWeight.Black) }
            },
            dismissButton = {
                TextButton(onClick = { showCacheConfirm = false }) { Text(stringResource(R.string.settings_cancel), color = PaperPink) }
            }
        )
    }
}

/**
 * Clears the ImageLoader's memory and disk caches (including the live
 * `pdf_previews` directory it owns) and removes only stale, app-created
 * temporary PDFs. Files touched within the active window are left alone so an
 * in-flight preview or decrypted document is never pulled out from under a
 * running tool. Returns the number of bytes freed, or -1 if part of the clear
 * failed.
 */
private suspend fun clearAppCache(context: Context, imageLoader: ImageLoader): Long = withContext(Dispatchers.IO) {
    val diskCache = imageLoader.diskCache
    val diskBefore = diskCache?.size ?: 0L
    val tempFiles = staleTempFiles(context.cacheDir)
    val tempBefore = tempFiles.sumOf { it.length() }

    var failed = false
    try {
        imageLoader.memoryCache?.clear()
        diskCache?.clear()
    } catch (_: Exception) {
        failed = true
    }

    tempFiles.forEach { file ->
        try {
            if (!file.delete() && file.exists()) failed = true
        } catch (_: Exception) {
            failed = true
        }
    }

    val diskAfter = diskCache?.size ?: 0L
    val tempAfter = tempFiles.filter { it.exists() }.sumOf { it.length() }
    val freed = ((diskBefore - diskAfter) + (tempBefore - tempAfter)).coerceAtLeast(0L)
    if (failed) -1L else freed
}

private const val TEMP_ACTIVE_WINDOW_MS = 10 * 60 * 1000L

private val TEMP_FILE_PREFIXES = listOf("preview_", "decrypted_", "compress_estimate_")

private fun staleTempFiles(cacheDir: File): List<File> {
    val now = System.currentTimeMillis()
    return cacheDir.listFiles()?.filter { file ->
        file.isFile &&
            TEMP_FILE_PREFIXES.any { file.name.startsWith(it) } &&
            now - file.lastModified() > TEMP_ACTIVE_WINDOW_MS
    } ?: emptyList()
}

@Composable
fun ThemeOption(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val unselectedBackground = if (isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFF4F4F5)

    Surface(
        onClick = onClick,
        modifier = modifier.height(72.dp),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) PaperPink.copy(alpha = 0.1f) else unselectedBackground,
        border = BorderStroke(1.dp, if (selected) PaperPink else Color.Transparent)
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, modifier = Modifier.size(20.dp), tint = if (selected) PaperPink else Color.Gray)
            Spacer(Modifier.height(8.dp))
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Black, color = if (selected) PaperPink else Color.Gray)
        }
    }
}

@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            text = title,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            color = Color.Gray,
            letterSpacing = 1.5.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Surface(
            color = if (MaterialTheme.colorScheme.background == Color.Black) Color(0xFF09090B) else Color.White,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, if (MaterialTheme.colorScheme.background == Color.Black) Color.White.copy(alpha = 0.05f) else Color.Black.copy(0.03f))
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                content()
            }
        }
    }
}

@Composable
fun SettingsItem(
    icon: ImageVector, 
    title: String, 
    subtitle: String, 
    enabled: Boolean = true,
    accentColor: Color? = null,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(accentColor?.copy(alpha = 0.1f) ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = accentColor ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, fontSize = 11.sp, color = Color.Gray)
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = Color.Gray.copy(alpha = 0.3f),
            modifier = Modifier.size(18.dp)
        )
    }
}

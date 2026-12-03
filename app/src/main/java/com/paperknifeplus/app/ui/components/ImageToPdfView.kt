package com.paperknifeplus.app.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.paperknifeplus.app.R
import com.paperknifeplus.app.ui.theme.PaperPink
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val MIN_CUSTOM_MM = 10f
private const val MAX_CUSTOM_MM = 2000f

private fun parseDimension(text: String): Float? =
    text.replace(',', '.').trim().toFloatOrNull()?.takeIf { it.isFinite() }

private fun toMillimetres(value: Float, unit: String): Float =
    if (unit == "in") value * 25.4f else value

private fun formatDimension(value: Float): String =
    if (value % 1f == 0f) value.toInt().toString()
    else String.format(Locale.US, "%.1f", value).trimEnd('0').trimEnd('.')

@Composable
private fun pageSizeLabel(
    pageSize: String,
    unit: String,
    customWidth: String,
    customHeight: String
): String = when (pageSize) {
    "A4" -> stringResource(R.string.tool_img2pdf_size_a4)
    "Letter" -> stringResource(R.string.tool_img2pdf_size_letter)
    "Legal" -> stringResource(R.string.tool_img2pdf_size_legal)
    "Custom" -> stringResource(
        R.string.tool_img2pdf_size_custom,
        parseDimension(customWidth)?.let { formatDimension(it) } ?: "—",
        parseDimension(customHeight)?.let { formatDimension(it) } ?: "—",
        unit
    )
    else -> stringResource(R.string.tool_img2pdf_size_original)
}

@Composable
private fun PageSizeChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 10.sp) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor,
            selectedLabelColor = Color.White
        )
    )
}

@Composable
fun ImageToPdfView(
    onBack: () -> Unit,
    onOpenPreview: (Uri, String, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = Color(0xFF14B8A6)
    val createdPdfName = stringResource(R.string.tool_img2pdf_created_name)

    var currentState by remember { mutableStateOf<ToolState>(ToolState.CONFIGURING) }
    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pageSize by remember { mutableStateOf("Fit") }
    var customUnit by remember { mutableStateOf("mm") }
    var customWidth by remember { mutableStateOf("210") }
    var customHeight by remember { mutableStateOf("297") }

    val customRange = MIN_CUSTOM_MM..MAX_CUSTOM_MM
    val customWidthMm = parseDimension(customWidth)?.let { toMillimetres(it, customUnit) }
    val customHeightMm = parseDimension(customHeight)?.let { toMillimetres(it, customUnit) }
    val customWidthValid = customWidthMm != null && customWidthMm in customRange
    val customHeightValid = customHeightMm != null && customHeightMm in customRange
    val customValid = customWidthValid && customHeightValid
    val customWidthPt = customWidthMm?.let { it * MM_TO_POINTS }
    val customHeightPt = customHeightMm?.let { it * MM_TO_POINTS }
    val pageSizeText = pageSizeLabel(pageSize, customUnit, customWidth, customHeight)
    val previewRect = pageRectForSize(pageSize, customWidthPt, customHeightPt)
    val previewAspect = previewRect?.let { it.width / it.height } ?: 0.707f
    
    var progressCount by remember { mutableIntStateOf(0) }
    var processingTime by remember { mutableStateOf("") }
    var showLoadingWarning by remember { mutableStateOf(false) }

    var outputUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(currentState) {
        if (currentState == ToolState.PROCESSING) {
            delay(5000)
            showLoadingWarning = true
        } else {
            showLoadingWarning = false
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> 
        selectedUris = selectedUris + uris 
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { saveUri ->
            currentState = ToolState.PROCESSING
            val startTime = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                try {
                    convertImagesToPdf(
                        context,
                        selectedUris,
                        saveUri,
                        pageSize,
                        customWidthPt,
                        customHeightPt
                    ) { current, total ->
                        progressCount = current
                    }
                    val endTime = System.currentTimeMillis()
                    val timeStr = String.format("%.1fs", (endTime - startTime) / 1000.0)
                    withContext(Dispatchers.Main) {
                        processingTime = timeStr
                        outputUri = saveUri
                        SessionManager.addEntry(getUriDetails(context, saveUri).name, context.getString(R.string.tool_img2pdf_name), "img2pdf", context.resources.getQuantityString(R.plurals.tool_img2pdf_history_size, selectedUris.size, selectedUris.size), ToolCatalog.icon("img2pdf"), saveUri, selectedUris.size)
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_img2pdf_error, e.message), Toast.LENGTH_LONG).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) { PDFBoxResourceLoader.init(context) }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "img2pdf",
                    onBack = onBack,
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            when (currentState) {
                ToolState.CONFIGURING -> {
                    if (selectedUris.isEmpty()) {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("image/*") },
                            isDark = isDark,
                            icon = ToolCatalog.icon("img2pdf"),
                            title = stringResource(R.string.tool_img2pdf_select_title),
                            subtitle = stringResource(R.string.tool_img2pdf_select_subtitle),
                            accentColor = accentColor,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        var selectedIndex by remember { mutableStateOf<Int?>(null) }

                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(stringResource(R.string.tool_img2pdf_reorder_assets), fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.Gray, letterSpacing = 1.sp)
                                Text(stringResource(R.string.tool_img2pdf_images_selected, selectedUris.size), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accentColor)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PageSizeChip(stringResource(R.string.tool_img2pdf_original), pageSize == "Fit", accentColor) { pageSize = "Fit" }
                            PageSizeChip(stringResource(R.string.tool_img2pdf_a4), pageSize == "A4", accentColor) { pageSize = "A4" }
                            PageSizeChip(stringResource(R.string.tool_img2pdf_letter), pageSize == "Letter", accentColor) { pageSize = "Letter" }
                            PageSizeChip(stringResource(R.string.tool_img2pdf_legal), pageSize == "Legal", accentColor) { pageSize = "Legal" }
                            PageSizeChip(stringResource(R.string.tool_img2pdf_custom), pageSize == "Custom", accentColor) { pageSize = "Custom" }
                        }

                        if (pageSize == "Custom") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PageSizeChip(stringResource(R.string.tool_img2pdf_unit_mm), customUnit == "mm", accentColor) { customUnit = "mm" }
                                PageSizeChip(stringResource(R.string.tool_img2pdf_unit_in), customUnit == "in", accentColor) { customUnit = "in" }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = customWidth,
                                    onValueChange = { customWidth = it },
                                    label = { Text(stringResource(R.string.tool_img2pdf_width), fontSize = 10.sp) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    singleLine = true,
                                    isError = !customWidthValid,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, focusedLabelColor = accentColor)
                                )
                                Text("×", fontSize = 16.sp, fontWeight = FontWeight.Black, color = Color.Gray)
                                OutlinedTextField(
                                    value = customHeight,
                                    onValueChange = { customHeight = it },
                                    label = { Text(stringResource(R.string.tool_img2pdf_height), fontSize = 10.sp) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    singleLine = true,
                                    isError = !customHeightValid,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, focusedLabelColor = accentColor)
                                )
                            }
                            if (!customValid) {
                                Text(
                                    stringResource(
                                        R.string.tool_img2pdf_custom_error,
                                        formatDimension(if (customUnit == "in") MIN_CUSTOM_MM / 25.4f else MIN_CUSTOM_MM),
                                        formatDimension(if (customUnit == "in") MAX_CUSTOM_MM / 25.4f else MAX_CUSTOM_MM),
                                        customUnit
                                    ),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .height(30.dp)
                                        .width((30f * previewAspect).coerceIn(14f, 64f).dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(accentColor.copy(alpha = 0.12f))
                                        .border(1.dp, accentColor.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(stringResource(R.string.tool_img2pdf_page_size), fontSize = 9.sp, fontWeight = FontWeight.Black, color = Color.Gray, letterSpacing = 1.sp)
                                    Text(pageSizeText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            itemsIndexed(selectedUris) { index, uri ->
                                val isSelected = selectedIndex == index
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(0.707f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (isDark) Color(0xFF18181B) else Color(0xFFF4F4F5))
                                        .border(BorderStroke(2.dp, if (isSelected) accentColor else Color.Transparent), RoundedCornerShape(16.dp))
                                        .clickable { selectedIndex = if (isSelected) null else index }
                                ) {
                                    Image(painter = rememberAsyncImagePainter(ImageRequest.Builder(context).data(uri).size(200).build()), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    
                                    if (isSelected) {
                                        Box(modifier = Modifier.fillMaxSize().background(accentColor.copy(alpha = 0.1f)))
                                        Surface(
                                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp),
                                            color = accentColor,
                                            shape = CircleShape
                                        ) {
                                            Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.padding(4.dp))
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                                        color = Color.Black.copy(0.6f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text((index + 1).toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                                    }
                                    
                                    IconButton(
                                        onClick = { selectedUris = selectedUris.filterIndexed { i, _ -> i != index }; if (isSelected) selectedIndex = null },
                                        modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(28.dp).background(Color.Black.copy(0.4f), CircleShape)
                                    ) {
                                        Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }

                        // REORDER CONTROLS (Floating style)
                        if (selectedIndex != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceAround,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = {
                                            val current = selectedIndex!!
                                            if (current > 0) {
                                                val list = selectedUris.toMutableList()
                                                val item = list.removeAt(current)
                                                list.add(current - 1, item)
                                                selectedUris = list
                                                selectedIndex = current - 1
                                            }
                                        },
                                        enabled = selectedIndex!! > 0
                                    ) {
                                        Icon(Icons.Filled.ArrowBackIos, null, tint = if (selectedIndex!! > 0) accentColor else Color.Gray)
                                    }

                                    Text(stringResource(R.string.tool_img2pdf_position, selectedIndex!! + 1), fontSize = 10.sp, fontWeight = FontWeight.Black)

                                    IconButton(
                                        onClick = {
                                            val current = selectedIndex!!
                                            if (current < selectedUris.size - 1) {
                                                val list = selectedUris.toMutableList()
                                                val item = list.removeAt(current)
                                                list.add(current + 1, item)
                                                selectedUris = list
                                                selectedIndex = current + 1
                                            }
                                        },
                                        enabled = selectedIndex!! < selectedUris.size - 1
                                    ) {
                                        Icon(Icons.Filled.ArrowForwardIos, null, tint = if (selectedIndex!! < selectedUris.size - 1) accentColor else Color.Gray)
                                    }
                                }
                            }
                        }
                        
                        Button(
                            onClick = { saveLauncher.launch("images.pdf") },
                            enabled = pageSize != "Custom" || customValid,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).height(56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text(stringResource(R.string.tool_img2pdf_action, selectedUris.size), fontWeight = FontWeight.Black)
                        }
                    }
                }
                ToolState.PROCESSING -> {
                    ProcessingStateView(
                        accentColor = accentColor,
                        preview = null,
                        text = stringResource(R.string.tool_img2pdf_processing),
                        current = progressCount,
                        total = selectedUris.size,
                        showWarning = showLoadingWarning
                    )
                }
                ToolState.SUCCESS -> {
                    SuccessView(
                        message = stringResource(R.string.tool_img2pdf_success_title),
                        subMessage = stringResource(R.string.tool_img2pdf_success_sub_size, pageSizeText),
                        processingTime = processingTime,
                        onDone = onBack,
                        onProcessMore = { selectedUris = emptyList(); currentState = ToolState.CONFIGURING },
                        onPreview = { outputUri?.let { uri -> onOpenPreview(uri, createdPdfName, selectedUris.size) } },
                        accentColor = accentColor
                    )
                }
                else -> {}
            }
        }
    }
}

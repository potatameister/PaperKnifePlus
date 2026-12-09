package com.paperknifeplus.app.ui.components

import android.graphics.*
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.image.PdfPageRequest
import com.paperknifeplus.app.ui.theme.PaperPink
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.Image as ComposeImage
import kotlin.math.roundToInt

data class PlacedWatermark(
    val id: String = java.util.UUID.randomUUID().toString(),
    val pageIndex: Int, // -1 means all pages
    val bitmap: Bitmap,
    val normalizedX: Float,
    val normalizedY: Float,
    val normalizedWidth: Float,
    val rotation: Float,
    val opacity: Float
)

private val WATERMARK_COLORS = listOf(
    Color.Black,
    Color.DarkGray,
    Color.Gray,
    Color.White,
    Color.Red,
    Color.Blue,
    Color(0xFF10B981),
    Color(0xFF8B5CF6),
    Color(0xFFF59E0B),
    Color(0xFFEC4899)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatermarkView(
    initialUri: Uri? = null,
    onBack: () -> Unit,
    onOpenPreview: (Uri, String, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = PaperPink

    var currentState by remember { mutableStateOf<ToolState>(ToolState.SELECTING) }
    var selectedUri by remember { mutableStateOf(initialUri) }
    var outputUri by remember { mutableStateOf<Uri?>(null) }
    var unlockPassword by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var fileSize by remember { mutableStateOf("") }
    var pageCount by remember { mutableIntStateOf(0) }
    var isFileLoading by remember { mutableStateOf(false) }
    var processingTime by remember { mutableStateOf("") }
    var fileToUnlock by remember { mutableStateOf<String?>(null) }
    
    // Logic State
    var placedWatermarks by remember { mutableStateOf<List<PlacedWatermark>>(emptyList()) }
    var activeWatermarkBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var activeScale by remember { mutableFloatStateOf(1f) }
    var activeRotation by remember { mutableFloatStateOf(0f) }
    var activeOpacity by remember { mutableFloatStateOf(1f) }
    var isFocusMode by remember { mutableStateOf(false) }
    var lightboxPage by remember { mutableStateOf<Int?>(null) }
    var previewPageSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    
    var showWatermarkOptions by remember { mutableStateOf(false) }
    var showTextInput by remember { mutableStateOf(false) }
    var templateColor by remember { mutableStateOf(Color.Gray) }

    val imageLoader = coil.compose.LocalImageLoader.current

    LaunchedEffect(Unit) { PDFBoxResourceLoader.init(context) }

    LaunchedEffect(initialUri) {
        if (initialUri != null) {
            selectedUri = initialUri
            val details = getUriDetails(context, initialUri)
            fileName = details.name
            fileSize = details.size
            isFileLoading = true
            scope.launch(Dispatchers.IO) {
                val isEncrypted = checkIsEncryptedLocal(context, initialUri)
                if (isEncrypted) {
                    withContext(Dispatchers.Main) {
                        fileToUnlock = fileName
                        isFileLoading = false
                    }
                } else {
                    val count = getPageCount(context, initialUri, null)
                    withContext(Dispatchers.Main) {
                        pageCount = count
                        currentState = ToolState.CONFIGURING
                        isFileLoading = false
                    }
                }
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            selectedUri = it
            val details = getUriDetails(context, it)
            fileName = details.name
            fileSize = details.size
            isFileLoading = true
            scope.launch(Dispatchers.IO) {
                val isEnc = checkIsEncryptedLocal(context, it)
                if (isEnc) {
                    withContext(Dispatchers.Main) {
                        fileToUnlock = fileName
                        isFileLoading = false
                    }
                } else {
                    val count = getPageCount(context, it, null)
                    withContext(Dispatchers.Main) {
                        pageCount = count
                        currentState = ToolState.CONFIGURING
                        isFileLoading = false
                    }
                }
            }
        }
    }

    val imgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val (targetWidth, targetHeight) = displayTargetSize(context)
                    val bitmap = decodeSampledBitmap(context, it, targetWidth, targetHeight)
                    if (bitmap != null) {
                        withContext(Dispatchers.Main) {
                            activeWatermarkBitmap = bitmap
                            activeOffset = androidx.compose.ui.geometry.Offset.Zero
                            activeScale = 1f
                            activeRotation = 0f
                            activeOpacity = 1f
                            isFocusMode = true
                            showWatermarkOptions = false
                        }
                    }
                } catch (e: Exception) {}
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { saveUri ->
            currentState = ToolState.PROCESSING
            val startTime = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(selectedUri!!)?.use { inputStream ->
                        val document = if (unlockPassword.isNotEmpty()) PDDocument.load(inputStream, unlockPassword) else PDDocument.load(inputStream)
                        if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
                        
                        placedWatermarks.forEach { wm ->
                            val targetIndices = if (wm.pageIndex == -1) (0 until document.numberOfPages) else listOf(wm.pageIndex)
                            targetIndices.forEach { pageIdx ->
                                if (pageIdx < document.numberOfPages) {
                                    val page = document.getPage(pageIdx)
                                    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                                        val pdImage = LosslessFactory.createFromImage(document, wm.bitmap)
                                        val crop = page.cropBox
                                        val pdfWidth = crop.width
                                        val pdfHeight = crop.height
                                        
                                        val drawWidth = pdfWidth * wm.normalizedWidth
                                        val drawHeight = drawWidth * (wm.bitmap.height.toFloat() / wm.bitmap.width.toFloat())
                                        
                                        val xPos = crop.lowerLeftX + (wm.normalizedX * pdfWidth) - (drawWidth / 2)
                                        val yPos = crop.lowerLeftY + ((1f - wm.normalizedY) * pdfHeight) - (drawHeight / 2)
                                        
                                        cs.saveGraphicsState()
                                        val matrix = Matrix()
                                        matrix.translate(xPos + drawWidth/2, yPos + drawHeight/2)
                                        matrix.rotate(Math.toRadians((-wm.rotation).toDouble()))
                                        matrix.translate(-(xPos + drawWidth/2), -(yPos + drawHeight/2))
                                        cs.transform(matrix)

                                        if (wm.opacity < 1f) {
                                            val gs = PDExtendedGraphicsState()
                                            gs.nonStrokingAlphaConstant = wm.opacity
                                            cs.setGraphicsStateParameters(gs)
                                        }
                                        cs.drawImage(pdImage, xPos, yPos, drawWidth, drawHeight)
                                        cs.restoreGraphicsState()
                                    }
                                }
                            }
                        }
                        saveAndFlush(context, document, saveUri)
                    }
                    val endTime = System.currentTimeMillis()
                    withContext(Dispatchers.Main) {
                        processingTime = String.format("%.1fs", (endTime - startTime) / 1000.0)
                        outputUri = saveUri
                        SessionManager.addEntry(getUriDetails(context, saveUri).name, context.getString(R.string.tool_watermark_name), "watermark", context.getString(R.string.tool_watermark_history_size), ToolCatalog.icon("watermark"), saveUri, pageCount)
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_watermark_error, e.message), Toast.LENGTH_LONG).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
            }
        }
    }

    val watermarkOverlay: @Composable (BoxScope.(Int) -> Unit) = { pageIndex ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { previewPageSize = it.size }
        ) {
            val pageWidth = constraints.maxWidth.toFloat()
            val pageHeight = constraints.maxHeight.toFloat()

            // Render confirmed watermarks
            placedWatermarks.filter { it.pageIndex == pageIndex || it.pageIndex == -1 }.forEach { wm ->
                ComposeImage(
                    bitmap = wm.bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .requiredSize(
                            width = (pageWidth * wm.normalizedWidth).coerceAtLeast(1f).dp / LocalDensity.current.density,
                            height = (pageWidth * wm.normalizedWidth * (wm.bitmap.height.toFloat() / wm.bitmap.width.toFloat())).coerceAtLeast(1f).dp / LocalDensity.current.density
                        )
                        .graphicsLayer {
                            translationX = pageWidth * (wm.normalizedX - 0.5f)
                            translationY = pageHeight * (wm.normalizedY - 0.5f)
                            rotationZ = wm.rotation
                            alpha = wm.opacity
                        }
                        .align(Alignment.Center)
                )
            }
            
            if (isFocusMode && activeWatermarkBitmap != null && (lightboxPage == pageIndex || lightboxPage == null)) {
                val bitmap = activeWatermarkBitmap!!
                val baseWidth = pageWidth * 0.5f
                
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, rot ->
                                activeOffset += pan
                                activeScale = (activeScale * zoom).coerceIn(0.1f, 15f)
                                activeRotation += rot
                            }
                        }
                ) {
                    ComposeImage(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .requiredSize(
                                width = (baseWidth * activeScale).coerceAtLeast(1f).dp / LocalDensity.current.density,
                                height = (baseWidth * activeScale * (bitmap.height.toFloat() / bitmap.width.toFloat())).coerceAtLeast(1f).dp / LocalDensity.current.density
                            )
                            .graphicsLayer {
                                translationX = activeOffset.x
                                translationY = activeOffset.y
                                rotationZ = activeRotation
                                alpha = activeOpacity
                            }
                            .align(Alignment.Center)
                            .border(1.dp, accentColor.copy(0.3f), RoundedCornerShape(2.dp))
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "watermark",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_watermark_change),
                    onAction = { selectedUri = null; currentState = ToolState.SELECTING; placedWatermarks = emptyList() },
                    showAction = selectedUri != null && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isFileLoading) {
                LoadingStateView(accentColor, false, stringResource(R.string.tool_watermark_loading))
            } else {
                when (currentState) {
                    ToolState.SELECTING -> {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("application/pdf") }, 
                            isDark = isDark,
                            icon = ToolCatalog.icon("watermark"),
                            title = stringResource(R.string.tool_watermark_select_title),
                            subtitle = stringResource(R.string.tool_watermark_select_subtitle),
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)
                        )
                    }
                    ToolState.CONFIGURING -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(12.dp))
                            ToolFileCard(
                                fileName = fileName,
                                fileSize = fileSize,
                                pageCount = pageCount,
                                icon = ToolCatalog.icon("watermark"),
                                accentColor = accentColor
                            )
                            Spacer(Modifier.height(12.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                UnifiedPdfPreview(
                                    uri = selectedUri!!,
                                    pageCount = pageCount,
                                    mode = PreviewMode.GRID,
                                    password = unlockPassword.ifEmpty { null }, 
                                    accentColor = accentColor,
                                    showSelectionIcon = false,
                                    showZoomIcon = false,
                                    itemOverlay = watermarkOverlay,
                                    onToggleSelection = { index -> lightboxPage = index }
                                )
                            }
                            
                            val hasWatermark = placedWatermarks.isNotEmpty()
                            Button(
                                onClick = { if (hasWatermark) saveLauncher.launch(fileName.replace(".pdf", "-watermarked.pdf")) },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp).height(60.dp),
                                enabled = hasWatermark,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
                            ) {
                                Text(stringResource(if (hasWatermark) R.string.tool_watermark_save else R.string.tool_watermark_select_page), fontWeight = FontWeight.Black)
                            }
                        }
                    }
                    ToolState.PROCESSING -> {
                        ProcessingStateView(
                            accentColor = accentColor,
                            uri = selectedUri,
                            password = unlockPassword.ifEmpty { null },
                            text = stringResource(R.string.tool_watermark_processing),
                            current = 0,
                            total = 0,
                            showWarning = false
                        )
                    }
                    ToolState.SUCCESS -> {
                        SuccessView(
                            message = stringResource(R.string.tool_watermark_success_title),
                            subMessage = stringResource(R.string.tool_watermark_success_sub),
                            processingTime = processingTime,
                            onDone = onBack,
                            onProcessMore = { 
                                selectedUri = null
                                placedWatermarks = emptyList()
                                currentState = ToolState.SELECTING 
                            },
                            onPreview = { outputUri?.let { uri -> onOpenPreview(uri, fileName, pageCount) } },
                            accentColor = accentColor
                        )
                    }
                    else -> {}
                }
            }

            if (fileToUnlock != null) {
                LockedFilePrompt(
                    fileName = fileToUnlock!!,
                    onDismiss = { fileToUnlock = null; selectedUri = null; currentState = ToolState.SELECTING },
                    onUnlocked = { pass ->
                        isFileLoading = true
                        scope.launch(Dispatchers.IO) {
                            val count = getPageCount(context, selectedUri!!, pass)
                            withContext(Dispatchers.Main) { 
                                if (count > 0) {
                                    unlockPassword = pass
                                    pageCount = count
                                    currentState = ToolState.CONFIGURING
                                    fileToUnlock = null
                                } else {
                                    Toast.makeText(context, context.getString(R.string.tool_watermark_invalid_password), Toast.LENGTH_SHORT).show()
                                }
                                isFileLoading = false
                            }
                        }
                    },
                    accentColor = accentColor,
                    isLoading = isFileLoading
                )
            }
        }
    }

    if (lightboxPage != null) {
        val pageIdx = lightboxPage!!
        BoxWithConstraints {
            PageLightbox(
                uri = selectedUri!!,
                initialPage = pageIdx,
                totalCount = pageCount,
                password = unlockPassword.ifEmpty { null },
                onDismiss = { lightboxPage = null; isFocusMode = false; activeWatermarkBitmap = null },
                itemOverlay = watermarkOverlay,
                zoomEnabled = false,
                bottomBar = { currentPage ->
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Black.copy(0.85f),
                        border = BorderStroke(1.dp, Color.White.copy(0.1f))
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            if (isFocusMode) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.tool_watermark_opacity), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(50.dp))
                                    Slider(value = activeOpacity, onValueChange = { activeOpacity = it }, modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = { isFocusMode = false; activeWatermarkBitmap = null },
                                        modifier = Modifier.weight(0.9f).height(44.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.tool_watermark_cancel),
                                            color = Color.LightGray,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 9.5.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { 
                                            activeWatermarkBitmap?.let {
                                                val pageW = previewPageSize.width.toFloat()
                                                val pageH = previewPageSize.height.toFloat()
                                                val nx = if (pageW > 0f) 0.5f + activeOffset.x / pageW else 0.5f
                                                val ny = if (pageH > 0f) 0.5f + activeOffset.y / pageH else 0.5f
                                                
                                                placedWatermarks = placedWatermarks + PlacedWatermark(
                                                    pageIndex = -1,
                                                    bitmap = it,
                                                    normalizedX = nx,
                                                    normalizedY = ny,
                                                    normalizedWidth = 0.5f * activeScale,
                                                    rotation = activeRotation,
                                                    opacity = activeOpacity
                                                )
                                            }
                                            isFocusMode = false
                                            activeWatermarkBitmap = null
                                        },
                                        modifier = Modifier.weight(1.35f).height(44.dp),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, Color.White.copy(0.3f)),
                                        contentPadding = PaddingValues(horizontal = 6.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.tool_watermark_all_pages),
                                            color = Color.White,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Black,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Button(
                                        onClick = { 
                                            activeWatermarkBitmap?.let {
                                                val pageW = previewPageSize.width.toFloat()
                                                val pageH = previewPageSize.height.toFloat()
                                                val nx = if (pageW > 0f) 0.5f + activeOffset.x / pageW else 0.5f
                                                val ny = if (pageH > 0f) 0.5f + activeOffset.y / pageH else 0.5f
                                                
                                                placedWatermarks = placedWatermarks + PlacedWatermark(
                                                    pageIndex = currentPage,
                                                    bitmap = it,
                                                    normalizedX = nx,
                                                    normalizedY = ny,
                                                    normalizedWidth = 0.5f * activeScale,
                                                    rotation = activeRotation,
                                                    opacity = activeOpacity
                                                )
                                            }
                                            isFocusMode = false
                                            activeWatermarkBitmap = null
                                        },
                                        modifier = Modifier.weight(1f).height(44.dp),
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
                                    ) {
                                        Text(
                                            stringResource(R.string.tool_watermark_apply),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Black,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            } else {
                                val hasAppliedOnThisPage = placedWatermarks.any { it.pageIndex == currentPage || it.pageIndex == -1 }
                                
                                if (!hasAppliedOnThisPage) {
                                    Button(
                                        onClick = { showWatermarkOptions = true },
                                        modifier = Modifier.fillMaxWidth().height(50.dp),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
                                    ) {
                                        Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.tool_watermark_add), fontWeight = FontWeight.Black)
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        OutlinedButton(
                                            onClick = { lightboxPage = null },
                                            modifier = Modifier.weight(1f).height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(1.dp, Color.White.copy(0.3f))
                                        ) { Text(stringResource(R.string.tool_watermark_add_more), fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Black) }
                                        Button(
                                            onClick = { 
                                                lightboxPage = null
                                                saveLauncher.launch(fileName.replace(".pdf", "-watermarked.pdf")) 
                                            },
                                            modifier = Modifier.weight(1f).height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                                        ) { Text(stringResource(R.string.tool_watermark_save_short), fontSize = 10.sp, fontWeight = FontWeight.Black) }
                                    }
                                }
                            }
                        }
                    }
                }
            )
        }
    }

    if (showWatermarkOptions) {
        AlertDialog(
            onDismissRequest = { showWatermarkOptions = false },
            title = { Text(stringResource(R.string.tool_watermark_dialog_title), fontWeight = FontWeight.Black) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.tool_watermark_color), fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.Gray, letterSpacing = 1.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(WATERMARK_COLORS) { color ->
                            Surface(
                                onClick = { templateColor = color },
                                modifier = Modifier
                                    .size(30.dp)
                                    .border(
                                        2.dp,
                                        if (templateColor == color) accentColor else Color.Transparent,
                                        CircleShape
                                    ),
                                shape = CircleShape,
                                color = color
                            ) {
                                if (color == Color.White) {
                                    Box(Modifier.fillMaxSize().border(1.dp, Color.Gray.copy(0.3f), CircleShape))
                                }
                            }
                        }
                    }

                    Text(stringResource(R.string.tool_watermark_templates), fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.Gray, letterSpacing = 1.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            stringResource(R.string.tool_watermark_template_draft),
                            stringResource(R.string.tool_watermark_template_confidential),
                            stringResource(R.string.tool_watermark_template_approved)
                        ).forEach { template ->
                            Surface(
                                onClick = {
                                    activeWatermarkBitmap = createTextBitmap(template, templateColor)
                                    activeOffset = androidx.compose.ui.geometry.Offset.Zero
                                    activeScale = 1f
                                    activeRotation = 0f
                                    activeOpacity = 0.5f
                                    isFocusMode = true
                                    showWatermarkOptions = false
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = accentColor.copy(alpha = 0.05f),
                                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.1f))
                            ) {
                                Text(template, fontSize = 10.sp, fontWeight = FontWeight.Black, color = accentColor, modifier = Modifier.padding(8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SignOptionCard(stringResource(R.string.tool_watermark_text), Icons.Filled.Title, accentColor, Modifier.fillMaxWidth()) { 
                        showTextInput = true; showWatermarkOptions = false 
                    }
                    SignOptionCard(stringResource(R.string.tool_watermark_upload_image), Icons.Filled.CloudUpload, Color.Gray, Modifier.fillMaxWidth()) { 
                        imgLauncher.launch("image/*"); showWatermarkOptions = false 
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showTextInput) {
        var text by remember { mutableStateOf("") }
        var selectedColor by remember { mutableStateOf(Color.Black) }
        AlertDialog(
            onDismissRequest = { showTextInput = false },
            title = { Text(stringResource(R.string.tool_watermark_text_title), fontWeight = FontWeight.Black) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(WATERMARK_COLORS) { color ->
                                Surface(
                                    onClick = { selectedColor = color },
                                    modifier = Modifier.size(32.dp).border(2.dp, if (selectedColor == color) accentColor else Color.Transparent, CircleShape),
                                    shape = CircleShape,
                                    color = color
                                ) {
                                    if (color == Color.White) {
                                        Box(Modifier.fillMaxSize().border(1.dp, Color.Gray.copy(0.3f), CircleShape))
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.tool_watermark_text_field)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (text.isNotBlank()) {
                        val bitmap = createTextBitmap(text, selectedColor)
                        activeWatermarkBitmap = bitmap
                        activeOffset = androidx.compose.ui.geometry.Offset.Zero
                        activeScale = 1f
                        activeRotation = 0f
                        activeOpacity = 1f
                        isFocusMode = true
                        showTextInput = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = accentColor)) { Text(stringResource(R.string.tool_watermark_continue)) }
            }
        )
    }
}

fun createTextBitmap(text: String, color: Color): Bitmap {
    val bitmap = Bitmap.createBitmap(1000, 400, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint().apply {
        this.color = color.toArgb()
        textSize = 120f
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        // Add subtle shadow for visibility if white
        if (color == Color.White) {
            setShadowLayer(4f, 0f, 0f, android.graphics.Color.GRAY)
        }
    }
    canvas.drawText(text, 500f, 220f, paint)
    return bitmap
}

package com.paperknifeplus.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.image.PdfPageRequest
import com.paperknifeplus.app.ui.theme.PaperPink
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

data class PlacedSignature(
    val id: String = java.util.UUID.randomUUID().toString(),
    val pageIndex: Int,
    val bitmap: Bitmap,
    val normalizedX: Float, // 0.0 to 1.0 relative to content fit rect
    val normalizedY: Float,
    val normalizedWidth: Float, // width as % of content fit rect width
    val rotation: Float
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignView(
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
    
    // NITRO: Unified State
    var placedSignatures by remember { mutableStateOf<List<PlacedSignature>>(emptyList()) }
    var activeSignatureBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var activeScale by remember { mutableFloatStateOf(1f) }
    var activeRotation by remember { mutableFloatStateOf(0f) }
    var isFocusMode by remember { mutableStateOf(false) }
    var lightboxPage by remember { mutableStateOf<Int?>(null) }
    var previewPageSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    
    var showSignOptions by remember { mutableStateOf(false) }
    var showSignaturePad by remember { mutableStateOf(false) }
    var savedSignatures by remember { mutableStateOf<List<File>>(emptyList()) }

    val imageLoader = coil.compose.LocalImageLoader.current

    fun loadSavedSignatures() {
        val dir = File(context.filesDir, "signatures")
        if (!dir.exists()) dir.mkdirs()
        savedSignatures = dir.listFiles()?.filter { it.extension == "png" }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun saveSignature(bitmap: Bitmap) {
        val dir = File(context.filesDir, "signatures")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "sig_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        loadSavedSignatures()
    }

    LaunchedEffect(Unit) { 
        PDFBoxResourceLoader.init(context)
        loadSavedSignatures()
    }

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
                val isEncrypted = checkIsEncryptedLocal(context, it)
                if (isEncrypted) {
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

    val pngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val (targetWidth, targetHeight) = displayTargetSize(context)
                    val bitmap = decodeSampledBitmap(context, it, targetWidth, targetHeight)
                    if (bitmap != null) {
                        withContext(Dispatchers.Main) {
                            activeSignatureBitmap = bitmap
                            activeOffset = androidx.compose.ui.geometry.Offset.Zero
                            activeScale = 1f
                            activeRotation = 0f
                            isFocusMode = true
                            showSignOptions = false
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
                        
                        placedSignatures.groupBy { it.pageIndex }.forEach { (pageIdx, sigs) ->
                            if (pageIdx < document.numberOfPages) {
                                val page = document.getPage(pageIdx)
                                PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                                    sigs.forEach { sig ->
                                        val pdImage = LosslessFactory.createFromImage(document, sig.bitmap)
                                        val crop = page.cropBox
                                        val pdfWidth = crop.width
                                        val pdfHeight = crop.height
                                        
                                        // 1:1 NATIVE MAPPING
                                        val drawWidth = pdfWidth * sig.normalizedWidth
                                        val drawHeight = drawWidth * (sig.bitmap.height.toFloat() / sig.bitmap.width.toFloat())
                                        
                                        val xPos = crop.lowerLeftX + (sig.normalizedX * pdfWidth) - (drawWidth / 2)
                                        val yPos = crop.lowerLeftY + ((1f - sig.normalizedY) * pdfHeight) - (drawHeight / 2)
                                        
                                        cs.saveGraphicsState()
                                        val matrix = Matrix()
                                        matrix.translate(xPos + drawWidth/2, yPos + drawHeight/2)
                                        matrix.rotate(Math.toRadians((-sig.rotation).toDouble()))
                                        matrix.translate(-(xPos + drawWidth/2), -(yPos + drawHeight/2))
                                        cs.transform(matrix)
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
                        SessionManager.addEntry(getUriDetails(context, saveUri).name, context.getString(R.string.tool_sign_name), "sign", context.getString(R.string.tool_sign_history_size), ToolCatalog.icon("sign"), saveUri, pageCount)
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_sign_error, e.message), Toast.LENGTH_LONG).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
            }
        }
    }

    var selectedSignatureFile by remember { mutableStateOf<File?>(null) }

    val exportSignatureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri?.let { exportUri ->
            val fileToExport = selectedSignatureFile
            scope.launch(Dispatchers.IO) {
                try {
                    val bytes = fileToExport?.readBytes() ?: return@launch
                    context.contentResolver.openOutputStream(exportUri)?.use { outputStream ->
                        outputStream.write(bytes, 0, bytes.size)
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_sign_exported), Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_sign_export_failed, e.message), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val signatureOverlay: @Composable (BoxScope.(Int) -> Unit) = { pageIndex ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { previewPageSize = it.size }
        ) {
            val pageWidth = constraints.maxWidth.toFloat()
            val pageHeight = constraints.maxHeight.toFloat()

            // Render confirmed signatures
            placedSignatures.filter { it.pageIndex == pageIndex }.forEach { sig ->
                ComposeImage(
                    bitmap = sig.bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .requiredSize(
                            width = (pageWidth * sig.normalizedWidth).coerceAtLeast(1f).dp / LocalDensity.current.density,
                            height = (pageWidth * sig.normalizedWidth * (sig.bitmap.height.toFloat() / sig.bitmap.width.toFloat())).coerceAtLeast(1f).dp / LocalDensity.current.density
                        )
                        .graphicsLayer {
                            translationX = pageWidth * (sig.normalizedX - 0.5f)
                            translationY = pageHeight * (sig.normalizedY - 0.5f)
                            rotationZ = sig.rotation
                        }
                        .align(Alignment.Center)
                )
            }

            // Render active signature in Focus Mode
            if (isFocusMode && activeSignatureBitmap != null && (lightboxPage == pageIndex || lightboxPage == null)) {
                val bitmap = activeSignatureBitmap!!
                val baseWidth = pageWidth * 0.4f

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, rot ->
                                activeOffset += pan
                                activeScale = (activeScale * zoom).coerceIn(0.2f, 5f)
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
                            }
                            .align(Alignment.Center)
                            .border(1.dp, accentColor, RoundedCornerShape(2.dp))
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "sign",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_sign_change),
                    onAction = { selectedUri = null; currentState = ToolState.SELECTING; placedSignatures = emptyList() },
                    showAction = selectedUri != null && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isFileLoading) {
                LoadingStateView(accentColor, false, stringResource(R.string.tool_sign_loading))
            } else {
                when (currentState) {
                    ToolState.SELECTING -> {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("application/pdf") }, 
                            isDark = isDark,
                            icon = ToolCatalog.icon("sign"),
                            title = stringResource(R.string.tool_sign_select_title),
                            subtitle = stringResource(R.string.tool_sign_select_subtitle),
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
                                icon = ToolCatalog.icon("sign"),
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
                                    itemOverlay = signatureOverlay,
                                    onToggleSelection = { index -> lightboxPage = index }
                                )
                            }
                            
                            val hasSigned = placedSignatures.isNotEmpty()
                            Button(
                                onClick = { if (hasSigned) saveLauncher.launch(fileName.replace(".pdf", "-signed.pdf")) },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp).height(60.dp),
                                enabled = hasSigned,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (hasSigned) accentColor else Color.Gray.copy(0.3f),
                                    contentColor = if (hasSigned) Color.White else Color.Gray
                                )
                            ) {
                                Text(stringResource(if (hasSigned) R.string.tool_sign_save else R.string.tool_sign_select_page), fontWeight = FontWeight.Black)
                            }
                        }
                    }
                    ToolState.PROCESSING -> {
                        ProcessingStateView(
                            accentColor = accentColor,
                            uri = selectedUri,
                            password = unlockPassword.ifEmpty { null },
                            text = stringResource(R.string.tool_sign_processing),
                            current = 0,
                            total = 0,
                            showWarning = false
                        )
                    }
                    ToolState.SUCCESS -> {
                        SuccessView(
                            message = stringResource(R.string.tool_sign_success_title),
                            subMessage = stringResource(R.string.tool_sign_success_sub),
                            processingTime = processingTime,
                            onDone = onBack,
                            onProcessMore = { 
                                selectedUri = null
                                placedSignatures = emptyList()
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
                                    Toast.makeText(context, context.getString(R.string.tool_sign_invalid_password), Toast.LENGTH_SHORT).show()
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
                onDismiss = { lightboxPage = null; isFocusMode = false; activeSignatureBitmap = null },
                itemOverlay = signatureOverlay,
                zoomEnabled = false,
                bottomBar = { currentPage ->
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Black.copy(0.85f),
                        border = BorderStroke(1.dp, Color.White.copy(0.1f))
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isFocusMode) {
                                TextButton(onClick = { isFocusMode = false; activeSignatureBitmap = null }, modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.tool_sign_cancel), color = Color.LightGray, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { 
                                        activeSignatureBitmap?.let {
                                            // Normalize against the actual on-screen page bounds.
                                            val pageW = previewPageSize.width.toFloat()
                                            val pageH = previewPageSize.height.toFloat()
                                            val nx = if (pageW > 0f) 0.5f + activeOffset.x / pageW else 0.5f
                                            val ny = if (pageH > 0f) 0.5f + activeOffset.y / pageH else 0.5f

                                            placedSignatures = placedSignatures + PlacedSignature(
                                                pageIndex = currentPage,
                                                bitmap = it,
                                                normalizedX = nx,
                                                normalizedY = ny,
                                                normalizedWidth = 0.4f * activeScale,
                                                rotation = activeRotation
                                            )
                                        }
                                        isFocusMode = false
                                        activeSignatureBitmap = null
                                    },
                                    modifier = Modifier.weight(1.5f).height(50.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
                                ) {
                                    Text(stringResource(R.string.tool_sign_apply), fontWeight = FontWeight.Black)
                                }
                            } else {
                                val hasAppliedOnThisPage = placedSignatures.any { it.pageIndex == currentPage }
                                
                                if (!hasAppliedOnThisPage) {
                                    Button(
                                        onClick = { showSignOptions = true },
                                        modifier = Modifier.fillMaxWidth().height(50.dp),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
                                    ) {
                                        Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.tool_sign_add_sign), fontWeight = FontWeight.Black)
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        OutlinedButton(
                                            onClick = { lightboxPage = null },
                                            modifier = Modifier.weight(1f).height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(1.dp, Color.White.copy(0.3f))
                                        ) {
                                            Text(stringResource(R.string.tool_sign_more), fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Black)
                                        }
                                        Button(
                                            onClick = { 
                                                lightboxPage = null 
                                                saveLauncher.launch(fileName.replace(".pdf", "-signed.pdf")) 
                                            },
                                            modifier = Modifier.weight(1f).height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                                        ) {
                                            Text(stringResource(R.string.tool_sign_save_short), fontSize = 10.sp, fontWeight = FontWeight.Black)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            )
        }
    }

    if (showSignOptions) {
        AlertDialog(
            onDismissRequest = { showSignOptions = false },
            title = { Text(stringResource(R.string.tool_sign_dialog_title), fontWeight = FontWeight.Black) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SignOptionCard(stringResource(R.string.tool_sign_option_draw), Icons.Filled.Gesture, accentColor, Modifier.weight(1f)) { showSignaturePad = true; showSignOptions = false }
                        SignOptionCard(stringResource(R.string.tool_sign_option_upload), Icons.Filled.CloudUpload, Color.Gray, Modifier.weight(1f)) { pngLauncher.launch("image/png"); showSignOptions = false }
                    }
                    
                    if (savedSignatures.isNotEmpty()) {
                        Spacer(Modifier.height(24.dp))
                        Text(stringResource(R.string.tool_sign_saved_signatures), fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.Gray, letterSpacing = 1.sp)
                        Spacer(Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(savedSignatures) { file ->
                                Box {
                                    Surface(
                                        modifier = Modifier.size(100.dp, 60.dp).clickable {
                                            val (targetWidth, targetHeight) = displayTargetSize(context)
                                            activeSignatureBitmap = decodeSampledBitmap(file, targetWidth, targetHeight)
                                            activeOffset = androidx.compose.ui.geometry.Offset.Zero
                                            activeScale = 1f
                                            activeRotation = 0f
                                            isFocusMode = true
                                            showSignOptions = false
                                        },
                                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Color.Gray.copy(0.2f))
                                    ) { ComposeImage(painter = rememberAsyncImagePainter(ImageRequest.Builder(context).data(file).size(200).build()), contentDescription = null, modifier = Modifier.padding(8.dp)) }
                                    
                                    IconButton(
                                        onClick = {
                                            selectedSignatureFile = file
                                            exportSignatureLauncher.launch("signature_${System.currentTimeMillis()}.png")
                                        },
                                        modifier = Modifier.align(Alignment.BottomEnd).size(22.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.FileDownload,
                                            contentDescription = stringResource(R.string.tool_sign_export_desc),
                                            tint = accentColor.copy(alpha = 0.7f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showSignaturePad) {
        SignaturePadDialog(
            onDismiss = { showSignaturePad = false },
            onSave = { bitmap, shouldSave ->
                if (shouldSave) saveSignature(bitmap)
                activeSignatureBitmap = bitmap
                activeOffset = androidx.compose.ui.geometry.Offset.Zero
                activeScale = 1f
                activeRotation = 0f
                isFocusMode = true
                showSignaturePad = false
                showSignOptions = false
            },
            accentColor = accentColor,
            initialColor = Color.Black
        )
    }
}

@Composable
fun SignaturePadDialog(
    onDismiss: () -> Unit,
    onSave: (Bitmap, Boolean) -> Unit,
    accentColor: Color,
    initialColor: Color
) {
    val density = LocalDensity.current
    var paths by remember { mutableStateOf(mutableStateListOf<Pair<Path, Color>>()) }
    var currentPath by remember { mutableStateOf<Path?>(null) }
    var shouldSaveSignature by remember { mutableStateOf(true) }
    var strokeColor by remember { mutableStateOf(initialColor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tool_sign_pad_title), fontWeight = FontWeight.Black) },
        text = {
            Column {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Color.Black, Color.Blue, Color(0xFFC00000), Color(0xFF0070C0), PaperPink).forEach { color ->
                        Surface(
                            onClick = { strokeColor = color },
                            modifier = Modifier.size(32.dp).border(2.dp, if (strokeColor == color) accentColor else Color.Transparent, CircleShape),
                            shape = CircleShape,
                            color = color
                        ) {}
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .border(1.dp, Color.Gray.copy(0.2f), RoundedCornerShape(16.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    currentPath = Path().apply { moveTo(offset.x, offset.y) }
                                    currentPath?.let { paths.add(it to strokeColor) }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentPath?.lineTo(change.position.x, change.position.y)
                                    val last = paths.removeAt(paths.size - 1)
                                    paths.add(last)
                                }
                            )
                        }
                ) {
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        paths.forEach { (path, color) ->
                            drawPath(
                                path = path.asComposePath(),
                                color = color,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = with(density) { 4.dp.toPx() },
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                                )
                            )
                        }
                    }
                }
                
                Spacer(Modifier.height(16.dp))
                
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = shouldSaveSignature, onCheckedChange = { shouldSaveSignature = it }, colors = CheckboxDefaults.colors(checkedColor = accentColor))
                    Text(stringResource(R.string.tool_sign_save_signature), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { paths.clear() }) { Text(stringResource(R.string.tool_sign_clear), color = Color.Gray, fontWeight = FontWeight.Bold) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (paths.isEmpty()) return@Button
                    val bitmap = Bitmap.createBitmap(1200, 1000, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    val paint = Paint().apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 16f
                        isAntiAlias = true
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                    }
                    
                    canvas.save()
                    canvas.translate(200f, 200f) 
                    paths.forEach { (path, color) -> 
                        paint.color = color.toArgb()
                        canvas.drawPath(path, paint) 
                    }
                    canvas.restore()
                    onSave(bitmap, shouldSaveSignature)
                },
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(12.dp),
                enabled = paths.isNotEmpty()
            ) { Text(stringResource(R.string.tool_sign_adopt), fontWeight = FontWeight.Black) }
        }
    )
}

@Composable
fun SignOptionCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(100.dp),
        shape = RoundedCornerShape(20.dp),
        color = color.copy(alpha = 0.05f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.1f))
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = color, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = color)
        }
    }
}

package com.paperknifeplus.app.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.image.PdfPageRequest
import com.paperknifeplus.app.ui.theme.PaperPink
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Collections

data class MergeFile(
    val uri: Uri,
    val name: String,
    val size: String,
    val isLocked: Boolean,
    var password: String? = null,
    var isUnlocked: Boolean = false,
    val decryptedUri: Uri? = null,
    val pageCount: Int = 0
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MergeView(
    initialUri: Uri? = null,
    initialPassword: String? = null,
    onBack: () -> Unit,
    onOpenPreview: (Uri, String, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = Color(0xFFF43F5E)

    var currentState by remember { mutableStateOf<ToolState>(ToolState.SELECTING) }
    var selectedFiles by remember { mutableStateOf<List<MergeFile>>(emptyList()) }
    var processingTime by remember { mutableStateOf("") }
    var progressCount by remember { mutableIntStateOf(0) }
    var isFileLoading by remember { mutableStateOf(false) }
    var mergedUri by remember { mutableStateOf<Uri?>(null) }
    
    // UI State
    var fileToUnlock by remember { mutableStateOf<MergeFile?>(null) }
    var lightboxFile by remember { mutableStateOf<MergeFile?>(null) }

    val imageLoader = coil.compose.LocalImageLoader.current

    fun handleUris(uris: List<Uri>, password: String? = null) {
        if (uris.isNotEmpty()) {
            isFileLoading = true
            scope.launch {
                val newFiles = uris.map { uri ->
                    val details = getUriDetails(context, uri)
                    val isLocked = checkIsEncryptedLocal(context, uri)
                    val count = if (!isLocked) getPageCount(context, uri, null) else 0
                    MergeFile(uri, details.name, details.size, isLocked, password = password, pageCount = count)
                }
                if (newFiles.isNotEmpty()) {
                    selectedFiles = selectedFiles + newFiles
                    currentState = ToolState.CONFIGURING
                }
                isFileLoading = false
            }
        }
    }

    LaunchedEffect(initialUri, initialPassword) {
        if (initialUri != null) {
            handleUris(listOf(initialUri), initialPassword)
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        handleUris(uris)
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { saveUri ->
            currentState = ToolState.PROCESSING
            val startTime = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                val sourcesToClose = mutableListOf<InputStream>()
                try {
                    val merger = PDFMergerUtility()
                    context.contentResolver.openOutputStream(saveUri, "w")?.use { outputStream ->
                        merger.destinationStream = outputStream
                        selectedFiles.forEachIndexed { index, file ->
                            withContext(Dispatchers.Main) { progressCount = index + 1 }
                            val uriToLoad = file.decryptedUri ?: file.uri
                            if (file.password != null && file.decryptedUri == null) {
                                context.contentResolver.openInputStream(uriToLoad)?.use { pSourceStream ->
                                    PDDocument.load(pSourceStream, file.password).use { doc ->
                                        doc.isAllSecurityToBeRemoved = true
                                        val baos = ByteArrayOutputStream()
                                        doc.save(baos)
                                        val bais = ByteArrayInputStream(baos.toByteArray())
                                        sourcesToClose.add(bais)
                                        merger.addSource(bais)
                                    }
                                }
                            } else {
                                context.contentResolver.openInputStream(uriToLoad)?.let { inputStream ->
                                    sourcesToClose.add(inputStream)
                                    merger.addSource(inputStream)
                                }
                            }
                        }
                        merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
                        outputStream.flush()
                    }
                    val endTime = System.currentTimeMillis()
                    val timeStr = String.format("%.1fs", (endTime - startTime) / 1000.0)
                    val finalCount = getPageCount(context, saveUri, null)
                    withContext(Dispatchers.Main) {
                        processingTime = timeStr
                        mergedUri = saveUri
                        SessionManager.addEntry(
                            getUriDetails(context, saveUri).name,
                            context.getString(R.string.tool_merge_name),
                            "merge",
                            context.resources.getQuantityString(
                                R.plurals.tool_merge_history_size,
                                selectedFiles.size,
                                selectedFiles.size
                            ),
                            ToolCatalog.icon("merge"),
                            saveUri,
                            finalCount
                        )
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.tool_merge_failed, e.message),
                            Toast.LENGTH_LONG
                        ).show()
                        currentState = ToolState.CONFIGURING
                    }
                } finally {
                    sourcesToClose.forEach { try { it.close() } catch (e: Exception) {} }
                }
            }
        }
    }

    LaunchedEffect(Unit) { PDFBoxResourceLoader.init(context) }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "merge",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_merge_change),
                    onAction = { selectedFiles = emptyList(); currentState = ToolState.SELECTING },
                    showAction = selectedFiles.isNotEmpty() && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isFileLoading) {
                LoadingStateView(accentColor, false, stringResource(R.string.tool_merge_loading))
            } else {
                when (currentState) {
                    ToolState.SELECTING -> {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("application/pdf") },
                            isDark = isDark,
                            icon = ToolCatalog.icon("merge"),
                            title = stringResource(R.string.tool_merge_select_title),
                            subtitle = stringResource(R.string.tool_merge_select_subtitle),
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)
                        )
                    }
                    
                    ToolState.CONFIGURING -> {
                        val listState = rememberLazyListState()

                        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(stringResource(R.string.tool_merge_drag_drop_soon), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(top = 8.dp, bottom = 120.dp)
                            ) {
                                itemsIndexed(
                                    items = selectedFiles,
                                    key = { index, file -> "${index}_${file.uri}" }
                                ) { index, file ->
                                    Box(
                                        modifier = Modifier
                                            .animateItemPlacement()
                                    ) {
                                        MergeFileListItem(
                                            file = file,
                                            index = index,
                                            accentColor = accentColor,
                                            imageLoader = imageLoader,
                                            onDelete = { selectedFiles = selectedFiles.filterIndexed { i, _ -> i != index } },
                                            onUnlock = { fileToUnlock = file },
                                            onClick = { lightboxFile = file },
                                            onMoveUp = { 
                                                if (index > 0) {
                                                    val newList = selectedFiles.toMutableList()
                                                    val temp = newList[index]
                                                    newList[index] = newList[index - 1]
                                                    newList[index - 1] = temp
                                                    selectedFiles = newList
                                                }
                                            },
                                            onMoveDown = { 
                                                if (index < selectedFiles.lastIndex) {
                                                    val newList = selectedFiles.toMutableList()
                                                    val temp = newList[index]
                                                    newList[index] = newList[index + 1]
                                                    newList[index + 1] = temp
                                                    selectedFiles = newList
                                                }
                                            },
                                            isFirst = index == 0,
                                            isLast = index == selectedFiles.lastIndex
                                        )
                                    }
                                }
                                
                                item {
                                    Surface(
                                        onClick = { pickLauncher.launch("application/pdf") },
                                        modifier = Modifier.fillMaxWidth().height(80.dp),
                                        shape = RoundedCornerShape(16.dp),
                                        color = accentColor.copy(0.05f),
                                        border = BorderStroke(1.dp, accentColor.copy(0.2f))
                                    ) {
                                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Filled.Add, null, tint = accentColor)
                                            Spacer(Modifier.width(8.dp))
                                            Text(stringResource(R.string.tool_merge_add_more), fontSize = 11.sp, fontWeight = FontWeight.Black, color = accentColor)
                                        }
                                    }
                                }
                            }

                            val allReady = selectedFiles.size > 1 && selectedFiles.all { !it.isLocked || it.isUnlocked }
                            Button(
                                onClick = { saveLauncher.launch("merged_${System.currentTimeMillis() / 1000}.pdf") },
                                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp).height(60.dp),
                                enabled = allReady,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accentColor, 
                                    contentColor = Color.White,
                                    disabledContainerColor = accentColor.copy(alpha = 0.3f)
                                )
                            ) {
                                Text(
                                    text = if (allReady) {
                                        pluralStringResource(
                                            R.plurals.tool_merge_action_merge,
                                            selectedFiles.size,
                                            selectedFiles.size
                                        )
                                    } else {
                                        stringResource(R.string.tool_merge_unlock_all)
                                    },
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                    
                    ToolState.PROCESSING -> {
                        ProcessingStateView(
                            accentColor = accentColor,
                            uri = selectedFiles.firstOrNull()?.decryptedUri ?: selectedFiles.firstOrNull()?.uri,
                            password = if (selectedFiles.firstOrNull()?.decryptedUri != null) null else selectedFiles.firstOrNull()?.password,
                            text = stringResource(R.string.tool_merge_processing),
                            current = progressCount,
                            total = selectedFiles.size,
                            showWarning = false
                        )
                    }
                    ToolState.SUCCESS -> {
                        SuccessView(
                            message = stringResource(R.string.tool_merge_success_title),
                            subMessage = pluralStringResource(
                                R.plurals.tool_merge_success_sub,
                                selectedFiles.size,
                                selectedFiles.size
                            ),
                            processingTime = processingTime,
                            onDone = onBack,
                            onProcessMore = { selectedFiles = emptyList(); mergedUri = null; currentState = ToolState.SELECTING },
                            onPreview = {
                                mergedUri?.let { uri ->
                                    scope.launch {
                                        onOpenPreview(
                                            uri,
                                            context.getString(R.string.tool_merge_preview_title),
                                            getPageCount(context, uri, null)
                                        )
                                    }
                                }
                            },
                            accentColor = accentColor
                        )
                    }
                    else -> {}
                }
            }
            
            if (fileToUnlock != null) {
                val currentFileToUnlock = fileToUnlock!!
                LockedFilePrompt(
                    fileName = currentFileToUnlock.name,
                    onDismiss = { fileToUnlock = null },
                    onUnlocked = { password ->
                        isFileLoading = true
                        scope.launch(Dispatchers.IO) {
                            val decryptedUri = decryptToCache(context, currentFileToUnlock.uri, password)
                            if (decryptedUri != null) {
                                val count = getPageCount(context, decryptedUri, null)
                                withContext(Dispatchers.Main) {
                                    selectedFiles = selectedFiles.map { if (it.uri == currentFileToUnlock.uri) it.copy(isUnlocked = true, password = password, decryptedUri = decryptedUri, pageCount = count) else it }
                                    fileToUnlock = null
                                    isFileLoading = false
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, context.getString(R.string.tool_merge_invalid_password), Toast.LENGTH_SHORT).show()
                                    isFileLoading = false
                                }
                            }
                        }
                    },
                    accentColor = accentColor,
                    isLoading = isFileLoading
                )
            }
        }
    }

    if (lightboxFile != null) {
        val currentLightboxFile = lightboxFile!!
        PageLightbox(
            uri = currentLightboxFile.decryptedUri ?: currentLightboxFile.uri,
            initialPage = 0,
            totalCount = currentLightboxFile.pageCount,
            password = if (currentLightboxFile.decryptedUri != null) null else currentLightboxFile.password,
            onDismiss = { lightboxFile = null }
        )
    }
}

@Composable
fun MergeFileListItem(
    file: MergeFile,
    index: Int,
    accentColor: Color,
    imageLoader: coil.ImageLoader,
    onDelete: () -> Unit,
    onUnlock: () -> Unit,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    isFirst: Boolean,
    isLast: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth().height(100.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color.Gray.copy(0.1f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // Thumbnail
            Box(Modifier.width(80.dp).fillMaxHeight().background(Color.Gray.copy(0.05f))) {
                if (file.isLocked && !file.isUnlocked) {
                    Icon(Icons.Outlined.Lock, null, tint = accentColor.copy(0.3f), modifier = Modifier.align(Alignment.Center).size(24.dp))
                } else {
                    val request = remember(file.uri, file.decryptedUri, file.password) { 
                        PdfPageRequest(file.decryptedUri ?: file.uri, 0, if (file.decryptedUri != null) null else file.password, 0.4f) 
                    }
                    Image(
                        painter = rememberAsyncImagePainter(request, imageLoader),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().clickable { onClick() },
                        contentScale = ContentScale.Crop
                    )
                }
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                    color = Color.Black.copy(0.6f),
                    shape = CircleShape
                ) {
                    Text(text = "${index + 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
                }
            }
            
            // Info
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(file.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(file.size, fontSize = 11.sp, color = Color.Gray)
                if (file.isLocked && !file.isUnlocked) {
                    Text(stringResource(R.string.tool_merge_locked), fontSize = 10.sp, fontWeight = FontWeight.Black, color = accentColor)
                }
            }
            
            // Actions
            if (file.isLocked && !file.isUnlocked) {
                IconButton(onClick = onUnlock) {
                    Icon(Icons.Filled.LockOpen, null, tint = accentColor)
                }
            }
            
            Column {
                IconButton(onClick = onMoveUp, enabled = !isFirst) {
                    Icon(
                        Icons.Filled.KeyboardArrowUp, null, 
                        tint = if (isFirst) Color.Gray.copy(0.2f) else Color.Gray
                    )
                }
                IconButton(onClick = onMoveDown, enabled = !isLast) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown, null, 
                        tint = if (isLast) Color.Gray.copy(0.2f) else Color.Gray
                    )
                }
            }
            
            IconButton(onClick = onDelete, modifier = Modifier.padding(end = 8.dp)) {
                Icon(Icons.Filled.DeleteOutline, null, tint = Color.Gray)
            }
        }
    }
}

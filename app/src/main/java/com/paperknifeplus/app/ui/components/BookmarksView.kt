package com.paperknifeplus.app.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paperknifeplus.app.R
import com.paperknifeplus.app.ui.theme.PaperPink
import com.paperknifeplus.app.data.image.PdDocumentPool
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Bookmark(
    val title: String,
    val pageIndex: Int
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksView(
    initialUri: Uri? = null,
    onBack: () -> Unit,
    onOpenPreview: (Uri, String, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = Color(0xFFF43F5E)

    var currentState by remember { mutableStateOf<ToolState>(ToolState.SELECTING) }
    var selectedUri by remember { mutableStateOf(initialUri) }
    var outputUri by remember { mutableStateOf<Uri?>(null) }
    var fileName by remember { mutableStateOf("") }
    var fileSize by remember { mutableStateOf("") }
    var pageCount by remember { mutableIntStateOf(0) }
    var isFileLoading by remember { mutableStateOf(false) }
    var processingTime by remember { mutableStateOf("") }
    var unlockPassword by remember { mutableStateOf("") }
    var fileToUnlock by remember { mutableStateOf<String?>(null) }
    
    var bookmarks by remember { mutableStateOf<List<Bookmark>>(emptyList()) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun extractBookmarks(uri: Uri, pass: String?) {
        scope.launch(Dispatchers.IO) {
            try {
                val document = PdDocumentPool.acquire(context, uri, pass)
                if (document != null) {
                    val outline = document.documentCatalog.documentOutline
                    val list = mutableListOf<Bookmark>()
                    var unresolvedBookmarks = 0
                    
                    fun resolvePage(item: PDOutlineItem): Int {
                        try {
                            val dest = item.destination
                            if (dest is com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination) {
                                val pageIndex = document.pages.indexOf(dest.page)
                                if (pageIndex >= 0) return pageIndex
                            }
                        } catch (e: Exception) {}
                        unresolvedBookmarks++
                        return 0
                    }

                    fun traverse(item: PDOutlineItem?) {
                        var current = item
                        while (current != null) {
                            list.add(Bookmark(current.title, resolvePage(current)))
                            traverse(current.firstChild)
                            current = current.nextSibling
                        }
                    }
                    
                    if (outline != null) traverse(outline.firstChild)
                    val unresolved = unresolvedBookmarks
                    
                    withContext(Dispatchers.Main) {
                        bookmarks = list
                        pageCount = document.numberOfPages
                        currentState = ToolState.CONFIGURING
                        isFileLoading = false
                        fileToUnlock = null
                        if (unresolved > 0) {
                            Toast.makeText(
                                context,
                                context.resources.getQuantityString(R.plurals.tool_bookmarks_unresolved, unresolved, unresolved),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) { 
                        fileToUnlock = getUriDetails(context, uri).name
                        isFileLoading = false 
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { isFileLoading = false }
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
            extractBookmarks(it, null)
        }
    }

    val extractLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { saveUri ->
            currentState = ToolState.PROCESSING
            val startTime = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(selectedUri!!)?.use { inputStream ->
                        val document = if (unlockPassword.isNotEmpty()) PDDocument.load(inputStream, unlockPassword) else PDDocument.load(inputStream)
                        if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
                        
                        val target = PDDocument()
                        if (target.isEncrypted) target.isAllSecurityToBeRemoved = true
                        
                        // Extract only pages that have bookmarks
                        val bookmarkedIndices = bookmarks.map { it.pageIndex }.toSet().sorted()
                        bookmarkedIndices.forEach { idx ->
                            if (idx in 0 until document.numberOfPages) {
                                target.addPage(document.getPage(idx))
                            }
                        }
                        
                        saveAndFlush(context, target, saveUri)
                        document.close()
                    }
                    withContext(Dispatchers.Main) {
                        processingTime = String.format("%.1fs", (System.currentTimeMillis() - startTime) / 1000.0)
                        outputUri = saveUri
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_bookmarks_extraction_failed, e.message), Toast.LENGTH_LONG).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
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
                        
                        val outline = PDDocumentOutline()
                        document.documentCatalog.documentOutline = outline
                        
                        bookmarks.forEach { bm ->
                            val item = PDOutlineItem()
                            item.title = bm.title
                            val dest = com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination()
                            dest.page = document.getPage(bm.pageIndex)
                            item.destination = dest
                            outline.addLast(item)
                        }
                        
                        saveAndFlush(context, document, saveUri)
                    }
                    val endTime = System.currentTimeMillis()
                    withContext(Dispatchers.Main) {
                        processingTime = String.format("%.1fs", (endTime - startTime) / 1000.0)
                        outputUri = saveUri
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.tool_bookmarks_error, e.message), Toast.LENGTH_LONG).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) { PDFBoxResourceLoader.init(context) }

    LaunchedEffect(initialUri) {
        if (initialUri != null) {
            selectedUri = initialUri
            val details = getUriDetails(context, initialUri)
            fileName = details.name
            fileSize = details.size
            isFileLoading = true
            extractBookmarks(initialUri, null)
        }
    }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "bookmarks",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_bookmarks_change),
                    onAction = { selectedUri = null; currentState = ToolState.SELECTING },
                    showAction = selectedUri != null && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            if (isFileLoading) {
                LoadingStateView(accentColor, false, stringResource(R.string.tool_bookmarks_loading))
            } else {
                when (currentState) {
                    ToolState.SELECTING -> {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("application/pdf") }, 
                            isDark = isDark,
                            icon = ToolCatalog.icon("bookmarks"),
                            title = stringResource(R.string.tool_bookmarks_select_title),
                            subtitle = stringResource(R.string.tool_bookmarks_select_subtitle),
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    ToolState.CONFIGURING -> {
                        Column(Modifier.fillMaxSize()) {
                            ToolFileCard(
                                fileName = fileName,
                                fileSize = fileSize,
                                pageCount = pageCount,
                                icon = ToolCatalog.icon("bookmarks"),
                                accentColor = accentColor,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                            )
                            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.tool_bookmarks_count, bookmarks.size), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accentColor)
                                Button(onClick = { showAddDialog = true }, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)) {
                                    Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.tool_bookmarks_add), fontSize = 11.sp, fontWeight = FontWeight.Black)
                                }
                            }

                            if (bookmarks.isEmpty()) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.tool_bookmarks_empty), color = Color.Gray, fontSize = 14.sp)
                                }
                            } else {
                                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(bookmarks) { bm ->
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(16.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                                        ) {
                                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.Bookmark, null, tint = accentColor, modifier = Modifier.size(20.dp))
                                                Spacer(Modifier.width(16.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(bm.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                    Text(stringResource(R.string.tool_bookmarks_page, bm.pageIndex + 1), fontSize = 10.sp, color = Color.Gray)
                                                }
                                                IconButton(onClick = { bookmarks = bookmarks - bm }) {
                                                    Icon(Icons.Filled.Delete, null, tint = Color.Gray, modifier = Modifier.size(20.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            
                            Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(
                                    onClick = { saveLauncher.launch(fileName.replace(".pdf", "") + "-nav.pdf") },
                                    modifier = Modifier.weight(1f).height(60.dp),
                                    shape = RoundedCornerShape(20.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
                                ) {
                                    Text(stringResource(R.string.tool_bookmarks_save_pdf), fontWeight = FontWeight.Black)
                                }
                                OutlinedButton(
                                    onClick = { extractLauncher.launch(fileName.replace(".pdf", "") + "-extract.pdf") },
                                    modifier = Modifier.weight(1f).height(60.dp),
                                    enabled = bookmarks.isNotEmpty(),
                                    shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.3f))
                                ) {
                                    Text(stringResource(R.string.tool_bookmarks_extract_pages), fontWeight = FontWeight.Black, color = accentColor)
                                }
                            }
                        }
                    }
                    ToolState.PROCESSING -> {
                        ProcessingStateView(
                            accentColor = accentColor,
                            uri = selectedUri,
                            password = unlockPassword.ifEmpty { null },
                            text = stringResource(R.string.tool_bookmarks_processing),
                            current = 0,
                            total = 0,
                            showWarning = false
                        )
                    }
                    ToolState.SUCCESS -> {
                        SuccessView(
                            message = stringResource(R.string.common_task_complete),
                            subMessage = stringResource(R.string.tool_bookmarks_success_sub),
                            processingTime = processingTime,
                            onDone = onBack,
                            onProcessMore = { 
                                selectedUri = null
                                bookmarks = emptyList()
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
                                    extractBookmarks(selectedUri!!, pass)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.tool_bookmarks_invalid_password), Toast.LENGTH_SHORT).show()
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

    if (showAddDialog) {
        var title by remember { mutableStateOf("") }
        var pageNum by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(stringResource(R.string.tool_bookmarks_dialog_title), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.tool_bookmarks_title_label)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pageNum, onValueChange = { if (it.all { c -> c.isDigit() }) pageNum = it }, label = { Text(stringResource(R.string.tool_bookmarks_page_label, pageCount)) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val p = pageNum.toIntOrNull()?.let { it - 1 }
                    if (title.isNotBlank() && p != null && p in 0 until pageCount) {
                        bookmarks = bookmarks + Bookmark(title, p)
                        showAddDialog = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)) { Text(stringResource(R.string.tool_bookmarks_add)) }
            }
        )
    }
}

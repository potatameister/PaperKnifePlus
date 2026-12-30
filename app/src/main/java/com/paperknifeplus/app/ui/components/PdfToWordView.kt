package com.paperknifeplus.app.ui.components

import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.docx.DocxWriter
import com.paperknifeplus.app.data.docx.PdfToDocx
import com.paperknifeplus.app.data.docx.renderNativePdfPage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DOCX_MIME_TYPE =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

@Composable
fun PdfToWordView(
    initialUri: Uri? = null,
    onBack: () -> Unit,
    onOpenPreview: (Uri, String, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = Color(0xFF14B8A6)

    var currentState by remember { mutableStateOf<ToolState>(ToolState.SELECTING) }
    var selectedUri by remember { mutableStateOf(initialUri) }
    var unlockPassword by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var fileSize by remember { mutableStateOf("") }
    var pageCount by remember { mutableIntStateOf(0) }
    var processingTime by remember { mutableStateOf("") }
    var progressCount by remember { mutableIntStateOf(0) }
    var totalPagesForProgress by remember { mutableIntStateOf(0) }
    var showLoadingWarning by remember { mutableStateOf(false) }
    var fileToUnlock by remember { mutableStateOf<String?>(null) }
    var isFileLoading by remember { mutableStateOf(false) }

    LaunchedEffect(currentState) {
        if (currentState == ToolState.PROCESSING) {
            delay(5000)
            showLoadingWarning = true
        } else {
            showLoadingWarning = false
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

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(DOCX_MIME_TYPE)
    ) { uri ->
        uri?.let { saveUri ->
            currentState = ToolState.PROCESSING
            progressCount = 0
            totalPagesForProgress = pageCount
            val startTime = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                var document: PDDocument? = null
                var pdfDescriptor: ParcelFileDescriptor? = null
                var nativeRenderer: PdfRenderer? = null
                try {
                    val inputStream = context.contentResolver.openInputStream(selectedUri!!)
                        ?: throw IllegalStateException(context.getString(R.string.tool_pdf2word_read_failed))
                    document = inputStream.use { stream ->
                        if (unlockPassword.isNotEmpty()) {
                            PDDocument.load(stream, unlockPassword)
                        } else {
                            PDDocument.load(stream)
                        }
                    }
                    val doc = document ?: throw IllegalStateException(context.getString(R.string.tool_pdf2word_read_failed))
                    if (unlockPassword.isEmpty()) {
                        try {
                            val pfd = context.contentResolver.openFileDescriptor(selectedUri!!, "r")
                            if (pfd != null) {
                                pdfDescriptor = pfd
                                nativeRenderer = PdfRenderer(pfd)
                            }
                        } catch (e: Exception) {
                            try {
                                nativeRenderer?.close()
                            } catch (_: Exception) {
                            }
                            nativeRenderer = null
                            try {
                                pdfDescriptor?.close()
                            } catch (_: Exception) {
                            }
                            pdfDescriptor = null
                        }
                    }
                    val pageBitmapProvider = nativeRenderer?.let { renderer ->
                        { pageIndex: Int, dpi: Int ->
                            renderNativePdfPage(renderer, pageIndex, dpi)
                        }
                    }
                    val docx = PdfToDocx.convert(
                        document = doc,
                        onProgress = { done, total ->
                            scope.launch(Dispatchers.Main) {
                                progressCount = done
                                totalPagesForProgress = total
                            }
                        },
                        pageBitmapProvider = pageBitmapProvider
                    )
                    val outputStream = context.contentResolver.openOutputStream(saveUri)
                        ?: throw IllegalStateException(context.getString(R.string.tool_pdf2word_save_failed))
                    outputStream.use { out -> DocxWriter.write(docx, out) }

                    val endTime = System.currentTimeMillis()
                    val timeStr = String.format("%.1fs", (endTime - startTime) / 1000.0)
                    val details = getUriDetails(context, saveUri)
                    withContext(Dispatchers.Main) {
                        processingTime = timeStr
                        fileName = details.name
                        SessionManager.addEntry(
                            details.name,
                            context.getString(R.string.tool_pdf2word_name),
                            "pdf2word",
                            details.size,
                            ToolCatalog.icon("pdf2word"),
                            saveUri,
                            mimeType = DOCX_MIME_TYPE
                        )
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.tool_pdf2word_error, e.message),
                            Toast.LENGTH_LONG
                        ).show()
                        currentState = ToolState.CONFIGURING
                    }
                } finally {
                    try {
                        nativeRenderer?.close()
                    } catch (_: Exception) {
                    }
                    try {
                        pdfDescriptor?.close()
                    } catch (_: Exception) {
                    }
                    try {
                        document?.close()
                    } catch (_: Exception) {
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

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "pdf2word",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_pdf2word_change),
                    onAction = { selectedUri = null; currentState = ToolState.SELECTING },
                    showAction = selectedUri != null && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            if (isFileLoading) {
                LoadingStateView(accentColor, showLoadingWarning, stringResource(R.string.tool_pdf2word_loading))
            } else {
                when (currentState) {
                    ToolState.SELECTING -> {
                        SelectionGrid(
                            onSelect = { pickLauncher.launch("application/pdf") },
                            isDark = isDark,
                            icon = ToolCatalog.icon("pdf2word"),
                            title = stringResource(R.string.tool_pdf2word_select_title),
                            subtitle = stringResource(R.string.tool_pdf2word_select_subtitle),
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    ToolState.CONFIGURING -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(12.dp))

                            Box(modifier = Modifier.weight(1f).fillMaxWidth(0.75f)) {
                                UnifiedPdfPreview(
                                    uri = selectedUri!!,
                                    pageCount = pageCount,
                                    mode = PreviewMode.COVER,
                                    password = unlockPassword.ifEmpty { null },
                                    accentColor = accentColor
                                )
                            }

                            Spacer(Modifier.height(12.dp))
                            Text(
                                fileName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                stringResource(
                                    R.string.common_file_meta,
                                    fileSize,
                                    pluralStringResource(R.plurals.common_page_count, pageCount, pageCount)
                                ),
                                fontSize = 10.sp,
                                color = Color.Gray
                            )

                            Spacer(Modifier.height(20.dp))
                            Text(
                                stringResource(R.string.tool_pdf2word_ready),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                color = accentColor,
                                letterSpacing = 1.5.sp
                            )
                            Text(
                                stringResource(R.string.tool_pdf2word_description),
                                fontSize = 11.sp,
                                color = Color.Gray,
                                modifier = Modifier.padding(top = 4.dp),
                                textAlign = TextAlign.Center
                            )

                            Spacer(Modifier.height(24.dp))

                            Button(
                                onClick = {
                                    saveLauncher.launch(
                                        fileName.substringBeforeLast('.', fileName) + ".docx"
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().height(60.dp),
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accentColor,
                                    contentColor = Color.White
                                )
                            ) {
                                Text(
                                    stringResource(R.string.tool_pdf2word_action),
                                    fontWeight = FontWeight.Black,
                                    color = Color.White
                                )
                            }
                            Spacer(Modifier.height(32.dp))
                        }
                    }
                    ToolState.PROCESSING -> {
                        ProcessingStateView(
                            accentColor = accentColor,
                            uri = selectedUri,
                            password = unlockPassword.ifEmpty { null },
                            text = stringResource(
                                R.string.tool_pdf2word_processing,
                                progressCount,
                                totalPagesForProgress
                            ),
                            current = progressCount,
                            total = totalPagesForProgress,
                            showWarning = showLoadingWarning
                        )
                    }
                    ToolState.SUCCESS -> {
                        SuccessView(
                            message = stringResource(R.string.tool_pdf2word_success_title),
                            subMessage = stringResource(R.string.tool_pdf2word_success_sub),
                            processingTime = processingTime,
                            onDone = onBack,
                            onProcessMore = {
                                selectedUri = null
                                unlockPassword = ""
                                pageCount = 0
                                progressCount = 0
                                totalPagesForProgress = 0
                                currentState = ToolState.SELECTING
                            },
                            showPreviewButton = false,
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
                        unlockPassword = pass
                        isFileLoading = true
                        scope.launch(Dispatchers.IO) {
                            val count = getPageCount(context, selectedUri!!, pass)
                            if (count > 0) {
                                withContext(Dispatchers.Main) {
                                    pageCount = count
                                    currentState = ToolState.CONFIGURING
                                    isFileLoading = false
                                    fileToUnlock = null
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.tool_pdf2word_invalid_password),
                                        Toast.LENGTH_SHORT
                                    ).show()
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
}

package com.paperknifeplus.app.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.docx.DocxToPdfConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WordToPdfView(
    initialUri: Uri? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == Color.Black
    val accentColor = Color(0xFF14B8A6)

    var currentState by remember { mutableStateOf<ToolState>(ToolState.SELECTING) }
    var selectedUri by remember { mutableStateOf(initialUri) }
    var fileName by remember { mutableStateOf("") }
    var fileSize by remember { mutableStateOf("") }
    var processingTime by remember { mutableStateOf("") }
    var showLoadingWarning by remember { mutableStateOf(false) }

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
            val details = getUriDetails(context, it)
            val name = details.name
            val lower = name.lowercase()
            when {
                lower.endsWith(".docx") -> {
                    selectedUri = it
                    fileName = name
                    fileSize = details.size
                    currentState = ToolState.CONFIGURING
                }
                lower.endsWith(".doc") -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.tool_word2pdf_unsupported),
                        Toast.LENGTH_LONG
                    ).show()
                }
                else -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.tool_word2pdf_invalid_file),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { saveUri ->
        if (saveUri != null) {
            currentState = ToolState.PROCESSING
            scope.launch {
                val start = System.currentTimeMillis()
                try {
                    DocxToPdfConverter.convert(context, selectedUri!!, saveUri)
                    val time = String.format("%.1fs", (System.currentTimeMillis() - start) / 1000.0)
                    withContext(Dispatchers.Main) {
                        processingTime = time
                        val outDetails = getUriDetails(context, saveUri)
                        fileName = outDetails.name
                        SessionManager.addEntry(
                            fileName,
                            context.getString(R.string.tool_word2pdf_name),
                            "word2pdf",
                            outDetails.size,
                            ToolCatalog.icon("word2pdf"),
                            saveUri,
                            mimeType = "application/pdf"
                        )
                        currentState = ToolState.SUCCESS
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.tool_word2pdf_error, e.message ?: ""),
                            Toast.LENGTH_LONG
                        ).show()
                        currentState = ToolState.CONFIGURING
                    }
                }
            }
        }
    }

    LaunchedEffect(initialUri) {
        selectedUri = null
        fileName = ""
        fileSize = ""
        currentState = ToolState.SELECTING
        if (initialUri != null) {
            val details = getUriDetails(context, initialUri)
            val name = details.name
            val lower = name.lowercase()
            when {
                lower.endsWith(".docx") -> {
                    selectedUri = initialUri
                    fileName = name
                    fileSize = details.size
                    currentState = ToolState.CONFIGURING
                }
                lower.endsWith(".doc") -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.tool_word2pdf_unsupported),
                        Toast.LENGTH_LONG
                    ).show()
                }
                else -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.tool_word2pdf_invalid_file),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            if (currentState != ToolState.SUCCESS && currentState != ToolState.PROCESSING) {
                ToolTopBar(
                    toolId = "word2pdf",
                    onBack = onBack,
                    actionLabel = stringResource(R.string.tool_word2pdf_change),
                    onAction = { selectedUri = null; currentState = ToolState.SELECTING },
                    showAction = selectedUri != null && currentState == ToolState.CONFIGURING,
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            when (currentState) {
                ToolState.SELECTING -> {
                    SelectionGrid(
                        onSelect = { pickLauncher.launch("*/*") },
                        isDark = isDark,
                        icon = ToolCatalog.icon("word2pdf"),
                        title = stringResource(R.string.tool_word2pdf_select_title),
                        subtitle = stringResource(R.string.tool_word2pdf_select_subtitle),
                        accentColor = accentColor,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                ToolState.CONFIGURING -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .background(accentColor.copy(alpha = 0.12f), RoundedCornerShape(28.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = ToolCatalog.icon("word2pdf"),
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(48.dp)
                            )
                        }

                        Spacer(Modifier.height(20.dp))

                        Text(
                            fileName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            fileSize,
                            fontSize = 11.sp,
                            color = Color.Gray
                        )

                        Spacer(Modifier.height(24.dp))
                        Text(
                            stringResource(R.string.tool_word2pdf_ready),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = accentColor,
                            letterSpacing = 1.5.sp
                        )
                        Text(
                            stringResource(R.string.tool_word2pdf_description),
                            fontSize = 12.sp,
                            color = Color.Gray,
                            modifier = Modifier.padding(top = 6.dp),
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(28.dp))

                        Button(
                            onClick = {
                                saveLauncher.launch(
                                    fileName.substringBeforeLast('.', fileName) + ".pdf"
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
                                stringResource(R.string.tool_word2pdf_action),
                                fontWeight = FontWeight.Black,
                                color = Color.White
                            )
                        }
                        Spacer(Modifier.height(32.dp))
                    }
                }
                ToolState.PROCESSING -> {
                    LoadingStateView(
                        accentColor,
                        showLoadingWarning,
                        stringResource(R.string.tool_word2pdf_processing)
                    )
                }
                ToolState.SUCCESS -> {
                    SuccessView(
                        message = stringResource(R.string.tool_word2pdf_success_title),
                        subMessage = stringResource(R.string.tool_word2pdf_success_sub),
                        processingTime = processingTime,
                        onDone = onBack,
                        onProcessMore = {
                            selectedUri = null
                            currentState = ToolState.SELECTING
                            processingTime = ""
                        },
                        showPreviewButton = false,
                        accentColor = accentColor
                    )
                }
                else -> {}
            }
        }
    }
}

package com.paperknifeplus.app.data.docx

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Converts a DOCX document to PDF completely offline using a hidden WebView,
 * docx-preview (rendering) and Android's PrintDocumentAdapter (PDF output).
 */
object DocxToPdfConverter {

    private const val ASSET_BASE_URL = "file:///android_asset/docx/"
    private const val CHUNK_SIZE = 96_000
    private const val RENDER_TIMEOUT_MS = 120_000L
    private const val PRINT_TIMEOUT_MS = 120_000L

    private data class RenderInfo(
        val widthPt: Double,
        val heightPt: Double,
        val pages: Int
    )

    private class DocumentBridge(
        private val rendered: CompletableDeferred<RenderInfo>
    ) {
        @JavascriptInterface
        fun onRendered(widthPt: Double, heightPt: Double, pages: Int) {
            rendered.complete(RenderInfo(widthPt, heightPt, pages))
        }

        @JavascriptInterface
        fun onError(message: String?) {
            rendered.completeExceptionally(
                IOException("Could not render document: ${message ?: "unknown error"}")
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun convert(context: Context, inputUri: Uri, outputUri: Uri) {
        val appContext = context.applicationContext
        var webView: WebView? = null
        var tempPdf: File? = null

        try {
            // Read DOCX bytes and encode to base64, read viewer.html from assets.
            val base64Doc = withContext(Dispatchers.IO) {
                val bytes = try {
                    appContext.contentResolver.openInputStream(inputUri)?.use { it.readBytes() }
                        ?: throw IOException("Could not read document")
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    throw IOException("Could not read document", e)
                }
                if (bytes.isEmpty()) {
                    throw IOException("Could not read document: file is empty")
                }
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }

            val html = withContext(Dispatchers.IO) {
                try {
                    appContext.assets.open("docx/viewer.html")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                } catch (e: IOException) {
                    throw IOException("Could not render document: viewer missing", e)
                } catch (e: Exception) {
                    throw IOException("Could not render document: viewer missing", e)
                }
            }

            val pdfFile = withContext(Dispatchers.IO) {
                File(appContext.cacheDir, "docx_to_pdf_${System.currentTimeMillis()}.pdf")
            }
            tempPdf = pdfFile

            val rendered = CompletableDeferred<RenderInfo>()

            webView = withContext(Dispatchers.Main) {
                val wv = WebView(appContext)
                wv.settings.javaScriptEnabled = true
                wv.settings.allowFileAccess = true
                wv.setBackgroundColor(Color.WHITE)
                wv.webViewClient = object : WebViewClient() {
                    private var injected = false

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (injected) return
                        injected = true
                        var index = 0
                        while (index < base64Doc.length) {
                            val end = minOf(index + CHUNK_SIZE, base64Doc.length)
                            val chunk = base64Doc.substring(index, end)
                            view?.evaluateJavascript("window.__appendChunk('$chunk')", null)
                            index = end
                        }
                        view?.evaluateJavascript("window.__renderDocx()", null)
                    }
                }
                wv.addJavascriptInterface(DocumentBridge(rendered), "Android")
                wv.loadDataWithBaseURL(ASSET_BASE_URL, html, "text/html", "UTF-8", null)
                wv
            }

            val info = try {
                withTimeout(RENDER_TIMEOUT_MS) { rendered.await() }
            } catch (e: TimeoutCancellationException) {
                throw IOException("Could not render document: timed out", e)
            }

            val widthMils = (info.widthPt / 72.0 * 1000.0).roundToInt().coerceAtLeast(1)
            val heightMils = (info.heightPt / 72.0 * 1000.0).roundToInt().coerceAtLeast(1)

            val attrs = PrintAttributes.Builder()
                .setMediaSize(
                    PrintAttributes.MediaSize("paperknife", "PaperKnife", widthMils, heightMils)
                )
                .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build()

            val written = CompletableDeferred<Unit>()
            val activeWebView = webView
                ?: throw IOException("Could not render document: WebView unavailable")

            withContext(Dispatchers.Main) {
                val adapter = activeWebView.createPrintDocumentAdapter("PaperKnife")
                val mainHandler = Handler(Looper.getMainLooper())
                adapter.onLayout(
                    null,
                    attrs,
                    null,
                    object : PrintDocumentAdapter.LayoutResultCallback() {
                        override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                            mainHandler.post {
                                val pfd: ParcelFileDescriptor? = try {
                                    ParcelFileDescriptor.open(
                                        pdfFile,
                                        ParcelFileDescriptor.MODE_CREATE or
                                            ParcelFileDescriptor.MODE_READ_WRITE or
                                            ParcelFileDescriptor.MODE_TRUNCATE
                                    )
                                } catch (e: Exception) {
                                    written.completeExceptionally(IOException("Print failed", e))
                                    null
                                }
                                if (pfd == null) return@post
                                try {
                                    adapter.onWrite(
                                        arrayOf(PageRange.ALL_PAGES),
                                        pfd,
                                        null,
                                        object : PrintDocumentAdapter.WriteResultCallback() {
                                            override fun onWriteFinished(pages: Array<out PageRange>?) {
                                                try {
                                                    pfd.close()
                                                } catch (_: Exception) {
                                                }
                                                written.complete(Unit)
                                            }

                                            override fun onWriteFailed(error: CharSequence?) {
                                                try {
                                                    pfd.close()
                                                } catch (_: Exception) {
                                                }
                                                written.completeExceptionally(
                                                    IOException("Print failed: ${error ?: "unknown error"}")
                                                )
                                            }

                                            override fun onWriteCancelled() {
                                                try {
                                                    pfd.close()
                                                } catch (_: Exception) {
                                                }
                                                written.completeExceptionally(
                                                    IOException("Print failed: cancelled")
                                                )
                                            }
                                        }
                                    )
                                } catch (e: Exception) {
                                    try {
                                        pfd.close()
                                    } catch (_: Exception) {
                                    }
                                    written.completeExceptionally(IOException("Print failed", e))
                                }
                            }
                        }

                        override fun onLayoutFailed(error: CharSequence?) {
                            written.completeExceptionally(
                                IOException("Print failed: ${error ?: "layout failed"}")
                            )
                        }

                        override fun onLayoutCancelled() {
                            written.completeExceptionally(IOException("Print failed: cancelled"))
                        }
                    },
                    null
                )
            }

            try {
                withTimeout(PRINT_TIMEOUT_MS) { written.await() }
            } catch (e: TimeoutCancellationException) {
                throw IOException("Print failed: timed out", e)
            }

            withContext(Dispatchers.IO) {
                if (!pdfFile.exists() || pdfFile.length() <= 0L) {
                    throw IOException("Print failed: empty PDF output")
                }
                val header = pdfFile.inputStream().use { input ->
                    val buf = ByteArray(5)
                    val read = input.read(buf)
                    if (read == 5) String(buf, Charsets.US_ASCII) else ""
                }
                if (header != "%PDF-") {
                    throw IOException("Print failed: invalid PDF output")
                }
            }

            withContext(Dispatchers.IO) {
                val out = try {
                    appContext.contentResolver.openOutputStream(outputUri)
                } catch (e: Exception) {
                    throw IOException("Could not save PDF", e)
                } ?: throw IOException("Could not save PDF")
                try {
                    out.use { os ->
                        pdfFile.inputStream().use { input ->
                            input.copyTo(os)
                        }
                    }
                } catch (e: IOException) {
                    throw IOException("Could not save PDF", e)
                }
            }
        } finally {
            val wv = webView
            if (wv != null) {
                withContext(NonCancellable + Dispatchers.Main) {
                    try {
                        wv.stopLoading()
                        wv.destroy()
                    } catch (_: Exception) {
                    }
                }
            }
            val tmp = tempPdf
            if (tmp != null) {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        tmp.delete()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}

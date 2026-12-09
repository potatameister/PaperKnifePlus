package com.paperknifeplus.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import android.net.Uri
import coil.ImageLoader
import coil.compose.LocalImageLoader
import coil.compose.rememberAsyncImagePainter
import com.paperknifeplus.app.R
import com.paperknifeplus.app.data.image.PdfPageFetcher
import com.paperknifeplus.app.data.image.PdfPageRequest

@Composable
fun LoadingStateView(accentColor: Color, showWarning: Boolean, text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            CircularProgressIndicator(color = accentColor)
            Spacer(Modifier.height(24.dp))
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            
            AnimatedVisibility(visible = showWarning, enter = fadeIn(), exit = fadeOut()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(16.dp))
                    Surface(color = accentColor.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Info, null, tint = accentColor, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.common_processing_may_take_moment), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accentColor, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProcessingStateView(
    accentColor: Color, 
    preview: Bitmap? = null,
    uri: Uri? = null,
    password: String? = null,
    text: String,
    current: Int,
    total: Int,
    showWarning: Boolean
) {
    val context = LocalContext.current
    // NITRO ENGINE: Use Shared Global Loader (MainActivity)
    val imageLoader = coil.compose.LocalImageLoader.current

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally, 
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp).fillMaxHeight()
        ) {
            Card(
                modifier = Modifier.size(160.dp, 226.dp), // A4 Aspect Ratio
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color.Gray.copy(0.1f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (uri != null) {
                        val request = remember(uri, password) { PdfPageRequest(uri, 0, password, 0.8f) }
                        Image(
                            painter = rememberAsyncImagePainter(request, imageLoader),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    } else if (preview != null) {
                        Image(bitmap = preview.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize().background(Color.Gray.copy(0.1f)), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = accentColor, modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
            
            Spacer(Modifier.height(48.dp))
            CircularProgressIndicator(color = accentColor, modifier = Modifier.size(40.dp), strokeWidth = 4.dp)
            Spacer(Modifier.height(24.dp))
            
            Text(text, fontSize = 16.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            
            if (total > 0) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.common_page_of, current, total), fontSize = 12.sp, color = Color.Gray, fontWeight = FontWeight.Bold)
            }

            AnimatedVisibility(visible = showWarning, enter = fadeIn(), exit = fadeOut()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(24.dp))
                    Surface(color = accentColor.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Info, null, tint = accentColor, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.common_complex_operation_keep_open), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accentColor, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

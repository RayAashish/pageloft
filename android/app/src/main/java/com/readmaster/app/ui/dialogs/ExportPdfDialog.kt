package com.readmaster.app.ui.dialogs

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.data.storage.PdfExportEngine
import com.readmaster.app.data.storage.PdfExportScope
import com.readmaster.app.ui.theme.LocalPageLoftPalette
import kotlinx.coroutines.launch

@Composable
fun ExportPdfDialog(
    document: DocumentEntity,
    currentPageIndex: Int,
    includeCurrentPageOption: Boolean,
    onDismiss: () -> Unit
) {
    val palette = LocalPageLoftPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strokeRenderer = remember { CanvasStrokeRenderer.create() }

    var selectedScope by remember {
        mutableStateOf(
            if (includeCurrentPageOption) PdfExportScope.CURRENT_PAGE else PdfExportScope.FULL_DOCUMENT
        )
    }
    var isExporting by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun runExport(saveToDownloads: Boolean, openShareSheet: Boolean) {
        if (isExporting) return
        isExporting = true
        errorMessage = null
        progressDone = 0
        progressTotal = 0
        scope.launch {
            try {
                val res = PdfExportEngine.exportAnnotatedPdf(
                    context = context,
                    document = document,
                    scope = selectedScope,
                    currentPageIndex = currentPageIndex,
                    saveToDownloads = saveToDownloads,
                    strokeRenderer = strokeRenderer,
                    onProgress = { done, total ->
                        progressDone = done
                        progressTotal = total
                    }
                )
                isExporting = false
                if (saveToDownloads) {
                    android.widget.Toast.makeText(
                        context,
                        "Saved to Downloads/PageLoft/${res.fileName} (${res.exportedPageCount} pages)",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                if (openShareSheet) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, res.shareUri)
                        putExtra(Intent.EXTRA_SUBJECT, res.fileName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share Annotated PDF"))
                }
                onDismiss()
            } catch (e: Exception) {
                isExporting = false
                errorMessage = e.localizedMessage ?: "Export failed."
            }
        }
    }

    Dialog(onDismissRequest = { if (!isExporting) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.cardSurface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Download & Share PDF",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = document.title,
                                fontSize = 11.5.sp,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = { if (!isExporting) onDismiss() }) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Includes all saved pen notes and highlighter markings:",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                val options = buildList {
                    if (includeCurrentPageOption) {
                        add(Triple(PdfExportScope.CURRENT_PAGE, "Current Page Only (Page ${currentPageIndex + 1})", "Instant single-page export with your notes"))
                    }
                    add(Triple(PdfExportScope.ANNOTATED_PAGES_ONLY, "Annotated Pages Only", "Exports only pages that have highlights or pen notes"))
                    add(Triple(PdfExportScope.FULL_DOCUMENT, "Entire Book (${document.pageCount} pages)", "Complete PDF with all notes baked into pages"))
                }

                options.forEach { (scopeOption, title, subtitle) ->
                    val active = selectedScope == scopeOption
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) palette.accentContainer else palette.subtleSurface)
                            .border(
                                1.2.dp,
                                if (active) palette.accent else palette.border,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable(enabled = !isExporting) { selectedScope = scopeOption }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) palette.onAccentContainer else palette.textPrimary
                            )
                            Text(
                                text = subtitle,
                                fontSize = 11.sp,
                                color = palette.textMuted
                            )
                        }
                    }
                }

                if (isExporting) {
                    Spacer(modifier = Modifier.height(12.dp))
                    if (progressTotal > 0) {
                        LinearProgressIndicator(
                            progress = { (progressDone.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            color = palette.accent,
                            trackColor = palette.progressTrack
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Rendering annotated page $progressDone of $progressTotal...",
                            fontSize = 11.5.sp,
                            color = palette.textSecondary
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            color = palette.accent,
                            trackColor = palette.progressTrack
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = errorMessage!!, fontSize = 12.sp, color = Color(0xFFEF4444))
                }

                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { runExport(saveToDownloads = true, openShareSheet = false) },
                        enabled = !isExporting,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { runExport(saveToDownloads = false, openShareSheet = true) },
                        enabled = !isExporting,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share PDF", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.database.DocumentEntity
import com.example.database.ExportHistoryEntity
import com.example.ui.theme.InkNavy
import com.example.ui.theme.PrecisionTeal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    uiState: MainUiState,
    documents: List<DocumentEntity>,
    exportHistory: List<ExportHistoryEntity>,
    onPickPdf: () -> Unit,
    onPickImages: () -> Unit,
    onOpenCamera: () -> Unit,
    onRunReferenceFixture: () -> Unit,
    onDownloadTesseract: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                HeroBannerCard(
                    tesseractStatus = uiState.tesseractStatus,
                    isDownloading = uiState.isDownloadingTessData,
                    onPickPdf = onPickPdf,
                    onPickImages = onPickImages,
                    onOpenCamera = onOpenCamera,
                    onRunReferenceFixture = onRunReferenceFixture,
                    onDownloadTesseract = onDownloadTesseract
                )
            }

            if (uiState.processing.isBusy) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = uiState.processing.message,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val progress = if (uiState.processing.totalPages > 0) {
                                uiState.processing.currentPage.toFloat() / uiState.processing.totalPages
                            } else 0f
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "OCR Documents (${documents.size})",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (documents.isEmpty()) {
                item {
                    EmptyDocumentCard(onRunReferenceFixture = onRunReferenceFixture)
                }
            } else {
                items(documents, key = { it.id }) { doc ->
                    DocumentItemCard(
                        doc = doc,
                        isSelected = doc.id == uiState.selectedDocumentId,
                        onOpen = { onOpenDocument(doc.id) },
                        onDelete = { onDeleteDocument(doc.id) }
                    )
                }
            }

            if (exportHistory.isNotEmpty()) {
                item {
                    Text(
                        text = "Recent RepliGo Exports",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                items(exportHistory.take(8), key = { it.id }) { entry ->
                    ExportHistoryCard(entry)
                }
            }
        }
    }
}

@Composable
private fun HeroBannerCard(
    tesseractStatus: String,
    isDownloading: Boolean,
    onPickPdf: () -> Unit,
    onPickImages: () -> Unit,
    onOpenCamera: () -> Unit,
    onRunReferenceFixture: () -> Unit,
    onDownloadTesseract: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        listOf(InkNavy, Color(0xFF134E4A))
                    )
                )
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column {
                    Text(
                        text = "RepliGo Reflow Engine",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF5EEAD4)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Vietnamese OCR PDF Studio",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Preserves full-page scans, Type0 Identity-H fonts, vector tables, diagrams & illustrations for mobile Reflow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onPickPdf,
                        colors = ButtonDefaults.buttonColors(containerColor = PrecisionTeal),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_pdf_button")
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = "Import Scanned PDF", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import PDF", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = onPickImages,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_images_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Select Scan Images", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Images", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenCamera,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("camera_scan_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = "Camera Scan", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Camera Scan", maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = onRunReferenceFixture,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("run_fixture_button")
                    ) {
                        Icon(Icons.Default.Science, contentDescription = "Run 5-Page Reference Fixture", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("5p Fixture", maxLines = 1)
                    }
                }

                AssistChip(
                    onClick = onDownloadTesseract,
                    enabled = !isDownloading,
                    leadingIcon = {
                        Icon(
                            Icons.Default.Download,
                            contentDescription = "Install Tesseract Vietnamese data",
                            tint = Color(0xFF5EEAD4),
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (isDownloading) "Downloading vie+eng..." else tesseractStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    },
                    modifier = Modifier.testTag("tesseract_status_chip")
                )
            }
        }
    }
}

@Composable
private fun EmptyDocumentCard(onRunReferenceFixture: () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = "No documents yet",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = "No OCR projects yet",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Import a scanned PDF, pick pages from Photos, or run the bundled 5-page medical Vietnamese fixture (PDF Scan.pdf).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onRunReferenceFixture,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("empty_run_fixture_button")
            ) {
                Text("Process 5-Page Reference PDF")
            }
        }
    }
}

@Composable
private fun DocumentItemCard(
    doc: DocumentEntity,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(doc.updatedAtMs))
    ElevatedCard(
        onClick = onOpen,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("document_card_${doc.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.PictureAsPdf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${doc.pageCount} pages  •  Conf ${(doc.averageConfidence * 100).toInt()}%  •  $dateStr",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_doc_${doc.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete document ${doc.title}",
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun ExportHistoryCard(entry: ExportHistoryEntity) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = entry.documentTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${entry.compatibilityScorePct}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${entry.exportMode} — ${entry.summaryNote}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

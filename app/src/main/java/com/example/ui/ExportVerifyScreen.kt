package com.example.ui

import android.content.Intent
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.core.PdfExportMode
import com.example.validation.PdfValidationSummary
import java.io.File

@Composable
fun ExportVerifyScreen(
    uiState: MainUiState,
    onSelectMode: (PdfExportMode) -> Unit,
    onExportAndValidate: () -> Unit,
    onSaveViaSaf: (String) -> Unit,
    onEnqueueBackgroundExport: () -> Unit,
    onValidateReferencePdf: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text("PDF Output Architecture", style = MaterialTheme.typography.titleLarge)
            }

            items(PdfExportMode.entries) { mode ->
                ElevatedCard(
                    onClick = { onSelectMode(mode) },
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = if (uiState.selectedMode == mode) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_mode_${mode.name}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = uiState.selectedMode == mode,
                            onClick = { onSelectMode(mode) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mode.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                mode.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (uiState.processing.isBusy) {
                item {
                    Card {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(uiState.processing.message, style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onExportAndValidate,
                        enabled = uiState.pages.isNotEmpty() && !uiState.processing.isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("build_verify_pdf_button")
                    ) {
                        Icon(Icons.Default.Build, contentDescription = "Build and Verify PDF", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Build & Verify")
                    }

                    FilledTonalButton(
                        onClick = onEnqueueBackgroundExport,
                        enabled = uiState.pages.isNotEmpty() && !uiState.processing.isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("background_export_button")
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = "Queue Background Export", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Background Job")
                    }
                }
            }

            if (uiState.lastExportedPdfPath != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val fileName = File(uiState.lastExportedPdfPath).name
                                onSaveViaSaf(fileName)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_saf_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = "Save PDF to Folder", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save to Folder")
                        }

                        OutlinedButton(
                            onClick = {
                                val file = File(uiState.lastExportedPdfPath)
                                if (file.exists()) {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file
                                    )
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share RepliGo OCR PDF"))
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("share_pdf_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Share PDF", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share PDF")
                        }
                    }
                }
            }

            uiState.lastValidation?.let { summary ->
                item {
                    ValidationReportCard(title = "Generated PDF Validation", summary = summary)
                }
            }

            item {
                OutlinedButton(
                    onClick = onValidateReferencePdf,
                    enabled = !uiState.processing.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("audit_reference_pdf_button")
                ) {
                    Icon(Icons.Default.Verified, contentDescription = "Audit Reference PDF", modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Audit Reference PDF Scan OCR RepliGo.pdf")
                }
            }

            uiState.referenceValidation?.let { refSummary ->
                item {
                    ValidationReportCard(title = "Reference Baseline (PDF Scan OCR RepliGo.pdf)", summary = refSummary)
                }
            }
        }
    }
}

@Composable
private fun ValidationReportCard(title: String, summary: PdfValidationSummary) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "${summary.passedCompatibilityScorePct}%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Text(
                text = "Pages: ${summary.pageCount}  •  Type0/Identity-H: ${summary.allPagesHaveType0IdentityH}  •  ToUnicode: ${summary.allPagesHaveToUnicode}",
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = "NFC: ${summary.allPagesNfcNormalized}  •  Zero U+FFFD: ${summary.zeroReplacementChars}  •  Width Reflow: ${summary.reflowRespondsToWidth}",
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = "Blocker Detection -> Text: ${summary.totalTextBlocksDetected}  •  Tables: ${summary.totalTableBlocksDetected}  •  Graphics: ${summary.totalGraphicBlocksDetected}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary
            )

            summary.pageReports.forEach { p ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "P${p.pageIndex + 1}: ${p.extractedCharCount} chars (${p.vietnameseDiacriticsCount} diac) | " +
                            "Tr=${p.textRenderModesFound} | Paths=${p.vectorStrokeCount} | Imgs=${p.imageXObjectCount} | " +
                            "Tables=${p.simulatedTableBlocks} | Reflow ${p.reflowLinesAtNarrowPhone}L/${p.reflowLinesAtWideTablet}L",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

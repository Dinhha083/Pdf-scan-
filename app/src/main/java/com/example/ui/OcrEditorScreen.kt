package com.example.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.OcrLineBox
import com.example.core.PageAnalysisResult
import com.example.ui.theme.AmberTable
import com.example.ui.theme.CobaltVector
import com.example.ui.theme.PrecisionTeal

@Composable
fun OcrEditorScreen(
    uiState: MainUiState,
    onSelectPage: (Int) -> Unit,
    onEditLine: (Int, String, String) -> Unit,
    onCycleRegionType: (Int, String) -> Unit,
    onMoveRegionOrder: (Int, String, Int) -> Unit,
    onRemoveTable: (Int, String) -> Unit,
    onRemoveFigure: (Int, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pages = uiState.pages
    val page = pages.getOrNull(uiState.selectedPageIndex)

    if (page == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Select or import a PDF from Documents to inspect OCR regions.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    var editingLine by remember { mutableStateOf<OcrLineBox?>(null) }
    var editingText by remember { mutableStateOf("") }
    var showBoxes by remember { mutableStateOf(true) }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Page selector strip
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(pages) { idx, _ ->
                        FilterChip(
                            selected = idx == uiState.selectedPageIndex,
                            onClick = { onSelectPage(idx) },
                            label = { Text("Page ${idx + 1}") },
                            modifier = Modifier.testTag("ocr_page_chip_$idx")
                        )
                    }
                    item {
                        FilterChip(
                            selected = showBoxes,
                            onClick = { showBoxes = !showBoxes },
                            label = { Text(if (showBoxes) "Boxes: ON" else "Boxes: OFF") },
                            modifier = Modifier.testTag("toggle_boxes_chip")
                        )
                    }
                }
            }

            // Scan + Bounding Box Visualizer
            item {
                ScanWithOverlaysCard(page = page, showBoxes = showBoxes)
            }

            // Detected Tables & Figures summary
            if (page.tables.isNotEmpty() || page.figures.isNotEmpty() || page.diagrams.isNotEmpty()) {
                item {
                    StructureChipsCard(
                        page = page,
                        onRemoveTable = { onRemoveTable(page.pageIndex, it) },
                        onRemoveFigure = { onRemoveFigure(page.pageIndex, it) }
                    )
                }
            }

            // Reading Order Region Editor
            item {
                Text(
                    text = "Reading Order & Regions (${page.regions.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            val sortedRegions = page.regions.sortedBy { it.readingOrder }
            items(sortedRegions, key = { it.id }) { region ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${region.readingOrder + 1} • ${region.type.name} (Col ${region.columnIndex + 1})",
                                style = MaterialTheme.typography.labelMedium,
                                color = PrecisionTeal
                            )
                            val previewLine = page.lines.firstOrNull { it.id in region.lineIds }?.text.orEmpty()
                            Text(
                                text = previewLine.ifEmpty { "${region.lineIds.size} lines" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1
                            )
                        }
                        AssistChip(
                            onClick = { onCycleRegionType(page.pageIndex, region.id) },
                            label = { Text("Type", style = MaterialTheme.typography.labelSmall) }
                        )
                        IconButton(onClick = { onMoveRegionOrder(page.pageIndex, region.id, -1) }) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move region earlier", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { onMoveRegionOrder(page.pageIndex, region.id, 1) }) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move region later", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            // Editable OCR lines
            item {
                Text(
                    text = "OCR Lines (${page.lines.size}) • Avg Confidence ${(page.averageConfidence * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            items(page.lines, key = { it.id }) { line ->
                Card(
                    onClick = {
                        editingLine = line
                        editingText = line.text
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ocr_line_${line.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (line.style.name.contains("BOLD")) FontWeight.Bold else FontWeight.Normal
                            )
                            val cellTag = if (line.tableCellRow != null) " • Cell[${line.tableCellRow},${line.tableCellCol}]" else ""
                            Text(
                                text = "${line.style.name} • Conf ${(line.confidence * 100).toInt()}%$cellTag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                editingLine = line
                                editingText = line.text
                            }
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit OCR line", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    val activeEdit = editingLine
    if (activeEdit != null) {
        AlertDialog(
            onDismissRequest = { editingLine = null },
            title = { Text("Correct OCR Text (NFC)") },
            text = {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = { editingText = it },
                    label = { Text("Line text") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ocr_edit_textfield")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onEditLine(page.pageIndex, activeEdit.id, editingText)
                        editingLine = null
                    },
                    modifier = Modifier.testTag("ocr_edit_save_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingLine = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ScanWithOverlaysCard(page: PageAnalysisResult, showBoxes: Boolean) {
    val bmp = remember(page.imagePath) {
        BitmapFactory.decodeFile(page.imagePath)?.asImageBitmap()
    }
    val aspect = (page.geometry.imageWidthPx.toFloat() / page.geometry.imageHeightPx.coerceAtLeast(1).toFloat())
        .coerceIn(0.5f, 1.4f)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Teal: Text  •  Amber: Table  •  Blue: Diagram/Fig", style = MaterialTheme.typography.labelSmall)
                Text("${page.geometry.imageWidthPx}×${page.geometry.imageHeightPx}", style = MaterialTheme.typography.labelSmall)
            }
            Spacer(modifier = Modifier.height(8.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .background(Color.White)
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Scanned Page ${page.pageIndex + 1}",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (showBoxes) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val sx = size.width / page.geometry.imageWidthPx.coerceAtLeast(1)
                        val sy = size.height / page.geometry.imageHeightPx.coerceAtLeast(1)
                        for (line in page.lines) {
                            drawRect(
                                color = PrecisionTeal.copy(alpha = 0.75f),
                                topLeft = Offset(line.boxPx.left * sx, line.boxPx.top * sy),
                                size = Size(line.boxPx.width * sx, line.boxPx.height * sy),
                                style = Stroke(width = 1.5f)
                            )
                        }
                        for (tbl in page.tables) {
                            drawRect(
                                color = AmberTable,
                                topLeft = Offset(tbl.boxPx.left * sx, tbl.boxPx.top * sy),
                                size = Size(tbl.boxPx.width * sx, tbl.boxPx.height * sy),
                                style = Stroke(width = 3.5f)
                            )
                        }
                        for (diag in page.diagrams) {
                            drawRect(
                                color = CobaltVector,
                                topLeft = Offset(diag.boxPx.left * sx, diag.boxPx.top * sy),
                                size = Size(diag.boxPx.width * sx, diag.boxPx.height * sy),
                                style = Stroke(width = 3.5f)
                            )
                        }
                        for (fig in page.figures) {
                            drawRect(
                                color = Color(0xFF9333EA),
                                topLeft = Offset(fig.boxPx.left * sx, fig.boxPx.top * sy),
                                size = Size(fig.boxPx.width * sx, fig.boxPx.height * sy),
                                style = Stroke(width = 3.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StructureChipsCard(
    page: PageAnalysisResult,
    onRemoveTable: (String) -> Unit,
    onRemoveFigure: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Structural Elements: ${page.tables.size} Tables • ${page.diagrams.size} Diagrams • ${page.figures.size} Figures",
                style = MaterialTheme.typography.titleMedium
            )
            page.tables.forEach { tbl ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Table ${tbl.id}: ${tbl.rowCount} rows × ${tbl.colCount} cols",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    IconButton(onClick = { onRemoveTable(tbl.id) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove table ${tbl.id}", modifier = Modifier.size(20.dp))
                    }
                }
            }
            page.figures.forEach { fig ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Figure ${fig.id} (${fig.boxPx.width.toInt()}×${fig.boxPx.height.toInt()}px)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    IconButton(onClick = { onRemoveFigure(fig.id) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove figure ${fig.id}", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

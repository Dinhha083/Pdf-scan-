package com.example.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.PageAnalysisResult
import com.example.repligo.RepliGoBlockerEngine
import com.example.repligo.RgBlockObj
import com.example.repligo.RgTextLineObj
import com.example.ui.theme.AmberTable
import com.example.ui.theme.CobaltVector
import com.example.ui.theme.NotoSerifFamily
import com.example.ui.theme.PrecisionTeal

@Composable
fun PdfPreviewScreen(
    uiState: MainUiState,
    onSelectPage: (Int) -> Unit,
    onUpdateReflowParams: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val pages = uiState.pages
    val page = pages.getOrNull(uiState.selectedPageIndex)

    if (page == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Import or run the 5-page fixture first to preview overlay alignment & RepliGo Reflow.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    var previewTab by remember { mutableStateOf(0) } // 0=Overlay Alignment, 1=RepliGo Reflow Sim
    var showBBoxes by remember { mutableStateOf(true) }
    var showVectorGrid by remember { mutableStateOf(true) }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(pages) { idx, _ ->
                        FilterChip(
                            selected = idx == uiState.selectedPageIndex,
                            onClick = { onSelectPage(idx) },
                            label = { Text("P${idx + 1}") }
                        )
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = previewTab == 0,
                        onClick = { previewTab = 0 },
                        label = { Text("Overlay & Drift Check") },
                        modifier = Modifier.testTag("tab_overlay_drift")
                    )
                    FilterChip(
                        selected = previewTab == 1,
                        onClick = { previewTab = 1 },
                        label = { Text("RepliGo Reflow Sim") },
                        modifier = Modifier.testTag("tab_repligo_reflow")
                    )
                }
            }

            if (previewTab == 0) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = showBBoxes,
                            onClick = { showBBoxes = !showBBoxes },
                            label = { Text("Text BBoxes") }
                        )
                        FilterChip(
                            selected = showVectorGrid,
                            onClick = { showVectorGrid = !showVectorGrid },
                            label = { Text("Vector Tables/Diagrams") }
                        )
                    }
                }
                item {
                    OverlayAlignmentCard(
                        page = page,
                        showBBoxes = showBBoxes,
                        showVectorGrid = showVectorGrid
                    )
                }
            } else {
                item {
                    ReflowControlsCard(
                        sim = uiState.reflowSimulation,
                        onUpdateReflowParams = onUpdateReflowParams
                    )
                }
                item {
                    SimulatedRepliGoPhoneViewport(
                        page = page,
                        sim = uiState.reflowSimulation
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayAlignmentCard(
    page: PageAnalysisResult,
    showBBoxes: Boolean,
    showVectorGrid: Boolean
) {
    val bmp = remember(page.imagePath) {
        BitmapFactory.decodeFile(page.imagePath)?.asImageBitmap()
    }
    val aspect = (page.geometry.imageWidthPx.toFloat() / page.geometry.imageHeightPx.coerceAtLeast(1).toFloat())
        .coerceIn(0.5f, 1.4f)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "PDF ${page.geometry.pdfWidthPts.toInt()}×${page.geometry.pdfHeightPts.toInt()} pt  •  DPI ${page.geometry.dpiX.toInt()}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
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
                        contentDescription = "Original Scan Overlay",
                        contentScale = ContentScale.FillBounds,
                        alpha = 0.45f,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val sx = size.width / page.geometry.imageWidthPx.coerceAtLeast(1)
                    val sy = size.height / page.geometry.imageHeightPx.coerceAtLeast(1)

                    if (showBBoxes) {
                        for (line in page.lines) {
                            drawRect(
                                color = PrecisionTeal.copy(alpha = 0.5f),
                                topLeft = Offset(line.boxPx.left * sx, line.boxPx.top * sy),
                                size = Size(line.boxPx.width * sx, line.boxPx.height * sy),
                                style = Stroke(width = 1.2f)
                            )
                            // Draw baseline
                            drawLine(
                                color = Color.Red.copy(alpha = 0.65f),
                                start = Offset(line.boxPx.left * sx, line.baselinePx * sy),
                                end = Offset(line.boxPx.right * sx, line.baselinePx * sy),
                                strokeWidth = 1f
                            )
                        }
                    }

                    if (showVectorGrid) {
                        for (tbl in page.tables) {
                            for (vec in tbl.horizontalLines + tbl.verticalLines) {
                                drawLine(
                                    color = AmberTable,
                                    start = Offset(vec.x1Px * sx, vec.y1Px * sy),
                                    end = Offset(vec.x2Px * sx, vec.y2Px * sy),
                                    strokeWidth = 2.5f
                                )
                            }
                        }
                        for (diag in page.diagrams) {
                            for (conn in diag.connectors) {
                                drawLine(
                                    color = CobaltVector,
                                    start = Offset(conn.x1Px * sx, conn.y1Px * sy),
                                    end = Offset(conn.x2Px * sx, conn.y2Px * sy),
                                    strokeWidth = 2.5f
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReflowControlsCard(
    sim: ReflowSimulationState,
    onUpdateReflowParams: (Float, Float) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Simulated Blocker Output: ${sim.textBlocksCount} Text  •  ${sim.tableBlocksCount} Tables  •  ${sim.graphicBlocksCount} Graphics",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text("Viewport Width: ${sim.viewportWidthDp.toInt()} dp", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = sim.viewportWidthDp,
                onValueChange = { onUpdateReflowParams(it, sim.fontScale) },
                valueRange = 280f..560f,
                modifier = Modifier.testTag("reflow_width_slider")
            )
            Text("Font Scale: ${(sim.fontScale * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = sim.fontScale,
                onValueChange = { onUpdateReflowParams(sim.viewportWidthDp, it) },
                valueRange = 0.75f..1.75f,
                modifier = Modifier.testTag("reflow_font_slider")
            )
        }
    }
}

@Composable
private fun SimulatedRepliGoPhoneViewport(
    page: PageAnalysisResult,
    sim: ReflowSimulationState
) {
    val bmp = remember(page.imagePath) {
        BitmapFactory.decodeFile(page.imagePath)
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            color = Color(0xFFFFFCF5),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
            modifier = Modifier
                .width(sim.viewportWidthDp.dp.coerceAtMost(560.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.large)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (block in sim.blocks) {
                    when (block.type) {
                        RgBlockObj.BLOCKTYPE_TEXT -> {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                for (rl in block.reflowLines) {
                                    Text(
                                        text = rl.text,
                                        fontFamily = NotoSerifFamily,
                                        fontWeight = if (rl.isBold) FontWeight.Bold else FontWeight.Normal,
                                        fontStyle = if (rl.isItalic) FontStyle.Italic else FontStyle.Normal,
                                        fontSize = ((rl.fontSize * 72f / RepliGoBlockerEngine.RESOLUTION) * 1.15f).coerceIn(11f, 28f).sp,
                                        color = Color(0xFF111827)
                                    )
                                }
                            }
                        }
                        RgBlockObj.BLOCKTYPE_TABLE -> {
                            Surface(
                                color = Color(0xFFFFFBEB),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, AmberTable)
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = "TABLE BLOCK (Type 3 — Scaled ${block.scaleNumerator}/${block.scaleDenominator})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AmberTable
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    block.tableLines.take(12).forEach { tl: RgTextLineObj ->
                                        Text(
                                            text = tl.asString(),
                                            fontFamily = NotoSerifFamily,
                                            fontSize = (11f * sim.fontScale).coerceIn(9f, 18f).sp,
                                            color = Color(0xFF1E293B)
                                        )
                                    }
                                    if (block.tableLines.size > 12) {
                                        Text(
                                            text = "... +${block.tableLines.size - 12} table lines",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                        RgBlockObj.BLOCKTYPE_GRAPHIC -> {
                            Surface(
                                color = Color(0xFFF1F5F9),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, CobaltVector.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = "GRAPHIC BLOCK (Type 2 — ${block.imageColls.firstOrNull()?.imageObjs?.firstOrNull()?.name ?: "Image"})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CobaltVector
                                    )
                                    val figImg = page.figures.firstOrNull {
                                        block.imageColls.firstOrNull()?.imageObjs?.firstOrNull()?.name == it.id
                                    }
                                    if (bmp != null && figImg != null) {
                                        val x = figImg.boxPx.left.toInt().coerceIn(0, bmp.width - 1)
                                        val y = figImg.boxPx.top.toInt().coerceIn(0, bmp.height - 1)
                                        val w = figImg.boxPx.width.toInt().coerceIn(1, bmp.width - x)
                                        val h = figImg.boxPx.height.toInt().coerceIn(1, bmp.height - y)
                                        val cropped = remember(figImg.id) {
                                            android.graphics.Bitmap.createBitmap(bmp, x, y, w, h).asImageBitmap()
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Image(
                                            bitmap = cropped,
                                            contentDescription = "Reflow figure ${figImg.id}",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(140.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

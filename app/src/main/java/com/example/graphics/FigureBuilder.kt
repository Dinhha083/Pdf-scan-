package com.example.graphics

import android.graphics.Bitmap
import com.example.core.DiagramStructure
import com.example.core.FigureRegion
import com.example.core.NormalizedRect
import com.example.core.OcrLineBox
import com.example.core.TableStructure
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts independent graphic/illustration regions (e.g. Page 1 X-ray, Page 2 CT panels in table column)
 * while avoiding duplicates with text blocks or full-page scan background.
 */
class FigureBuilder {

    fun buildFigures(
        darkRegions: List<NormalizedRect>,
        ocrLines: List<OcrLineBox>,
        tables: List<TableStructure>,
        diagrams: List<DiagramStructure>,
        pageWidthPx: Int,
        pageHeightPx: Int,
        pageIndex: Int
    ): List<FigureRegion> {
        val figures = mutableListOf<FigureRegion>()
        var seq = 0

        for (raw in darkRegions) {
            // Skip top-left header logo band (top < 6% page height and small)
            if (raw.bottom < pageHeightPx * 0.08f && raw.width < pageWidthPx * 0.35f) continue
            // Skip full-page coverage
            if (raw.width > pageWidthPx * 0.9f && raw.height > pageHeightPx * 0.85f) continue
            // Skip if mostly covered by OCR text lines
            val textOverlapArea = ocrLines.sumOf { raw.intersectionArea(it.boxPx).toDouble() }.toFloat()
            val regionArea = (raw.width * raw.height).coerceAtLeast(1f)
            if (textOverlapArea / regionArea > 0.35f) continue

            // Check if inside a table (e.g. Page 2 CT images in rightmost column)
            val parentTable = tables.firstOrNull { it.boxPx.overlaps(raw, pad = -8f) }
            // Skip only if inside a text-bearing diagram box rather than a raster illustration
            val insideTextDiagramBox = diagrams.any { d ->
                d.boxes.any { b ->
                    b.lines.isNotEmpty() && raw.intersectionArea(b.boxPx) / regionArea > 0.45f
                }
            }
            if (insideTextDiagramBox && parentTable == null) continue

            // Expand slightly (+6px padding) clamped to page bounds
            val padded = NormalizedRect(
                left = max(0f, raw.left - 6f),
                top = max(0f, raw.top - 6f),
                right = min(pageWidthPx.toFloat(), raw.right + 6f),
                bottom = min(pageHeightPx.toFloat(), raw.bottom + 6f)
            )

            // Find caption below ("Hình ..." or "Biểu đồ ...")
            val captionIds = ocrLines.filter { line ->
                line.boxPx.top >= padded.bottom - 4f &&
                    line.boxPx.top <= padded.bottom + 90f &&
                    (line.text.trim().startsWith("Hình ") || line.text.trim().startsWith("Biểu đồ "))
            }.map { it.id }

            figures.add(
                FigureRegion(
                    id = "fig_p${pageIndex}_${seq++}",
                    boxPx = padded,
                    captionLineIds = captionIds,
                    insideTableId = parentTable?.id
                )
            )
        }
        return figures
    }

    fun cropFigureBitmap(sourceBitmap: Bitmap, boxPx: NormalizedRect): Bitmap? {
        val x = boxPx.left.toInt().coerceIn(0, sourceBitmap.width - 1)
        val y = boxPx.top.toInt().coerceIn(0, sourceBitmap.height - 1)
        val w = boxPx.width.toInt().coerceIn(1, sourceBitmap.width - x)
        val h = boxPx.height.toInt().coerceIn(1, sourceBitmap.height - y)
        if (w < 24 || h < 24) return null
        return Bitmap.createBitmap(sourceBitmap, x, y, w, h)
    }
}

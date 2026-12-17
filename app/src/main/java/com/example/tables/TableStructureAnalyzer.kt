package com.example.tables

import com.example.core.NormalizedRect
import com.example.core.OcrLineBox
import com.example.core.TableCell
import com.example.core.TableStructure
import com.example.core.VectorLine
import kotlin.math.abs

/**
 * Analyzes horizontal and vertical vector lines + OCR line positions to detect genuine grid tables
 * (Pages 2, 3, 5) while distinguishing separated flowchart/diagram boxes (Page 4 ACO diagram).
 */
class TableStructureAnalyzer {

    fun analyzeTables(
        horizontalLines: List<VectorLine>,
        verticalLines: List<VectorLine>,
        ocrLines: List<OcrLineBox>,
        pageWidthPx: Int,
        pageHeightPx: Int,
        pageIndex: Int
    ): TableAnalysisOutput {
        val allSegments = (horizontalLines + verticalLines).toMutableList()
        if (allSegments.isEmpty()) {
            return TableAnalysisOutput(emptyList(), horizontalLines, verticalLines)
        }

        // Connected-component clustering with 22px tolerance (~10pt)
        val visited = BooleanArray(allSegments.size)
        val components = mutableListOf<List<VectorLine>>()
        for (i in allSegments.indices) {
            if (visited[i]) continue
            val comp = mutableListOf<VectorLine>()
            val queue = ArrayDeque<Int>()
            visited[i] = true
            queue.add(i)
            while (queue.isNotEmpty()) {
                val curIdx = queue.removeFirst()
                val cur = allSegments[curIdx]
                comp.add(cur)
                for (j in allSegments.indices) {
                    if (!visited[j] && segmentsNear(cur, allSegments[j], 22f)) {
                        visited[j] = true
                        queue.add(j)
                    }
                }
            }
            components.add(comp)
        }

        val tables = mutableListOf<TableStructure>()
        val usedLines = mutableSetOf<VectorLine>()
        var tableSeq = 0

        for (comp in components) {
            val hSegs = comp.filter { it.isHorizontal }
            val vSegs = comp.filter { !it.isHorizontal }
            if (hSegs.size < 2 || vSegs.size < 2 || (hSegs.size + vSegs.size) <= 5) continue

            val minX = comp.minOf { minOf(it.x1Px, it.x2Px) }
            val maxX = comp.maxOf { maxOf(it.x1Px, it.x2Px) }
            val minY = comp.minOf { minOf(it.y1Px, it.y2Px) }
            val maxY = comp.maxOf { maxOf(it.y1Px, it.y2Px) }
            val width = maxX - minX
            val height = maxY - minY
            if (width < pageWidthPx * 0.25f || height < pageHeightPx * 0.08f) continue

            // Distinguish grid table vs flowchart diagram:
            // In a table, at least 2 horizontal lines span >= 65% of cluster width AND at least 2 vertical lines span >= 65% of cluster height.
            val longHorizCount = hSegs.count { abs(it.x2Px - it.x1Px) >= width * 0.65f }
            val longVertCount = vSegs.count { abs(it.y2Px - it.y1Px) >= height * 0.65f }
            if (longHorizCount < 2 || longVertCount < 2) {
                // Likely a flowchart/diagram (e.g. Page 4 ACO) rather than a grid table!
                continue
            }

            val rowYs = clusterCoordinates(hSegs.map { (it.y1Px + it.y2Px) / 2f }, 14f, minY, maxY)
            val colXs = clusterCoordinates(vSegs.map { (it.x1Px + it.x2Px) / 2f }, 14f, minX, maxX)
            if (rowYs.size < 2 || colXs.size < 2) continue

            val tableBox = NormalizedRect(minX, minY, maxX, maxY)
            val insideLines = ocrLines.filter { line ->
                line.boxPx.centerX in (minX - 10f)..(maxX + 10f) &&
                    line.boxPx.centerY in (minY - 8f)..(maxY + 8f)
            }

            val cells = mutableListOf<TableCell>()
            for (r in 0 until rowYs.size - 1) {
                for (c in 0 until colXs.size - 1) {
                    val cellRect = NormalizedRect(colXs[c], rowYs[r], colXs[c + 1], rowYs[r + 1])
                    val cellLines = insideLines
                        .filter { l ->
                            l.boxPx.centerX >= cellRect.left - 4f && l.boxPx.centerX <= cellRect.right + 4f &&
                                l.boxPx.centerY >= cellRect.top - 4f && l.boxPx.centerY <= cellRect.bottom + 4f
                        }
                        .map { it.copy(tableCellRow = r, tableCellCol = c) }
                    cells.add(
                        TableCell(
                            row = r,
                            col = c,
                            boxPx = cellRect,
                            lines = cellLines
                        )
                    )
                }
            }

            tables.add(
                TableStructure(
                    id = "table_p${pageIndex}_${tableSeq++}",
                    boxPx = tableBox,
                    rowCount = rowYs.size - 1,
                    colCount = colXs.size - 1,
                    horizontalLines = hSegs,
                    verticalLines = vSegs,
                    cells = cells
                )
            )
            usedLines.addAll(comp)
        }

        val remainingH = horizontalLines.filterNot { it in usedLines }
        val remainingV = verticalLines.filterNot { it in usedLines }
        return TableAnalysisOutput(tables, remainingH, remainingV)
    }

    private fun segmentsNear(a: VectorLine, b: VectorLine, tol: Float): Boolean {
        val aMinX = minOf(a.x1Px, a.x2Px) - tol
        val aMaxX = maxOf(a.x1Px, a.x2Px) + tol
        val aMinY = minOf(a.y1Px, a.y2Px) - tol
        val aMaxY = maxOf(a.y1Px, a.y2Px) + tol
        val bMinX = minOf(b.x1Px, b.x2Px)
        val bMaxX = maxOf(b.x1Px, b.x2Px)
        val bMinY = minOf(b.y1Px, b.y2Px)
        val bMaxY = maxOf(b.y1Px, b.y2Px)
        return aMinX <= bMaxX && aMaxX >= bMinX && aMinY <= bMaxY && aMaxY >= bMinY
    }

    private fun clusterCoordinates(coords: List<Float>, tol: Float, minBound: Float, maxBound: Float): List<Float> {
        val sorted = (coords + listOf(minBound, maxBound)).sorted()
        val result = mutableListOf<Float>()
        for (v in sorted) {
            if (result.isEmpty() || abs(v - result.last()) > tol) {
                result.add(v)
            } else {
                result[result.lastIndex] = (result.last() + v) / 2f
            }
        }
        return result
    }
}

data class TableAnalysisOutput(
    val tables: List<TableStructure>,
    val remainingHorizontalLines: List<VectorLine>,
    val remainingVerticalLines: List<VectorLine>
)

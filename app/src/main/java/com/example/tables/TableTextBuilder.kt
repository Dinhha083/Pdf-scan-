package com.example.tables

import com.example.core.OcrLineBox
import com.example.core.TableStructure

/**
 * Ensures OCR text lines inside table cells stay strictly bounded to their cell boxes,
 * emitted row-by-row and column-by-column without merging words across adjacent cells.
 */
class TableTextBuilder {

    fun extractOrderedCellLines(table: TableStructure): List<OcrLineBox> {
        val ordered = mutableListOf<OcrLineBox>()
        val sortedCells = table.cells.sortedWith(compareBy({ it.row }, { it.col }))
        for (cell in sortedCells) {
            val cellLines = cell.lines.sortedBy { it.boxPx.top }
            for (line in cellLines) {
                // Clamp line horizontal bounds strictly inside cell padding so RepliGo never merges across columns
                val clampedLeft = maxOf(line.boxPx.left, cell.boxPx.left + 2f)
                val clampedRight = minOf(line.boxPx.right, cell.boxPx.right - 2f).coerceAtLeast(clampedLeft + 2f)
                ordered.add(
                    line.copy(
                        boxPx = line.boxPx.copy(left = clampedLeft, right = clampedRight),
                        regionId = table.id,
                        tableCellRow = cell.row,
                        tableCellCol = cell.col
                    )
                )
            }
        }
        return ordered
    }
}

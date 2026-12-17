package com.example.tables

import com.example.core.TableStructure
import com.example.core.VectorLine

/**
 * Generates geometrically connected horizontal & vertical PDF vector paths for each table
 * so RepliGo's `Blocker.findTables()` recognizes the grid as a dedicated `BLOCKTYPETABLE (3)`.
 */
class TableVectorBuilder {

    fun buildConnectedGridVectors(table: TableStructure): List<VectorLine> {
        val vectors = mutableListOf<VectorLine>()
        val box = table.boxPx

        // Ensure outer border + all detected internal horizontal & vertical dividers snap cleanly within 2px
        val hLines = table.horizontalLines.map { line ->
            val y = ((line.y1Px + line.y2Px) / 2f).coerceIn(box.top, box.bottom)
            val x1 = if (kotlin.math.abs(line.x1Px - box.left) < 18f) box.left else line.x1Px
            val x2 = if (kotlin.math.abs(line.x2Px - box.right) < 18f) box.right else line.x2Px
            line.copy(x1Px = x1, y1Px = y, x2Px = x2, y2Px = y, isHorizontal = true)
        }.toMutableList()

        val vLines = table.verticalLines.map { line ->
            val x = ((line.x1Px + line.x2Px) / 2f).coerceIn(box.left, box.right)
            val y1 = if (kotlin.math.abs(line.y1Px - box.top) < 18f) box.top else line.y1Px
            val y2 = if (kotlin.math.abs(line.y2Px - box.bottom) < 18f) box.bottom else line.y2Px
            line.copy(x1Px = x, y1Px = y1, x2Px = x, y2Px = y2, isHorizontal = false)
        }.toMutableList()

        // Guarantee top, bottom, left, right outer frame lines exist so path boundary is closed
        if (hLines.none { kotlin.math.abs(it.y1Px - box.top) < 12f }) {
            hLines.add(VectorLine(box.left, box.top, box.right, box.top, 1.5f, isHorizontal = true))
        }
        if (hLines.none { kotlin.math.abs(it.y1Px - box.bottom) < 12f }) {
            hLines.add(VectorLine(box.left, box.bottom, box.right, box.bottom, 1.5f, isHorizontal = true))
        }
        if (vLines.none { kotlin.math.abs(it.x1Px - box.left) < 12f }) {
            vLines.add(VectorLine(box.left, box.top, box.left, box.bottom, 1.5f, isHorizontal = false))
        }
        if (vLines.none { kotlin.math.abs(it.x1Px - box.right) < 12f }) {
            vLines.add(VectorLine(box.right, box.top, box.right, box.bottom, 1.5f, isHorizontal = false))
        }

        vectors.addAll(vLines)
        vectors.addAll(hLines)
        return vectors
    }
}

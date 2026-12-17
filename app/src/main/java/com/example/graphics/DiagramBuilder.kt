package com.example.graphics

import com.example.core.DiagramBox
import com.example.core.DiagramStructure
import com.example.core.NormalizedRect
import com.example.core.OcrLineBox
import com.example.core.VectorLine
import kotlin.math.abs

/**
 * Detects flowcharts and schematic diagrams (e.g. Page 4 ACO diagnostic diagram)
 * from vector lines not belonging to tables, preserving boxes, connectors, and arrowheads.
 */
class DiagramBuilder {

    fun buildDiagrams(
        remainingHorizontalLines: List<VectorLine>,
        remainingVerticalLines: List<VectorLine>,
        ocrLines: List<OcrLineBox>,
        pageWidthPx: Int,
        pageHeightPx: Int,
        pageIndex: Int
    ): DiagramAnalysisOutput {
        val segs = remainingHorizontalLines + remainingVerticalLines
        if (segs.size < 4) {
            return DiagramAnalysisOutput(emptyList(), segs)
        }

        // Group diagram segments within 75px vertical / 60px horizontal proximity
        val visited = BooleanArray(segs.size)
        val clusters = mutableListOf<List<VectorLine>>()
        for (i in segs.indices) {
            if (visited[i]) continue
            val cluster = mutableListOf<VectorLine>()
            val queue = ArrayDeque<Int>()
            visited[i] = true
            queue.add(i)
            while (queue.isNotEmpty()) {
                val cur = segs[queue.removeFirst()]
                cluster.add(cur)
                for (j in segs.indices) {
                    if (!visited[j] && isNearDiagram(cur, segs[j], 65f, 80f)) {
                        visited[j] = true
                        queue.add(j)
                    }
                }
            }
            if (cluster.size >= 4) {
                clusters.add(cluster)
            }
        }

        val diagrams = mutableListOf<DiagramStructure>()
        val usedSegs = mutableSetOf<VectorLine>()
        var seq = 0

        for (cluster in clusters) {
            val minX = cluster.minOf { minOf(it.x1Px, it.x2Px) }
            val maxX = cluster.maxOf { maxOf(it.x1Px, it.x2Px) }
            val minY = cluster.minOf { minOf(it.y1Px, it.y2Px) }
            val maxY = cluster.maxOf { maxOf(it.y1Px, it.y2Px) }
            val w = maxX - minX
            val h = maxY - minY
            if (w < pageWidthPx * 0.18f || h < pageHeightPx * 0.08f) continue

            // Identify rectangular boxes inside cluster vs standalone connectors
            val hSegs = cluster.filter { it.isHorizontal }
            val vSegs = cluster.filter { !it.isHorizontal }
            val boxes = mutableListOf<DiagramBox>()
            val boxSegs = mutableSetOf<VectorLine>()
            var bSeq = 0

            for (vLeft in vSegs) {
                for (vRight in vSegs) {
                    if (vRight.x1Px <= vLeft.x1Px + 24f) continue
                    if (abs(vLeft.y1Px - vRight.y1Px) <= 18f && abs(vLeft.y2Px - vRight.y2Px) <= 18f) {
                        val topY = (vLeft.y1Px + vRight.y1Px) / 2f
                        val botY = (vLeft.y2Px + vRight.y2Px) / 2f
                        val hasTop = hSegs.any { abs(it.y1Px - topY) <= 16f && it.x1Px <= vLeft.x1Px + 18f && it.x2Px >= vRight.x1Px - 18f }
                        val hasBot = hSegs.any { abs(it.y1Px - botY) <= 16f && it.x1Px <= vLeft.x1Px + 18f && it.x2Px >= vRight.x1Px - 18f }
                        if (hasTop && hasBot) {
                            val rect = NormalizedRect(vLeft.x1Px, topY, vRight.x1Px, botY)
                            val insideLines = ocrLines.filter {
                                it.boxPx.centerX in rect.left..rect.right &&
                                    it.boxPx.centerY in rect.top..rect.bottom
                            }
                            boxes.add(DiagramBox("diag_box_${seq}_${bSeq++}", rect, insideLines))
                            boxSegs.add(vLeft)
                            boxSegs.add(vRight)
                        }
                    }
                }
            }

            val connectors = cluster.map { seg ->
                if (!seg.isHorizontal && seg !in boxSegs) seg.copy(hasArrowEnd = true) else seg
            }

            diagrams.add(
                DiagramStructure(
                    id = "diagram_p${pageIndex}_${seq++}",
                    boxPx = NormalizedRect(minX, minY, maxX, maxY),
                    boxes = boxes,
                    connectors = connectors
                )
            )
            usedSegs.addAll(cluster)
        }

        val decorative = segs.filterNot { it in usedSegs }
        return DiagramAnalysisOutput(diagrams, decorative)
    }

    private fun isNearDiagram(a: VectorLine, b: VectorLine, tolX: Float, tolY: Float): Boolean {
        val aMinX = minOf(a.x1Px, a.x2Px) - tolX
        val aMaxX = maxOf(a.x1Px, a.x2Px) + tolX
        val aMinY = minOf(a.y1Px, a.y2Px) - tolY
        val aMaxY = maxOf(a.y1Px, a.y2Px) + tolY
        return aMinX <= maxOf(b.x1Px, b.x2Px) && aMaxX >= minOf(b.x1Px, b.x2Px) &&
            aMinY <= maxOf(b.y1Px, b.y2Px) && aMaxY >= minOf(b.y1Px, b.y2Px)
    }
}

data class DiagramAnalysisOutput(
    val diagrams: List<DiagramStructure>,
    val decorativeLines: List<VectorLine>
)

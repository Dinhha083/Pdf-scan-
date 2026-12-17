package com.example.layout

import com.example.core.OcrLineBox

data class ColumnSplitResult(
    val columnCount: Int,
    val gutterXs: List<Float>,
    val lineColumnAssignments: Map<String, Int>
)

/**
 * Detects 1, 2, or 3 column layouts using horizontal X-occupancy projection
 * across body text lines (excluding page headers/footers and tables).
 */
class ColumnDetector {

    fun detectColumns(
        bodyLines: List<OcrLineBox>,
        pageWidthPx: Int
    ): ColumnSplitResult {
        if (bodyLines.size < 4 || pageWidthPx <= 0) {
            return ColumnSplitResult(1, emptyList(), bodyLines.associate { it.id to 0 })
        }

        // Only evaluate lines that are narrower than 52% of page width as column candidates
        val narrowLines = bodyLines.filter { it.boxPx.width < pageWidthPx * 0.52f }
        if (narrowLines.size < 4) {
            return ColumnSplitResult(1, emptyList(), bodyLines.associate { it.id to 0 })
        }

        val bins = 100
        val binWidth = pageWidthPx.toFloat() / bins
        val occupancy = IntArray(bins)
        for (line in narrowLines) {
            val s = (line.boxPx.left / binWidth).toInt().coerceIn(0, bins - 1)
            val e = (line.boxPx.right / binWidth).toInt().coerceIn(0, bins - 1)
            for (b in s..e) occupancy[b]++
        }

        // Look for clear whitespace gutters in middle bands (25%..75%) where both sides have text
        val gutters = mutableListOf<Float>()
        var inGap = false
        var gapStart = 0
        for (b in 22..78) {
            if (occupancy[b] == 0) {
                if (!inGap) {
                    inGap = true
                    gapStart = b
                }
            } else if (inGap) {
                val gapLen = b - gapStart
                if (gapLen >= 3) {
                    val leftHasText = narrowLines.count { it.boxPx.right <= gapStart * binWidth + 10f } >= 2
                    val rightHasText = narrowLines.count { it.boxPx.left >= b * binWidth - 10f } >= 2
                    if (leftHasText && rightHasText) {
                        gutters.add(((gapStart + b) / 2f) * binWidth)
                    }
                }
                inGap = false
            }
        }

        val finalGutters = gutters.take(2)
        val colCount = finalGutters.size + 1
        val assignments = bodyLines.associate { line ->
            val cx = line.boxPx.centerX
            val colIdx = when {
                finalGutters.isEmpty() -> 0
                line.boxPx.width >= pageWidthPx * 0.62f -> 0
                else -> finalGutters.count { cx > it }
            }
            line.id to colIdx
        }
        return ColumnSplitResult(colCount, finalGutters, assignments)
    }
}

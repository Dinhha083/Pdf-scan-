package com.example.layout

import com.example.core.LayoutRegion
import com.example.core.LayoutRegionType
import com.example.core.OcrLineBox
import com.example.core.TextStyleKind
import kotlin.math.abs

/**
 * Groups OCR text lines into semantic blocks (Header, Footer, Title, Caption, ListItem, Paragraph, Footnote)
 * honoring RepliGo's `Blocker.findParagraphs()` rules so paragraphs reflow cleanly without merging titles,
 * captions, or bullet items.
 */
class ParagraphBuilder {

    fun buildTextRegions(
        lines: List<OcrLineBox>,
        columnAssignments: Map<String, Int>,
        pageWidthPx: Int,
        pageHeightPx: Int,
        pageIndex: Int
    ): List<LayoutRegion> {
        if (lines.isEmpty()) return emptyList()

        val sortedSizes = lines.map { it.fontSizePx }.sorted()
        val medianFontPx = sortedSizes[sortedSizes.size / 2]

        // Compute median inter-line spacing across consecutive lines
        val sortedByColY = lines.sortedWith(
            compareBy({ columnAssignments[it.id] ?: 0 }, { it.boxPx.top }, { it.boxPx.left })
        )
        val verticalGaps = mutableListOf<Float>()
        for (i in 1 until sortedByColY.size) {
            val prev = sortedByColY[i - 1]
            val cur = sortedByColY[i]
            if ((columnAssignments[prev.id] ?: 0) == (columnAssignments[cur.id] ?: 0)) {
                val dy = cur.boxPx.top - prev.boxPx.top
                if (dy in (medianFontPx * 0.7f)..(medianFontPx * 2.5f)) {
                    verticalGaps.add(dy)
                }
            }
        }
        verticalGaps.sort()
        val medianLineStep = if (verticalGaps.isNotEmpty()) verticalGaps[verticalGaps.size / 2] else medianFontPx * 1.45f

        val regions = mutableListOf<LayoutRegion>()
        var currentGroup = mutableListOf<OcrLineBox>()
        var currentType = LayoutRegionType.PARAGRAPH
        var regSeq = 0

        fun flushGroup() {
            if (currentGroup.isEmpty()) return
            var unionBox = currentGroup[0].boxPx
            for (k in 1 until currentGroup.size) unionBox = unionBox.union(currentGroup[k].boxPx)
            val col = columnAssignments[currentGroup[0].id] ?: 0
            regions.add(
                LayoutRegion(
                    id = "reg_p${pageIndex}_${regSeq++}",
                    type = currentType,
                    boxPx = unionBox,
                    columnIndex = col,
                    lineIds = currentGroup.map { it.id }
                )
            )
            currentGroup = mutableListOf()
        }

        val maxContentWidth = (lines.maxOfOrNull { it.boxPx.right } ?: pageWidthPx.toFloat()) -
            (lines.minOfOrNull { it.boxPx.left } ?: 0f)

        for (line in sortedByColY) {
            val lineType = classifySingleLine(line, medianFontPx, pageHeightPx)
            if (currentGroup.isEmpty()) {
                currentGroup.add(line)
                currentType = lineType
                continue
            }

            val prev = currentGroup.last()
            val prevCol = columnAssignments[prev.id] ?: 0
            val curCol = columnAssignments[line.id] ?: 0
            val dy = line.boxPx.top - prev.boxPx.top

            val breakParagraph = when {
                prevCol != curCol -> true
                lineType != currentType -> true
                lineType == LayoutRegionType.HEADER || lineType == LayoutRegionType.FOOTER -> true
                lineType == LayoutRegionType.TITLE -> abs(dy) > medianLineStep * 1.5f
                line.isBulleted -> true
                dy > medianLineStep * 1.28f || dy < 0f -> true
                // Previous line ended noticeably short (< 72% of max column width)
                prev.boxPx.width < maxContentWidth * 0.68f &&
                    (line.boxPx.left - prev.boxPx.left) > -15f &&
                    currentGroup.size >= 1 &&
                    !prev.text.endsWith(",") -> true
                // First-line paragraph indent
                (line.boxPx.left - prev.boxPx.left) > medianFontPx * 1.25f -> true
                else -> false
            }

            if (breakParagraph) {
                flushGroup()
                currentGroup.add(line)
                currentType = lineType
            } else {
                currentGroup.add(line)
            }
        }
        flushGroup()
        return regions
    }

    private fun classifySingleLine(
        line: OcrLineBox,
        medianFontPx: Float,
        pageHeightPx: Int
    ): LayoutRegionType {
        val t = line.text.trim()
        return when {
            line.boxPx.top < pageHeightPx * 0.068f -> LayoutRegionType.HEADER
            line.boxPx.bottom > pageHeightPx * 0.92f && t.length <= 45 -> LayoutRegionType.FOOTER
            t.startsWith("Hình ") || t.startsWith("Biểu đồ ") || t.startsWith("Bảng ") -> LayoutRegionType.CAPTION
            line.isBulleted -> LayoutRegionType.LIST_ITEM
            line.style == TextStyleKind.SERIF_BOLD || line.style == TextStyleKind.SANS_BOLD ||
                line.fontSizePx >= medianFontPx * 1.15f -> LayoutRegionType.TITLE
            t.startsWith("Lưu ý:") || t.startsWith("Ghi chú:") -> LayoutRegionType.FOOTNOTE
            else -> LayoutRegionType.PARAGRAPH
        }
    }
}

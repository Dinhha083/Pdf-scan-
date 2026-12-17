package com.example.readingorder

import com.example.core.DiagramStructure
import com.example.core.FigureRegion
import com.example.core.LayoutRegion
import com.example.core.LayoutRegionType
import com.example.core.TableStructure

sealed interface OrderedPageElement {
    val readingOrder: Int
    val topPx: Float

    data class TextBlock(val region: LayoutRegion) : OrderedPageElement {
        override val readingOrder: Int get() = region.readingOrder
        override val topPx: Float get() = region.boxPx.top
    }

    data class TableBlock(val table: TableStructure) : OrderedPageElement {
        override val readingOrder: Int get() = table.readingOrder
        override val topPx: Float get() = table.boxPx.top
    }

    data class DiagramBlock(val diagram: DiagramStructure) : OrderedPageElement {
        override val readingOrder: Int get() = diagram.readingOrder
        override val topPx: Float get() = diagram.boxPx.top
    }

    data class FigureBlock(val figure: FigureRegion) : OrderedPageElement {
        override val readingOrder: Int get() = figure.readingOrder
        override val topPx: Float get() = figure.boxPx.top
    }
}

/**
 * Assigns natural reading order across mixed single-column, multi-column, table, diagram,
 * and figure regions without naively sorting all boxes by Y then X across columns.
 */
class ReadingOrderAnalyzer {

    fun assignReadingOrder(
        textRegions: List<LayoutRegion>,
        tables: List<TableStructure>,
        diagrams: List<DiagramStructure>,
        figures: List<FigureRegion>
    ): OrderedLayoutBundle {
        val headers = textRegions.filter { it.type == LayoutRegionType.HEADER }.sortedBy { it.boxPx.top }
        val footers = textRegions.filter { it.type == LayoutRegionType.FOOTER }.sortedBy { it.boxPx.top }
        val bodyText = textRegions.filter { it.type != LayoutRegionType.HEADER && it.type != LayoutRegionType.FOOTER }

        // Separate standalone figures (outside tables)
        val standaloneFigures = figures.filter { it.insideTableId == null }

        // Build vertical zones split by full-width blocks (tables, diagrams, wide titles)
        val allBodyItems = mutableListOf<BodySortItem>()
        bodyText.forEach { allBodyItems.add(BodySortItem(it.boxPx.top, it.boxPx.left, it.columnIndex, it)) }
        tables.forEach { allBodyItems.add(BodySortItem(it.boxPx.top, it.boxPx.left, -1, it)) }
        diagrams.forEach { allBodyItems.add(BodySortItem(it.boxPx.top, it.boxPx.left, -1, it)) }
        standaloneFigures.forEach { allBodyItems.add(BodySortItem(it.boxPx.top, it.boxPx.left, -1, it)) }

        // Group items into column-consistent bands: full-width items act as band dividers
        allBodyItems.sortWith(compareBy({ it.topPx }, { it.colIdx }, { it.leftPx }))

        val orderedTextRegions = mutableListOf<LayoutRegion>()
        val orderedTables = mutableListOf<TableStructure>()
        val orderedDiagrams = mutableListOf<DiagramStructure>()
        val orderedFigures = mutableListOf<FigureRegion>()

        var orderIdx = 0
        for (h in headers) {
            orderedTextRegions.add(h.copy(readingOrder = orderIdx++))
        }

        // Within contiguous multi-column text runs, read column 0 top-to-bottom, then column 1, etc.
        var cursor = 0
        while (cursor < allBodyItems.size) {
            val item = allBodyItems[cursor]
            if (item.colIdx < 0) {
                when (val payload = item.payload) {
                    is TableStructure -> orderedTables.add(payload.copy(readingOrder = orderIdx++))
                    is DiagramStructure -> orderedDiagrams.add(payload.copy(readingOrder = orderIdx++))
                    is FigureRegion -> orderedFigures.add(payload.copy(readingOrder = orderIdx++))
                }
                cursor++
            } else {
                val batch = mutableListOf<LayoutRegion>()
                while (cursor < allBodyItems.size && allBodyItems[cursor].colIdx >= 0) {
                    batch.add(allBodyItems[cursor].payload as LayoutRegion)
                    cursor++
                }
                val byColumn = batch.sortedWith(compareBy({ it.columnIndex }, { it.boxPx.top }, { it.boxPx.left }))
                for (reg in byColumn) {
                    orderedTextRegions.add(reg.copy(readingOrder = orderIdx++))
                }
            }
        }

        // Include table-embedded figures right after their parent table
        for (fig in figures.filter { it.insideTableId != null }) {
            orderedFigures.add(fig.copy(readingOrder = orderIdx++))
        }

        for (f in footers) {
            orderedTextRegions.add(f.copy(readingOrder = orderIdx++))
        }

        return OrderedLayoutBundle(
            regions = orderedTextRegions,
            tables = orderedTables,
            diagrams = orderedDiagrams,
            figures = orderedFigures
        )
    }

    private data class BodySortItem(
        val topPx: Float,
        val leftPx: Float,
        val colIdx: Int,
        val payload: Any
    )
}

data class OrderedLayoutBundle(
    val regions: List<LayoutRegion>,
    val tables: List<TableStructure>,
    val diagrams: List<DiagramStructure>,
    val figures: List<FigureRegion>
)

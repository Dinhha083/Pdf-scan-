package com.example.layout

import android.graphics.Bitmap
import com.example.core.OcrLineBox
import com.example.core.PageAnalysisResult
import com.example.core.PageGeometry
import com.example.graphics.DiagramBuilder
import com.example.graphics.FigureBuilder
import com.example.imageprocessing.PreprocessedPageData
import com.example.readingorder.ReadingOrderAnalyzer
import com.example.tables.TableStructureAnalyzer
import com.example.tables.TableTextBuilder

/**
 * Orchestrates full page layout analysis:
 * 1. Table detection (preserving grid lines & isolating cell text)
 * 2. Diagram detection (boxes + connectors + arrows, never confused with tables)
 * 3. Figure extraction (X-rays, CT scans, illustrations)
 * 4. Multi-column detection & paragraph segmentation
 * 5. Reading-order sequencing across all region types
 */
class LayoutAnalyzer(
    private val tableAnalyzer: TableStructureAnalyzer = TableStructureAnalyzer(),
    private val tableTextBuilder: TableTextBuilder = TableTextBuilder(),
    private val diagramBuilder: DiagramBuilder = DiagramBuilder(),
    private val figureBuilder: FigureBuilder = FigureBuilder(),
    private val columnDetector: ColumnDetector = ColumnDetector(),
    private val paragraphBuilder: ParagraphBuilder = ParagraphBuilder(),
    private val readingOrderAnalyzer: ReadingOrderAnalyzer = ReadingOrderAnalyzer()
) {

    fun analyzePage(
        pageIndex: Int,
        geometry: PageGeometry,
        imagePath: String,
        preprocessed: PreprocessedPageData,
        ocrLines: List<OcrLineBox>,
        engineSummary: String,
        averageConfidence: Float,
        sourceBitmap: Bitmap? = null
    ): PageAnalysisResult {
        val tableOut = tableAnalyzer.analyzeTables(
            horizontalLines = preprocessed.horizontalSegments,
            verticalLines = preprocessed.verticalSegments,
            ocrLines = ocrLines,
            pageWidthPx = geometry.imageWidthPx,
            pageHeightPx = geometry.imageHeightPx,
            pageIndex = pageIndex
        )

        val tableLineIds = tableOut.tables.flatMap { t -> t.cells.flatMap { c -> c.lines.map { it.id } } }.toSet()
        val nonTableLines = ocrLines.filterNot { it.id in tableLineIds }

        val diagramOut = diagramBuilder.buildDiagrams(
            remainingHorizontalLines = tableOut.remainingHorizontalLines,
            remainingVerticalLines = tableOut.remainingVerticalLines,
            ocrLines = nonTableLines,
            pageWidthPx = geometry.imageWidthPx,
            pageHeightPx = geometry.imageHeightPx,
            pageIndex = pageIndex
        )

        val figures = figureBuilder.buildFigures(
            darkRegions = preprocessed.darkImageRegions,
            ocrLines = ocrLines,
            tables = tableOut.tables,
            diagrams = diagramOut.diagrams,
            pageWidthPx = geometry.imageWidthPx,
            pageHeightPx = geometry.imageHeightPx,
            pageIndex = pageIndex
        )

        val colResult = columnDetector.detectColumns(nonTableLines, geometry.imageWidthPx)
        val textRegions = paragraphBuilder.buildTextRegions(
            lines = nonTableLines,
            columnAssignments = colResult.lineColumnAssignments,
            pageWidthPx = geometry.imageWidthPx,
            pageHeightPx = geometry.imageHeightPx,
            pageIndex = pageIndex
        )

        val ordered = readingOrderAnalyzer.assignReadingOrder(
            textRegions = textRegions,
            tables = tableOut.tables,
            diagrams = diagramOut.diagrams,
            figures = figures
        )

        // Update lines with regionId and table cell tags
        val regionLookup = mutableMapOf<String, String>()
        ordered.regions.forEach { reg -> reg.lineIds.forEach { lid -> regionLookup[lid] = reg.id } }

        val cellLines = ordered.tables.flatMap { tableTextBuilder.extractOrderedCellLines(it) }
        val cellLineMap = cellLines.associateBy { it.id }

        val updatedLines = ocrLines.map { line ->
            cellLineMap[line.id] ?: line.copy(regionId = regionLookup[line.id])
        }

        return PageAnalysisResult(
            pageIndex = pageIndex,
            geometry = geometry,
            imagePath = imagePath,
            lines = updatedLines,
            regions = ordered.regions,
            tables = ordered.tables,
            diagrams = ordered.diagrams,
            figures = ordered.figures,
            decorativeLines = diagramOut.decorativeLines,
            averageConfidence = averageConfidence,
            engineSummary = engineSummary
        )
    }
}

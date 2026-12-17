package com.example.core

import kotlinx.serialization.Serializable

@Serializable
enum class PdfExportMode(val displayName: String, val subtitle: String) {
    REPLIGO_REFERENCE_MATCHING(
        displayName = "RepliGo Reference Matching (Mode A)",
        subtitle = "Scan + Text (Tr 0) + Vector Tables/Diagrams + Cropped Figures + Type0 Identity-H"
    ),
    REPLIGO_REFLOW_FIRST(
        displayName = "RepliGo Reflow-First (Mode B)",
        subtitle = "Scan + Hidden Text (Tr 3, bHasHiddenText) + Vector Tables + Cropped Figures"
    ),
    SEARCHABLE_STANDARD(
        displayName = "Searchable PDF (Standard)",
        subtitle = "Full-page scan + Invisible OCR text layer (Tr 3)"
    )
}

@Serializable
enum class LayoutRegionType {
    TITLE,
    PARAGRAPH,
    LIST_ITEM,
    HEADER,
    FOOTER,
    CAPTION,
    TABLE,
    DIAGRAM,
    FIGURE,
    FOOTNOTE
}

@Serializable
enum class TextStyleKind {
    SERIF_REGULAR,
    SERIF_BOLD,
    SERIF_ITALIC,
    SANS_REGULAR,
    SANS_BOLD
}

@Serializable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun overlaps(other: NormalizedRect, pad: Float = 0f): Boolean =
        left - pad < other.right && right + pad > other.left &&
            top - pad < other.bottom && bottom + pad > other.top

    fun intersectionArea(other: NormalizedRect): Float {
        val ix = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f)
        val iy = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
        return ix * iy
    }

    fun union(other: NormalizedRect): NormalizedRect = NormalizedRect(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom)
    )
}

@Serializable
data class OcrCharBox(
    val char: Char,
    val boxPx: NormalizedRect,
    val baselinePx: Float,
    val confidence: Float
)

@Serializable
data class OcrWordBox(
    val text: String,
    val chars: List<OcrCharBox>,
    val boxPx: NormalizedRect,
    val baselinePx: Float,
    val fontSizePx: Float,
    val confidence: Float,
    val style: TextStyleKind = TextStyleKind.SERIF_REGULAR
)

@Serializable
data class OcrLineBox(
    val id: String,
    val text: String,
    val words: List<OcrWordBox>,
    val boxPx: NormalizedRect,
    val baselinePx: Float,
    val fontSizePx: Float,
    val confidence: Float,
    val style: TextStyleKind = TextStyleKind.SERIF_REGULAR,
    val textColorRgb: Int = 0xFF0E1420.toInt(),
    val isBulleted: Boolean = false,
    val regionId: String? = null,
    val tableCellRow: Int? = null,
    val tableCellCol: Int? = null
)

@Serializable
data class VectorLine(
    val x1Px: Float,
    val y1Px: Float,
    val x2Px: Float,
    val y2Px: Float,
    val strokeWidthPx: Float = 1.5f,
    val colorRgb: Int = 0xFF28354A.toInt(),
    val isHorizontal: Boolean = kotlin.math.abs(y2Px - y1Px) <= kotlin.math.abs(x2Px - x1Px),
    val hasArrowEnd: Boolean = false
)

@Serializable
data class TableCell(
    val row: Int,
    val col: Int,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val boxPx: NormalizedRect,
    val lines: List<OcrLineBox> = emptyList(),
    val hasEmbeddedImage: Boolean = false
)

@Serializable
data class TableStructure(
    val id: String,
    val boxPx: NormalizedRect,
    val rowCount: Int,
    val colCount: Int,
    val horizontalLines: List<VectorLine>,
    val verticalLines: List<VectorLine>,
    val cells: List<TableCell>,
    val readingOrder: Int = 0
)

@Serializable
data class DiagramBox(
    val id: String,
    val boxPx: NormalizedRect,
    val lines: List<OcrLineBox> = emptyList(),
    val borderStrokeWidthPx: Float = 1.5f
)

@Serializable
data class DiagramStructure(
    val id: String,
    val boxPx: NormalizedRect,
    val boxes: List<DiagramBox>,
    val connectors: List<VectorLine>,
    val readingOrder: Int = 0
)

@Serializable
data class FigureRegion(
    val id: String,
    val boxPx: NormalizedRect,
    val captionLineIds: List<String> = emptyList(),
    val insideTableId: String? = null,
    val readingOrder: Int = 0
)

@Serializable
data class LayoutRegion(
    val id: String,
    val type: LayoutRegionType,
    val boxPx: NormalizedRect,
    val columnIndex: Int = 0,
    val readingOrder: Int = 0,
    val lineIds: List<String> = emptyList()
)

@Serializable
data class PageGeometry(
    val pageIndex: Int,
    val imageWidthPx: Int,
    val imageHeightPx: Int,
    val pdfWidthPts: Float,
    val pdfHeightPts: Float,
    val mediaBoxPts: NormalizedRect,
    val cropBoxPts: NormalizedRect,
    val rotationDegrees: Int = 0,
    val dpiX: Float = (imageWidthPx / pdfWidthPts) * 72f,
    val dpiY: Float = (imageHeightPx / pdfHeightPts) * 72f
)

@Serializable
data class PageAnalysisResult(
    val pageIndex: Int,
    val geometry: PageGeometry,
    val imagePath: String,
    val lines: List<OcrLineBox>,
    val regions: List<LayoutRegion>,
    val tables: List<TableStructure>,
    val diagrams: List<DiagramStructure>,
    val figures: List<FigureRegion>,
    val decorativeLines: List<VectorLine> = emptyList(),
    val averageConfidence: Float = 0f,
    val engineSummary: String = "ML Kit + Heuristic"
)

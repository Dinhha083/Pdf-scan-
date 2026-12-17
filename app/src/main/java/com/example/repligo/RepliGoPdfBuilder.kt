package com.example.repligo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.core.LayoutRegionType
import com.example.core.NormalizedRect
import com.example.core.OcrLineBox
import com.example.core.PageAnalysisResult
import com.example.core.PdfCoordinateMapper
import com.example.core.PdfExportMode
import com.example.core.VectorLine
import com.example.fontengine.FontEngine
import com.example.graphics.FigureBuilder
import com.example.tables.TableTextBuilder
import com.example.tables.TableVectorBuilder
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates RepliGo-compatible OCR PDFs across all three export modes:
 * - Mode A (Reference Matching): Scan + Cropped Figures + Vector Tables/Diagrams + Type0 Identity-H Text (Tr 0)
 * - Mode B (Reflow-First): Scan + Cropped Figures + Vector Tables/Diagrams + Hidden Text (Tr 3, bHasHiddenText)
 * - Searchable Standard: Scan + Hidden Text (Tr 3)
 */
class RepliGoPdfBuilder(
    private val context: Context,
    private val fontEngine: FontEngine = FontEngine(context),
    private val textObjectBuilder: RepliGoTextObjectBuilder = RepliGoTextObjectBuilder(),
    private val tableVectorBuilder: TableVectorBuilder = TableVectorBuilder(),
    private val tableTextBuilder: TableTextBuilder = TableTextBuilder(),
    private val figureBuilder: FigureBuilder = FigureBuilder()
) {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun buildPdf(
        pages: List<PageAnalysisResult>,
        mode: PdfExportMode,
        outputPdfFile: File,
        onProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): File = withContext(Dispatchers.IO) {
        outputPdfFile.parentFile?.mkdirs()

        PDDocument().use { document ->
            val fonts = fontEngine.loadIntoDocument(document)

            pages.forEachIndexed { idx, pageData ->
                onProgress?.invoke(idx + 1, pages.size)
                val geom = pageData.geometry
                val mapper = PdfCoordinateMapper(geom)

                val mediaRect = PDRectangle(
                    geom.mediaBoxPts.left,
                    geom.mediaBoxPts.top,
                    geom.mediaBoxPts.width.takeIf { it > 0f } ?: geom.pdfWidthPts,
                    geom.mediaBoxPts.height.takeIf { it > 0f } ?: geom.pdfHeightPts
                )
                val pdPage = PDPage(mediaRect)
                if (geom.cropBoxPts.width > 0f && geom.cropBoxPts.height > 0f) {
                    pdPage.cropBox = PDRectangle(
                        geom.cropBoxPts.left,
                        geom.cropBoxPts.top,
                        geom.cropBoxPts.width,
                        geom.cropBoxPts.height
                    )
                }
                document.addPage(pdPage)

                val pageBitmap = BitmapFactory.decodeFile(pageData.imagePath)

                PDPageContentStream(document, pdPage).use { cs ->
                    // 1. Background full-page scan image (/Im0)
                    // In Mode B (Tr 3), tile background disjointly around cropped figures so RepliGo's
                    // Blocker.addImage() does not merge cropped illustrations into the Tr-3-suppressed background.
                    if (pageBitmap != null) {
                        if (mode == PdfExportMode.REPLIGO_REFLOW_FIRST && pageData.figures.isNotEmpty()) {
                            val bgTiles = computeDisjointBackgroundTiles(
                                pageBitmap.width.toFloat(),
                                pageBitmap.height.toFloat(),
                                pageData.figures.map { it.boxPx }
                            )
                            for (tileRect in bgTiles) {
                                val tileBmp = figureBuilder.cropFigureBitmap(pageBitmap, tileRect) ?: continue
                                val tileImg = JPEGFactory.createFromImage(document, tileBmp, 0.86f)
                                val pdfRect = mapper.ocrRectToPdfRect(tileRect)
                                cs.drawImage(
                                    tileImg,
                                    pdfRect.left,
                                    pdfRect.top,
                                    pdfRect.width.coerceAtLeast(4f),
                                    pdfRect.height.coerceAtLeast(4f)
                                )
                                tileBmp.recycle()
                            }
                        } else {
                            val bgImg = JPEGFactory.createFromImage(document, pageBitmap, 0.86f)
                            cs.drawImage(
                                bgImg,
                                mediaRect.lowerLeftX,
                                mediaRect.lowerLeftY,
                                mediaRect.width,
                                mediaRect.height
                            )
                        }
                    }

                    // 2. Cropped figure illustrations (/Im1..n) for Mode A and Mode B
                    if (pageBitmap != null && mode != PdfExportMode.SEARCHABLE_STANDARD) {
                        for (fig in pageData.figures) {
                            val cropBmp = figureBuilder.cropFigureBitmap(pageBitmap, fig.boxPx) ?: continue
                            val figImg = JPEGFactory.createFromImage(document, cropBmp, 0.90f)
                            val pdfRect = mapper.ocrRectToPdfRect(fig.boxPx)
                            cs.drawImage(
                                figImg,
                                pdfRect.left,
                                pdfRect.top,
                                pdfRect.width.coerceAtLeast(4f),
                                pdfRect.height.coerceAtLeast(4f)
                            )
                            cropBmp.recycle()
                        }
                    }

                    // 3. Vector paths: tables, diagram boxes/connectors/arrows, decorative rules
                    if (mode != PdfExportMode.SEARCHABLE_STANDARD) {
                        for (table in pageData.tables) {
                            val vectors = tableVectorBuilder.buildConnectedGridVectors(table)
                            for (vec in vectors) {
                                drawVectorLine(cs, vec, mapper)
                            }
                        }
                        for (diagram in pageData.diagrams) {
                            for (conn in diagram.connectors) {
                                drawVectorLine(cs, conn, mapper)
                            }
                        }
                        for (dec in pageData.decorativeLines) {
                            drawVectorLine(cs, dec, mapper)
                        }
                    }

                    // 4. Text layer in semantic reading order
                    val orderedLines = collectLinesInReadingOrder(pageData)
                    for (line in orderedLines) {
                        textObjectBuilder.writeLine(cs, line, mapper, fonts, mode)
                    }
                }

                pageBitmap?.recycle()
            }

            document.save(outputPdfFile)
        }
        outputPdfFile
    }

    private fun collectLinesInReadingOrder(pageData: PageAnalysisResult): List<OcrLineBox> {
        val lineMap = pageData.lines.associateBy { it.id }
        val emittedIds = HashSet<String>(pageData.lines.size)
        val ordered = mutableListOf<OcrLineBox>()

        val items = mutableListOf<Pair<Int, List<OcrLineBox>>>()
        for (reg in pageData.regions) {
            val regLines = reg.lineIds.mapNotNull { lineMap[it] }
                .sortedWith(compareBy({ it.boxPx.top }, { it.boxPx.left }))
            if (regLines.isNotEmpty()) {
                items.add(reg.readingOrder to regLines)
            }
        }
        for (tbl in pageData.tables) {
            val tblLines = tableTextBuilder.extractOrderedCellLines(tbl)
            if (tblLines.isNotEmpty()) {
                items.add(tbl.readingOrder to tblLines)
            }
        }

        items.sortBy { it.first }
        for ((_, list) in items) {
            for (l in list) {
                if (emittedIds.add(l.id)) ordered.add(l)
            }
        }

        // Any unassigned lines (e.g. diagram box lines if not in regions)
        for (l in pageData.lines.sortedWith(compareBy({ it.boxPx.top }, { it.boxPx.left }))) {
            if (emittedIds.add(l.id)) ordered.add(l)
        }

        return ordered
    }

    private fun drawVectorLine(
        cs: PDPageContentStream,
        line: VectorLine,
        mapper: PdfCoordinateMapper
    ) {
        val x1 = mapper.ocrXToPdf(line.x1Px, line.y1Px)
        val y1 = mapper.ocrYToPdf(line.y1Px, line.x1Px)
        val x2 = mapper.ocrXToPdf(line.x2Px, line.y2Px)
        val y2 = mapper.ocrYToPdf(line.y2Px, line.x2Px)

        val r = Color.red(line.colorRgb) / 255f
        val g = Color.green(line.colorRgb) / 255f
        val b = Color.blue(line.colorRgb) / 255f

        cs.setStrokingColor(r, g, b)
        cs.setLineWidth(mapper.strokePxToPdfPts(line.strokeWidthPx))
        cs.moveTo(x1, y1)
        cs.lineTo(x2, y2)
        cs.stroke()

        if (line.hasArrowEnd) {
            val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            val headLen = 5.5
            val spread = 0.48
            val ax1 = x2 - (headLen * cos(angle - spread)).toFloat()
            val ay1 = y2 - (headLen * sin(angle - spread)).toFloat()
            val ax2 = x2 - (headLen * cos(angle + spread)).toFloat()
            val ay2 = y2 - (headLen * sin(angle + spread)).toFloat()
            cs.moveTo(ax1, ay1)
            cs.lineTo(x2, y2)
            cs.lineTo(ax2, ay2)
            cs.stroke()
        }
    }

    private fun computeDisjointBackgroundTiles(
        pageW: Float,
        pageH: Float,
        figureBoxes: List<NormalizedRect>
    ): List<NormalizedRect> {
        var tiles = mutableListOf(NormalizedRect(0f, 0f, pageW, pageH))
        for (fig in figureBoxes) {
            val next = mutableListOf<NormalizedRect>()
            for (r in tiles) {
                if (!r.overlaps(fig, pad = -1f)) {
                    next.add(r)
                    continue
                }
                val ixLeft = maxOf(r.left, fig.left)
                val ixRight = minOf(r.right, fig.right)
                val ixTop = maxOf(r.top, fig.top)
                val ixBottom = minOf(r.bottom, fig.bottom)
                if (ixTop > r.top + 8f) {
                    next.add(NormalizedRect(r.left, r.top, r.right, ixTop))
                }
                if (r.bottom > ixBottom + 8f) {
                    next.add(NormalizedRect(r.left, ixBottom, r.right, r.bottom))
                }
                if (ixLeft > r.left + 8f && ixBottom > ixTop + 8f) {
                    next.add(NormalizedRect(r.left, ixTop, ixLeft, ixBottom))
                }
                if (r.right > ixRight + 8f && ixBottom > ixTop + 8f) {
                    next.add(NormalizedRect(ixRight, ixTop, r.right, ixBottom))
                }
            }
            tiles = next
        }
        return tiles.filter { it.width >= 24f && it.height >= 24f }
    }
}

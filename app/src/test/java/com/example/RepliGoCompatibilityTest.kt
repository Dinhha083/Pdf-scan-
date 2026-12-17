package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.core.DiagramBox
import com.example.core.DiagramStructure
import com.example.core.FigureRegion
import com.example.core.LayoutRegion
import com.example.core.LayoutRegionType
import com.example.core.NormalizedRect
import com.example.core.OcrCharBox
import com.example.core.OcrLineBox
import com.example.core.OcrWordBox
import com.example.core.PageAnalysisResult
import com.example.core.PageGeometry
import com.example.core.PdfCoordinateMapper
import com.example.core.PdfExportMode
import com.example.core.TableCell
import com.example.core.TableStructure
import com.example.core.TextStyleKind
import com.example.core.VectorLine
import com.example.graphics.DiagramBuilder
import com.example.graphics.FigureBuilder
import com.example.imageprocessing.ImagePreprocessor
import com.example.pdfreader.PdfDocumentProcessor
import com.example.pdfrenderer.PdfPageRenderer
import com.example.repligo.RepliGoBlockerEngine
import com.example.repligo.RgBlockObj
import com.example.repligo.RgFontObj
import com.example.repligo.RgImageObj
import com.example.repligo.RgPathObj
import com.example.repligo.RgRect
import com.example.repligo.RgTextObj
import com.example.repligo.RepliGoPdfBuilder
import com.example.tables.TableStructureAnalyzer
import com.example.textobjects.CharacterBoxBuilder
import com.example.textobjects.WordBuilder
import com.example.validation.PdfValidationEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RepliGoCompatibilityTest {

    private lateinit var context: Context
    private lateinit var workDir: File
    private lateinit var pdfProcessor: PdfDocumentProcessor
    private lateinit var pageRenderer: PdfPageRenderer
    private lateinit var preprocessor: ImagePreprocessor
    private lateinit var tableAnalyzer: TableStructureAnalyzer
    private lateinit var diagramBuilder: DiagramBuilder
    private lateinit var figureBuilder: FigureBuilder
    private lateinit var validationEngine: PdfValidationEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        workDir = File(context.cacheDir, "repligo_test_run").apply {
            deleteRecursively()
            mkdirs()
        }
        pdfProcessor = PdfDocumentProcessor(context)
        pageRenderer = PdfPageRenderer(context)
        preprocessor = ImagePreprocessor()
        tableAnalyzer = TableStructureAnalyzer()
        diagramBuilder = DiagramBuilder()
        figureBuilder = FigureBuilder()
        validationEngine = PdfValidationEngine()
    }

    @Test
    fun `reference OCR PDF passes RepliGo compatibility baseline across all 5 pages`() = runBlocking {
        val refOcrFile = File(workDir, "pdf_scan_ocr_repligo_reference.pdf")
        pdfProcessor.copyAssetToLocalFile("fixtures/pdf_scan_ocr_repligo_reference.pdf", refOcrFile)

        val summary = validationEngine.validatePdf(refOcrFile)
        assertEquals("Reference OCR PDF must contain 5 pages", 5, summary.pageCount)
        assertFalse("Reference OCR PDF must have no blank pages", summary.hasBlankPages)
        assertTrue("Reference OCR PDF must use Type0 Identity-H fonts", summary.allPagesHaveType0IdentityH)
        assertTrue("Reference OCR PDF must include ToUnicode CMaps", summary.allPagesHaveToUnicode)
        assertTrue("Reference OCR PDF must preserve NFC text", summary.allPagesNfcNormalized)
        assertTrue("Reference OCR PDF must adapt reflow to viewport width", summary.reflowRespondsToWidth)
        assertTrue(
            "Reference OCR PDF must have vector table blocks (pages 2,3,5)",
            summary.totalTableBlocksDetected >= 2
        )
        assertTrue(
            "Reference OCR PDF must preserve graphic blocks",
            summary.totalGraphicBlocksDetected >= 2
        )
        assertTrue("Reference OCR PDF score should be >= 80%", summary.passedCompatibilityScorePct >= 80)
    }

    @Test
    fun `scanned input PDF renders 5 pages and preprocessing detects page-specific figures tables and diagrams`() = runBlocking {
        val scanFile = File(workDir, "pdf_scan_reference.pdf")
        pdfProcessor.copyAssetToLocalFile("fixtures/pdf_scan_reference.pdf", scanFile)

        val inspection = pdfProcessor.inspectPdf(scanFile)
        assertEquals(5, inspection.pageCount)
        assertTrue("Input scan PDF should have no existing text layer", inspection.isPureScannedPdf)

        inspection.pageGeometries.forEach { geom ->
            assertTrue("Expected page width ~515-520pt, got ${geom.pdfWidthPts}", geom.pdfWidthPts in 500f..540f)
            assertTrue("Expected page height ~725-745pt, got ${geom.pdfHeightPts}", geom.pdfHeightPts in 715f..755f)
            assertTrue("Expected scan width >= 1200px, got ${geom.imageWidthPx}", geom.imageWidthPx >= 1200)
            assertTrue("Expected scan height >= 1800px, got ${geom.imageHeightPx}", geom.imageHeightPx >= 1800)
        }

        // Analyze all 5 rendered scan pages
        val pageAnalyses = inspection.pageGeometries.map { geom ->
            val png = File(workDir, "scan_p${geom.pageIndex}.png")
            val bmp = pageRenderer.renderPageToFile(scanFile, geom.pageIndex, geom, png)
            val pre = preprocessor.process(bmp)
            val tableOut = tableAnalyzer.analyzeTables(
                pre.horizontalSegments,
                pre.verticalSegments,
                emptyList(),
                bmp.width,
                bmp.height,
                geom.pageIndex
            )
            val diagOut = diagramBuilder.buildDiagrams(
                tableOut.remainingHorizontalLines,
                tableOut.remainingVerticalLines,
                emptyList(),
                bmp.width,
                bmp.height,
                geom.pageIndex
            )
            val figs = figureBuilder.buildFigures(
                pre.darkImageRegions,
                emptyList(),
                tableOut.tables,
                diagOut.diagrams,
                bmp.width,
                bmp.height,
                geom.pageIndex
            )
            pre.enhancedBitmap.recycle()
            val diagInfo = "p0=0x${Integer.toHexString(bmp.getPixel(bmp.width / 2, 50))}, dark=${pre.darkImageRegions}, diags=${diagOut.diagrams.map { it.boxPx }}, h=${pre.horizontalSegments.size}, v=${pre.verticalSegments.size}"
            bmp.recycle()
            Triple(Triple(tableOut.tables, diagOut.diagrams, figs), diagInfo, Unit)
        }

        // Page 1: X-ray illustration detected as Figure, 0 tables
        val (p1Triple, p1DiagInfo, _) = pageAnalyses[0]
        val (p1Tables, _, p1Figs) = p1Triple
        assertEquals("Page 1 should not detect tables", 0, p1Tables.size)
        assertTrue("Page 1 should detect X-ray figure region ($p1DiagInfo)", p1Figs.isNotEmpty())

        // Page 2: 3-column table + CT scan figure panels
        val (p2Triple, _, _) = pageAnalyses[1]
        val (p2Tables, _, p2Figs) = p2Triple
        assertTrue("Page 2 should detect 3-column table", p2Tables.isNotEmpty())
        assertTrue("Page 2 table should have >= 2 columns", p2Tables.first().colCount >= 2)
        assertTrue("Page 2 should detect CT illustration regions", p2Figs.isNotEmpty())

        // Page 3: GOLD 2018 & CAT tables (separated)
        val (p3Triple, _, _) = pageAnalyses[2]
        val (p3Tables, _, _) = p3Triple
        assertTrue("Page 3 should detect at least 2 tables (GOLD & CAT)", p3Tables.size >= 2)

        // Page 4: ACO diagnostic flowchart detected as Diagram, not misclassified as Table
        val (p4Triple, _, _) = pageAnalyses[3]
        val (p4Tables, p4Diagrams, _) = p4Triple
        assertEquals("Page 4 ACO diagram must not be misclassified as a table", 0, p4Tables.size)
        assertTrue("Page 4 should detect ACO diagnostic diagram", p4Diagrams.isNotEmpty())

        // Page 5: Asthma classification & severity tables (2 tables)
        val (p5Triple, _, _) = pageAnalyses[4]
        val (p5Tables, _, _) = p5Triple
        assertTrue("Page 5 should detect 2 classification/symptom tables", p5Tables.size >= 2)
    }

    @Test
    fun `end to end Mode A and Mode B PDFs pass RepliGo validation NFC Vietnamese vector tables and reflow`() = runBlocking {
        val builder = RepliGoPdfBuilder(context)
        val testPages = buildSynthetic5MedicalPages(workDir)

        // Mode A: RepliGo Reference Matching (Tr 0)
        val outModeA = File(workDir, "out_mode_a.pdf")
        builder.buildPdf(testPages, PdfExportMode.REPLIGO_REFERENCE_MATCHING, outModeA)
        assertTrue("Mode A PDF should exist and be non-empty", outModeA.length() > 10_000L)

        val valA = validationEngine.validatePdf(outModeA)
        assertEquals(5, valA.pageCount)
        assertFalse("Mode A must have no blank pages", valA.hasBlankPages)
        assertTrue("Mode A must embed Type0 Identity-H fonts", valA.allPagesHaveType0IdentityH)
        assertTrue("Mode A must include ToUnicode CMaps", valA.allPagesHaveToUnicode)
        assertTrue("Mode A must contain zero U+FFFD replacement characters", valA.zeroReplacementChars)
        assertTrue("Mode A must be strictly Unicode NFC", valA.allPagesNfcNormalized)
        assertTrue("Mode A must use Tr 0 default text render mode", valA.pageReports.all { 0 in it.textRenderModesFound })
        assertTrue("Mode A must detect vector table blocks on Pages 2, 3, 5", valA.totalTableBlocksDetected >= 3)
        assertTrue("Mode A must preserve graphic blocks", valA.totalGraphicBlocksDetected >= 2)
        assertTrue("Mode A reflow must wrap dynamically for narrow vs wide viewports", valA.reflowRespondsToWidth)
        assertEquals(100, valA.passedCompatibilityScorePct)

        // Ensure Vietnamese diacritics extracted cleanly
        val totalDiacritics = valA.pageReports.sumOf { it.vietnameseDiacriticsCount }
        assertTrue("Expected extracted Vietnamese diacritics across 5 pages, got $totalDiacritics", totalDiacritics >= 40)

        // Mode B: RepliGo Reflow-First (Tr 3 / bHasHiddenText)
        val outModeB = File(workDir, "out_mode_b.pdf")
        builder.buildPdf(testPages, PdfExportMode.REPLIGO_REFLOW_FIRST, outModeB)
        assertTrue("Mode B PDF should exist and be non-empty", outModeB.length() > 10_000L)

        val valB = validationEngine.validatePdf(outModeB)
        assertEquals(5, valB.pageCount)
        assertTrue("Mode B must activate bHasHiddenText (Tr 3)", valB.pageReports.all { it.bHasHiddenText })
        assertTrue("Mode B must detect vector table blocks", valB.totalTableBlocksDetected >= 3)
        assertTrue("Mode B must retain cropped figure graphic blocks even with bHasHiddenText", valB.totalGraphicBlocksDetected >= 2)
        assertTrue("Mode B must respond to reflow width changes", valB.reflowRespondsToWidth)
        assertEquals(100, valB.passedCompatibilityScorePct)
    }

    @Test
    fun `coordinate mapper word builder and blocker table and hidden text rules behave accurately`() {
        // 1. CoordinateMapper CropBox & Rotation tests
        val geom0 = PageGeometry(
            pageIndex = 0,
            imageWidthPx = 1430,
            imageHeightPx = 2035,
            pdfWidthPts = 516f,
            pdfHeightPts = 733f,
            mediaBoxPts = NormalizedRect(0f, 0f, 536f, 753f),
            cropBoxPts = NormalizedRect(10f, 10f, 526f, 743f),
            rotationDegrees = 0
        )
        val mapper0 = PdfCoordinateMapper(geom0)
        assertEquals(10f, mapper0.ocrXToPdf(0f, 0f), 0.01f)
        assertEquals(526f, mapper0.ocrXToPdf(1430f, 0f), 0.05f)
        assertEquals(743f, mapper0.ocrYToPdf(0f, 0f), 0.05f)
        assertEquals(10f, mapper0.ocrYToPdf(2035f, 0f), 0.05f)

        val geom90 = geom0.copy(rotationDegrees = 90)
        val mapper90 = PdfCoordinateMapper(geom90)
        assertEquals(10f, mapper90.ocrXToPdf(0f, 0f), 0.01f)
        assertEquals(10f, mapper90.ocrYToPdf(0f, 0f), 0.01f)

        // 2. WordBuilder maxDiff = fontSize / 7 and vertical rule split protection
        val charBuilder = CharacterBoxBuilder()
        val wordBuilder = WordBuilder(charBuilder)
        val w1Rect = NormalizedRect(100f, 200f, 160f, 228f)
        val w2Rect = NormalizedRect(162f, 200f, 220f, 228f) // gap = 2px <= 28/7 (4px)
        val w1 = OcrWordBox("Chẩn", charBuilder.buildCharsForWord("Chẩn", w1Rect, 224f, 0.95f), w1Rect, 224f, 28f, 0.95f)
        val w2 = OcrWordBox("đoán", charBuilder.buildCharsForWord("đoán", w2Rect, 224f, 0.95f), w2Rect, 224f, 28f, 0.95f)

        val mergedNoRule = wordBuilder.refineWordsInLine(listOf(w1, w2), verticalRuleXs = emptyList())
        assertEquals(1, mergedNoRule.size)

        val splitAcrossRule = wordBuilder.refineWordsInLine(listOf(w1, w2), verticalRuleXs = listOf(161f))
        assertEquals("Words separated by vertical table rule must not merge", 2, splitAcrossRule.size)

        // 3. RepliGoBlockerEngine findTables + findGraphics hidden text suppression
        val blocker = RepliGoBlockerEngine(pageWidth = 2150, pageHeight = 3050)
        // Add background scan band covering text area (disjoint from cropped figure below)
        blocker.addImage(RgImageObj(RgRect(0, 0, 2150, 1780)))
        // Add cropped figure image inside page outside text overlap
        blocker.addImage(RgImageObj(RgRect(1200, 1800, 500, 450)))
        // Add Tr 3 hidden text paragraph at top overlapping full-page scan
        val tr3Font = RgFontObj(
            fontSize = 42,
            color = Color.BLACK,
            isBold = false,
            isItalic = false,
            isSerif = true,
            isFilled = false,
            isStroked = false,
            textRenderMode = 3
        )
        blocker.addTextObj(
            RgTextObj(
                text = "Áp xe phổi",
                glyphs = "Áp xe phổi".toCharArray(),
                xyUserPts = IntArray(20) { idx -> if (idx % 2 == 0) 150 + (idx / 2) * 24 else 300 },
                userBBox = RgRect(150, 258, 260, 56),
                fontObj = tr3Font
            )
        )
        // Add 3x3 vector table grid (4 horiz + 4 vert > 5 lines)
        val horizYs = listOf(700, 820, 940, 1060)
        val vertXs = listOf(150, 750, 1350, 1950)
        horizYs.forEach { y -> blocker.addPath(RgPathObj(RgRect(150, y, 1800, 3))) }
        vertXs.forEach { x -> blocker.addPath(RgPathObj(RgRect(x, 700, 3, 360))) }

        blocker.makeBlocks()

        assertTrue("Tr 3 must trigger bHasHiddenText", blocker.bHasHiddenText)
        assertEquals(1, blocker.blocks.count { it.type == RgBlockObj.BLOCKTYPE_TABLE })
        val graphicBlocks = blocker.blocks.filter { it.type == RgBlockObj.BLOCKTYPE_GRAPHIC }
        assertEquals("Background /Im0 overlapping Tr 3 text must be suppressed, keeping cropped figure", 1, graphicBlocks.size)
        assertEquals(1200, graphicBlocks.first().xBegin)

        val narrowLines = blocker.makeReflowBlocks(viewportWidthPx = 600).sumOf { it.reflowLines.size }
        val wideLines = blocker.makeReflowBlocks(viewportWidthPx = 1900).sumOf { it.reflowLines.size }
        assertTrue("Narrow reflow should produce >= lines than wide reflow", narrowLines >= wideLines)
    }

    private fun buildSynthetic5MedicalPages(dir: File): List<PageAnalysisResult> {
        val wPx = 1430
        val hPx = 2035
        val imgFile = File(dir, "synthetic_scan_page.png")
        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        FileOutputStream(imgFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        bmp.recycle()

        val geomBase = PageGeometry(
            pageIndex = 0,
            imageWidthPx = wPx,
            imageHeightPx = hPx,
            pdfWidthPts = 516f,
            pdfHeightPts = 734f,
            mediaBoxPts = NormalizedRect(0f, 0f, 516f, 734f),
            cropBoxPts = NormalizedRect(0f, 0f, 516f, 734f)
        )

        val charBuilder = CharacterBoxBuilder()
        fun makeLine(id: String, text: String, left: Float, top: Float, width: Float, height: Float, style: TextStyleKind): OcrLineBox {
            val wordsRaw = text.split(" ").filter { it.isNotEmpty() }
            val step = width / wordsRaw.size.coerceAtLeast(1)
            val baseline = top + height * 0.8f
            val wordBoxes = wordsRaw.mapIndexed { idx, wText ->
                val wl = left + idx * step
                val wr = (wl + step * 0.88f).coerceAtLeast(wl + 6f)
                val rect = NormalizedRect(wl, top, wr, top + height)
                OcrWordBox(
                    text = wText,
                    chars = charBuilder.buildCharsForWord(wText, rect, baseline, 0.96f),
                    boxPx = rect,
                    baselinePx = baseline,
                    fontSizePx = height * 0.85f,
                    confidence = 0.96f,
                    style = style
                )
            }
            return OcrLineBox(
                id = id,
                text = text,
                words = wordBoxes,
                boxPx = NormalizedRect(left, top, left + width, top + height),
                baselinePx = baseline,
                fontSizePx = height * 0.85f,
                confidence = 0.96f,
                style = style
            )
        }

        // Page 1: Paragraphs + Bold Heading + Italic Subheading + Bullets + X-Ray Figure + Caption
        val p1Lines = listOf(
            makeLine("p1_l0", "Chương I. Hô hấp", 900f, 70f, 360f, 34f, TextStyleKind.SERIF_ITALIC),
            makeLine("p1_l1", "5. TRIỆU CHỨNG", 140f, 140f, 340f, 38f, TextStyleKind.SERIF_BOLD),
            makeLine("p1_l2", "Áp xe phổi do nguyên nhân nào cũng diễn biến qua ba giai đoạn:", 180f, 200f, 1020f, 32f, TextStyleKind.SERIF_REGULAR),
            makeLine("p1_l3", "5.1.1. Hội chứng nhiễm trùng", 140f, 260f, 520f, 34f, TextStyleKind.SERIF_ITALIC),
            makeLine("p1_l4", "– Đa số các trường hợp bắt đầu như một viêm phổi nặng, sốt cao 39-40°C.", 200f, 320f, 1040f, 32f, TextStyleKind.SERIF_REGULAR),
            makeLine("p1_l5", "Hình 1.1. Hình ảnh viêm phổi trái - thùy trên có phế quản hơi trên phim X-quang", 260f, 1690f, 960f, 30f, TextStyleKind.SERIF_BOLD)
        )
        val p1Fig = FigureRegion("fig_p0_0", NormalizedRect(480f, 1180f, 1050f, 1650f), listOf("p1_l5"))
        val p1 = PageAnalysisResult(
            pageIndex = 0,
            geometry = geomBase.copy(pageIndex = 0),
            imagePath = imgFile.absolutePath,
            lines = p1Lines,
            regions = listOf(
                LayoutRegion("r_p0_0", LayoutRegionType.HEADER, p1Lines[0].boxPx, 0, 0, listOf("p1_l0")),
                LayoutRegion("r_p0_1", LayoutRegionType.TITLE, p1Lines[1].boxPx, 0, 1, listOf("p1_l1")),
                LayoutRegion("r_p0_2", LayoutRegionType.PARAGRAPH, p1Lines[2].boxPx, 0, 2, listOf("p1_l2")),
                LayoutRegion("r_p0_3", LayoutRegionType.TITLE, p1Lines[3].boxPx, 0, 3, listOf("p1_l3")),
                LayoutRegion("r_p0_4", LayoutRegionType.LIST_ITEM, p1Lines[4].boxPx, 0, 4, listOf("p1_l4")),
                LayoutRegion("r_p0_5", LayoutRegionType.CAPTION, p1Lines[5].boxPx, 0, 5, listOf("p1_l5"))
            ),
            tables = emptyList(),
            diagrams = emptyList(),
            figures = listOf(p1Fig),
            averageConfidence = 0.96f
        )

        // Page 2: 3-column table + CT Figure + Body text below table
        val p2Cell00 = makeLine("p2_c00", "Dấu hiệu", 140f, 150f, 220f, 30f, TextStyleKind.SERIF_BOLD)
        val p2Cell01 = makeLine("p2_c01", "Tiêu chuẩn chẩn đoán", 420f, 150f, 440f, 30f, TextStyleKind.SERIF_BOLD)
        val p2Cell10 = makeLine("p2_c10", "Khí phế thủng trung tâm tiểu thùy.", 140f, 230f, 240f, 30f, TextStyleKind.SERIF_REGULAR)
        val p2Cell11 = makeLine("p2_c11", "Nhiều vùng tròn có tỉ trọng thấp tập trung ở các tiểu thùy phổi.", 420f, 230f, 520f, 30f, TextStyleKind.SERIF_REGULAR)
        val p2Below = makeLine("p2_b0", "7.3. Điện tâm đồ", 140f, 1380f, 340f, 34f, TextStyleKind.SERIF_BOLD)
        val p2Table = TableStructure(
            id = "table_p1_0",
            boxPx = NormalizedRect(120f, 130f, 1310f, 1300f),
            rowCount = 2,
            colCount = 3,
            horizontalLines = listOf(
                VectorLine(120f, 130f, 1310f, 130f),
                VectorLine(120f, 210f, 1310f, 210f),
                VectorLine(120f, 1300f, 1310f, 1300f)
            ),
            verticalLines = listOf(
                VectorLine(120f, 130f, 120f, 1300f),
                VectorLine(400f, 130f, 400f, 1300f),
                VectorLine(980f, 130f, 980f, 1300f),
                VectorLine(1310f, 130f, 1310f, 1300f)
            ),
            cells = listOf(
                TableCell(0, 0, boxPx = NormalizedRect(120f, 130f, 400f, 210f), lines = listOf(p2Cell00)),
                TableCell(0, 1, boxPx = NormalizedRect(400f, 130f, 980f, 210f), lines = listOf(p2Cell01)),
                TableCell(1, 0, boxPx = NormalizedRect(120f, 210f, 400f, 1300f), lines = listOf(p2Cell10)),
                TableCell(1, 1, boxPx = NormalizedRect(400f, 210f, 980f, 1300f), lines = listOf(p2Cell11)),
                TableCell(1, 2, boxPx = NormalizedRect(980f, 210f, 1310f, 1300f), hasEmbeddedImage = true)
            ),
            readingOrder = 0
        )
        val p2 = PageAnalysisResult(
            pageIndex = 1,
            geometry = geomBase.copy(pageIndex = 1),
            imagePath = imgFile.absolutePath,
            lines = listOf(p2Cell00, p2Cell01, p2Cell10, p2Cell11, p2Below),
            regions = listOf(
                LayoutRegion("r_p1_0", LayoutRegionType.TITLE, p2Below.boxPx, 0, 1, listOf("p2_b0"))
            ),
            tables = listOf(p2Table),
            diagrams = emptyList(),
            figures = listOf(FigureRegion("fig_p1_0", NormalizedRect(1000f, 220f, 1290f, 700f), insideTableId = "table_p1_0", readingOrder = 2)),
            averageConfidence = 0.96f
        )

        // Page 3: GOLD 2018 & CAT Tables with <= and >= Unicode math
        val p3Text = makeLine("p3_t0", "8.3. Chẩn đoán mức độ nặng theo GOLD 2018.", 140f, 140f, 760f, 34f, TextStyleKind.SERIF_BOLD)
        val p3Gold0 = makeLine("p3_g0", "Giai đoạn 1", 150f, 460f, 220f, 30f, TextStyleKind.SERIF_REGULAR)
        val p3Gold1 = makeLine("p3_g1", "FEV1 ≥ 80% trị số lý thuyết", 460f, 460f, 440f, 30f, TextStyleKind.SERIF_REGULAR)
        val p3Gold2 = makeLine("p3_g2", "Giai đoạn 2", 150f, 540f, 220f, 30f, TextStyleKind.SERIF_REGULAR)
        val p3Gold3 = makeLine("p3_g3", "50% ≤ FEV1 < 80% trị số lý thuyết", 460f, 540f, 480f, 30f, TextStyleKind.SERIF_REGULAR)
        val p3Table = TableStructure(
            id = "table_p2_0",
            boxPx = NormalizedRect(130f, 420f, 1300f, 820f),
            rowCount = 3,
            colCount = 2,
            horizontalLines = listOf(
                VectorLine(130f, 420f, 1300f, 420f),
                VectorLine(130f, 510f, 1300f, 510f),
                VectorLine(130f, 620f, 1300f, 620f),
                VectorLine(130f, 820f, 1300f, 820f)
            ),
            verticalLines = listOf(
                VectorLine(130f, 420f, 130f, 820f),
                VectorLine(430f, 420f, 430f, 820f),
                VectorLine(1300f, 420f, 1300f, 820f)
            ),
            cells = listOf(
                TableCell(0, 0, boxPx = NormalizedRect(130f, 420f, 430f, 510f), lines = listOf(p3Gold0)),
                TableCell(0, 1, boxPx = NormalizedRect(430f, 420f, 1300f, 510f), lines = listOf(p3Gold1)),
                TableCell(1, 0, boxPx = NormalizedRect(130f, 510f, 430f, 620f), lines = listOf(p3Gold2)),
                TableCell(1, 1, boxPx = NormalizedRect(430f, 510f, 1300f, 620f), lines = listOf(p3Gold3))
            ),
            readingOrder = 1
        )
        val p3 = PageAnalysisResult(
            pageIndex = 2,
            geometry = geomBase.copy(pageIndex = 2),
            imagePath = imgFile.absolutePath,
            lines = listOf(p3Text, p3Gold0, p3Gold1, p3Gold2, p3Gold3),
            regions = listOf(LayoutRegion("r_p2_0", LayoutRegionType.TITLE, p3Text.boxPx, 0, 0, listOf("p3_t0"))),
            tables = listOf(p3Table),
            diagrams = emptyList(),
            figures = emptyList(),
            averageConfidence = 0.96f
        )

        // Page 4: ACO Flowchart Diagram + Boxes + Arrows
        val p4BoxText = makeLine("p4_d0", "Tuổi ≥ 35", 620f, 880f, 190f, 30f, TextStyleKind.SERIF_BOLD)
        val p4Cap = makeLine("p4_c0", "Biểu đồ 1.2. Sơ đồ tiếp cận chẩn đoán ACO", 220f, 1780f, 960f, 32f, TextStyleKind.SERIF_BOLD)
        val p4Diagram = DiagramStructure(
            id = "diag_p3_0",
            boxPx = NormalizedRect(180f, 850f, 1240f, 1720f),
            boxes = listOf(DiagramBox("db_0", NormalizedRect(180f, 850f, 1240f, 1020f), listOf(p4BoxText))),
            connectors = listOf(
                VectorLine(180f, 850f, 1240f, 850f),
                VectorLine(710f, 1020f, 710f, 1100f, hasArrowEnd = true)
            ),
            readingOrder = 0
        )
        val p4 = PageAnalysisResult(
            pageIndex = 3,
            geometry = geomBase.copy(pageIndex = 3),
            imagePath = imgFile.absolutePath,
            lines = listOf(p4BoxText, p4Cap),
            regions = listOf(
                LayoutRegion("r_p3_0", LayoutRegionType.PARAGRAPH, p4BoxText.boxPx, 0, 0, listOf("p4_d0")),
                LayoutRegion("r_p3_1", LayoutRegionType.CAPTION, p4Cap.boxPx, 0, 1, listOf("p4_c0"))
            ),
            tables = emptyList(),
            diagrams = listOf(p4Diagram),
            figures = emptyList(),
            averageConfidence = 0.96f
        )

        // Page 5: Asthma Severity Table with multi-line cell
        val p5h0 = makeLine("p5_h0", "Biểu hiện", 140f, 260f, 220f, 30f, TextStyleKind.SERIF_BOLD)
        val p5c0 = makeLine("p5_c0", "Triệu chứng ban ngày", 140f, 360f, 240f, 30f, TextStyleKind.SERIF_REGULAR)
        val p5c1 = makeLine("p5_c1", "≤ 2 cơn/tuần", 440f, 360f, 240f, 30f, TextStyleKind.SERIF_REGULAR)
        val p5c2 = makeLine("p5_c2", "≥ 2 cơn/tuần, nhưng ít hơn 1 lần/ngày", 740f, 360f, 480f, 30f, TextStyleKind.SERIF_REGULAR)
        val p5Table = TableStructure(
            id = "table_p4_0",
            boxPx = NormalizedRect(120f, 240f, 1300f, 1120f),
            rowCount = 2,
            colCount = 3,
            horizontalLines = listOf(
                VectorLine(120f, 240f, 1300f, 240f),
                VectorLine(120f, 330f, 1300f, 330f),
                VectorLine(120f, 1120f, 1300f, 1120f)
            ),
            verticalLines = listOf(
                VectorLine(120f, 240f, 120f, 1120f),
                VectorLine(420f, 240f, 420f, 1120f),
                VectorLine(720f, 240f, 720f, 1120f),
                VectorLine(1300f, 240f, 1300f, 1120f)
            ),
            cells = listOf(
                TableCell(0, 0, boxPx = NormalizedRect(120f, 240f, 420f, 330f), lines = listOf(p5h0)),
                TableCell(1, 0, boxPx = NormalizedRect(120f, 330f, 420f, 1120f), lines = listOf(p5c0)),
                TableCell(1, 1, boxPx = NormalizedRect(420f, 330f, 720f, 1120f), lines = listOf(p5c1)),
                TableCell(1, 2, boxPx = NormalizedRect(720f, 330f, 1300f, 1120f), lines = listOf(p5c2))
            ),
            readingOrder = 0
        )
        val p5 = PageAnalysisResult(
            pageIndex = 4,
            geometry = geomBase.copy(pageIndex = 4),
            imagePath = imgFile.absolutePath,
            lines = listOf(p5h0, p5c0, p5c1, p5c2),
            regions = emptyList(),
            tables = listOf(p5Table),
            diagrams = emptyList(),
            figures = emptyList(),
            averageConfidence = 0.96f
        )

        return listOf(p1, p2, p3, p4, p5)
    }
}

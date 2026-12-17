package com.example.workers

import android.content.Context
import android.graphics.Bitmap
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.PageAnalysisResult
import com.example.core.PdfExportMode
import com.example.database.AppDatabase
import com.example.database.DocumentEntity
import com.example.database.DocumentRepository
import com.example.imageprocessing.ImagePreprocessor
import com.example.layout.LayoutAnalyzer
import com.example.ocr.MlKitOcrEngine
import com.example.ocr.OcrResultMerger
import com.example.ocr.TesseractOcrEngine
import com.example.pdfreader.PdfDocumentProcessor
import com.example.pdfrenderer.PdfPageRenderer
import com.example.repligo.RepliGoPdfBuilder
import com.example.textobjects.TextLineBuilder
import com.example.validation.PdfValidationEngine
import java.io.File

/**
 * Coordinates the full 12-stage RepliGo OCR PDF creation pipeline:
 * Inspect -> Render -> Preprocess -> Dual-Engine OCR & Merge -> Line/Word/Char Boxes ->
 * Table/Diagram/Figure/Column/ReadingOrder Analysis -> Persist to Room.
 */
class OcrPipelineCoordinator(private val context: Context) {

    private val pdfProcessor = PdfDocumentProcessor(context)
    private val pageRenderer = PdfPageRenderer(context)
    private val preprocessor = ImagePreprocessor()
    private val mlKitEngine = MlKitOcrEngine()
    private val tesseractEngine = TesseractOcrEngine(context)
    private val ocrMerger = OcrResultMerger()
    private val textLineBuilder = TextLineBuilder()
    private val layoutAnalyzer = LayoutAnalyzer()

    suspend fun processPdfDocument(
        docId: String,
        title: String,
        sourcePdfFile: File,
        onProgress: (step: String, currentPage: Int, totalPages: Int) -> Unit = { _, _, _ -> }
    ): List<PageAnalysisResult> {
        val inspection = pdfProcessor.inspectPdf(sourcePdfFile)
        val total = inspection.pageCount.coerceAtLeast(1)
        val results = mutableListOf<PageAnalysisResult>()
        val pagesDir = File(context.filesDir, "docs/$docId/pages").apply { mkdirs() }

        for (i in 0 until total) {
            onProgress("Rendering page ${i + 1}/$total", i + 1, total)
            val geom = inspection.pageGeometries[i]
            val outPng = File(pagesDir, "page_${i + 1}.png")
            val rawBmp: Bitmap = pageRenderer.renderPageToFile(sourcePdfFile, i, geom, outPng)

            onProgress("Preprocessing & detecting vectors (${i + 1}/$total)", i + 1, total)
            val pre = preprocessor.process(rawBmp)

            onProgress("Running Vietnamese OCR (${i + 1}/$total)", i + 1, total)
            val mlResult = mlKitEngine.recognize(pre.enhancedBitmap, i)
            val tessResult = if (tesseractEngine.isAvailable()) {
                tesseractEngine.recognize(pre.enhancedBitmap, i)
            } else {
                mlResult.copy(isAvailable = false, statusNote = "Tesseract model not installed")
            }
            val merged = if (tessResult.isAvailable && tessResult.lines.isNotEmpty()) {
                ocrMerger.merge(mlResult, tessResult)
            } else {
                mlResult
            }

            val refinedLines = textLineBuilder.buildLines(
                rawLines = merged.lines,
                verticalRuleLines = pre.verticalSegments,
                sourceBitmap = rawBmp,
                pageIndex = i
            )

            onProgress("Analyzing tables, diagrams & reading order (${i + 1}/$total)", i + 1, total)
            val analysis = layoutAnalyzer.analyzePage(
                pageIndex = i,
                geometry = geom.copy(imageWidthPx = rawBmp.width, imageHeightPx = rawBmp.height),
                imagePath = outPng.absolutePath,
                preprocessed = pre,
                ocrLines = refinedLines,
                engineSummary = merged.engineName,
                averageConfidence = merged.averageConfidence,
                sourceBitmap = rawBmp
            )

            pre.enhancedBitmap.recycle()
            rawBmp.recycle()
            results.add(analysis)
        }

        val avgConf = if (results.isNotEmpty()) {
            results.map { it.averageConfidence }.average().toFloat()
        } else 0f
        val repo = DocumentRepository(AppDatabase.getInstance(context).documentDao())
        repo.saveDocumentWithPages(
            DocumentEntity(
                id = docId,
                title = title,
                sourcePdfPath = sourcePdfFile.absolutePath,
                pageCount = results.size,
                averageConfidence = avgConf,
                status = "READY"
            ),
            results
        )
        return results
    }
}

class OcrPipelineWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val docId = inputData.getString(KEY_DOC_ID) ?: return Result.failure()
        val title = inputData.getString(KEY_TITLE) ?: "Scanned Document"
        val pdfPath = inputData.getString(KEY_PDF_PATH) ?: return Result.failure()
        val exportModeName = inputData.getString(KEY_EXPORT_MODE)

        return runCatching {
            val coordinator = OcrPipelineCoordinator(applicationContext)
            val pages = coordinator.processPdfDocument(docId, title, File(pdfPath)) { msg, cur, tot ->
                setProgressAsync(
                    workDataOf(
                        KEY_PROGRESS_MSG to msg,
                        KEY_CURRENT_PAGE to cur,
                        KEY_TOTAL_PAGES to tot
                    )
                )
            }

            if (exportModeName != null) {
                val mode = PdfExportMode.valueOf(exportModeName)
                val outFile = File(applicationContext.filesDir, "exports/${docId}_${mode.name}.pdf")
                val builder = RepliGoPdfBuilder(applicationContext)
                builder.buildPdf(pages, mode, outFile)
                val validation = PdfValidationEngine().validatePdf(outFile)
                val repo = DocumentRepository(AppDatabase.getInstance(applicationContext).documentDao())
                repo.recordExport(
                    docId,
                    title,
                    mode,
                    outFile.absolutePath,
                    validation.passedCompatibilityScorePct,
                    "Tables=${validation.totalTableBlocksDetected}, Graphics=${validation.totalGraphicBlocksDetected}"
                )
            }
            Result.success(workDataOf(KEY_DOC_ID to docId))
        }.getOrElse {
            Result.failure(workDataOf(KEY_PROGRESS_MSG to (it.message ?: "Worker failed")))
        }
    }

    companion object {
        const val KEY_DOC_ID = "doc_id"
        const val KEY_TITLE = "title"
        const val KEY_PDF_PATH = "pdf_path"
        const val KEY_EXPORT_MODE = "export_mode"
        const val KEY_PROGRESS_MSG = "progress_msg"
        const val KEY_CURRENT_PAGE = "current_page"
        const val KEY_TOTAL_PAGES = "total_pages"
    }
}

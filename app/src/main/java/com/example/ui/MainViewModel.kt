package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.core.LayoutRegionType
import com.example.core.OcrLineBox
import com.example.core.PageAnalysisResult
import com.example.core.PdfCoordinateMapper
import com.example.core.PdfExportMode
import com.example.database.AppDatabase
import com.example.database.DocumentEntity
import com.example.database.DocumentRepository
import com.example.database.ExportHistoryEntity
import com.example.ocr.TesseractOcrEngine
import com.example.ocr.VietnameseUnicodeNormalizer
import com.example.pdfreader.PdfDocumentProcessor
import com.example.repligo.RepliGoBlockerEngine
import com.example.repligo.RepliGoPdfBuilder
import com.example.repligo.RgFontObj
import com.example.repligo.RgImageObj
import com.example.repligo.RgPathObj
import com.example.repligo.RgRect
import com.example.repligo.RgReflowBlockObj
import com.example.repligo.RgTextObj
import com.example.tables.TableVectorBuilder
import com.example.textobjects.CharacterBoxBuilder
import com.example.validation.PdfValidationEngine
import com.example.validation.PdfValidationSummary
import com.example.workers.OcrPipelineCoordinator
import com.example.workers.OcrPipelineWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID

data class ProcessingBannerState(
    val isBusy: Boolean = false,
    val message: String = "",
    val currentPage: Int = 0,
    val totalPages: Int = 0
)

data class ReflowSimulationState(
    val viewportWidthDp: Float = 360f,
    val fontScale: Float = 1.0f,
    val blocks: List<RgReflowBlockObj> = emptyList(),
    val textBlocksCount: Int = 0,
    val tableBlocksCount: Int = 0,
    val graphicBlocksCount: Int = 0
)

data class MainUiState(
    val selectedDocumentId: String? = null,
    val selectedPageIndex: Int = 0,
    val pages: List<PageAnalysisResult> = emptyList(),
    val selectedMode: PdfExportMode = PdfExportMode.REPLIGO_REFERENCE_MATCHING,
    val lastExportedPdfPath: String? = null,
    val lastValidation: PdfValidationSummary? = null,
    val referenceValidation: PdfValidationSummary? = null,
    val tesseractStatus: String = "Checking...",
    val isDownloadingTessData: Boolean = false,
    val processing: ProcessingBannerState = ProcessingBannerState(),
    val statusSnackbar: String? = null,
    val reflowSimulation: ReflowSimulationState = ReflowSimulationState(),
    val capturedScanPaths: List<String> = emptyList()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = DocumentRepository(AppDatabase.getInstance(appContext).documentDao())
    private val pdfProcessor = PdfDocumentProcessor(appContext)
    private val coordinator = OcrPipelineCoordinator(appContext)
    private val pdfBuilder = RepliGoPdfBuilder(appContext)
    private val validationEngine = PdfValidationEngine()
    private val tesseractEngine = TesseractOcrEngine(appContext)
    private val charBoxBuilder = CharacterBoxBuilder()
    private val tableVectorBuilder = TableVectorBuilder()

    val documents: StateFlow<List<DocumentEntity>> = repository.allDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val exportHistory: StateFlow<List<ExportHistoryEntity>> = repository.exportHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        refreshTesseractStatus()
    }

    fun refreshTesseractStatus() {
        val spec = tesseractEngine.installedLanguageSpec()
        _uiState.update {
            it.copy(
                tesseractStatus = if (spec != null) {
                    "Tesseract ready ($spec)"
                } else {
                    "ML Kit active (Tap to install Tesseract vie+eng)"
                }
            )
        }
    }

    fun downloadTesseractTrainedData() {
        if (_uiState.value.isDownloadingTessData) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDownloadingTessData = true, statusSnackbar = "Downloading vie+eng traineddata...") }
            val res = tesseractEngine.downloadDefaultTrainedData()
            _uiState.update {
                it.copy(
                    isDownloadingTessData = false,
                    statusSnackbar = res.fold(
                        onSuccess = { "Tesseract Vietnamese & English models installed" },
                        onFailure = { err -> "Download failed: ${err.message}" }
                    )
                )
            }
            refreshTesseractStatus()
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(statusSnackbar = null) }
    }

    fun importPdfFromUri(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val docId = "doc_${UUID.randomUUID().toString().take(8)}"
            val localPdf = File(appContext.filesDir, "docs/$docId/source.pdf")
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Importing PDF...", 0, 1))
            }
            runCatching {
                pdfProcessor.copyUriToLocalFile(uri, localPdf)
                val pages = coordinator.processPdfDocument(docId, displayName, localPdf) { msg, cur, tot ->
                    _uiState.update {
                        it.copy(processing = ProcessingBannerState(true, msg, cur, tot))
                    }
                }
                selectLoadedDocument(docId, pages)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Import failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun importImagesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val docId = "img_${UUID.randomUUID().toString().take(8)}"
            val localPdf = File(appContext.filesDir, "docs/$docId/source.pdf")
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Combining ${uris.size} scanned images...", 0, uris.size))
            }
            runCatching {
                pdfProcessor.createPdfFromImages(uris, localPdf)
                val pages = coordinator.processPdfDocument(docId, "Scanned Images (${uris.size}p)", localPdf) { msg, cur, tot ->
                    _uiState.update {
                        it.copy(processing = ProcessingBannerState(true, msg, cur, tot))
                    }
                }
                selectLoadedDocument(docId, pages)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Image OCR failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun addCapturedCameraImage(file: File) {
        _uiState.update { it.copy(capturedScanPaths = it.capturedScanPaths + file.absolutePath) }
    }

    fun processCapturedCameraBatch() {
        val paths = _uiState.value.capturedScanPaths
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val docId = "cam_${UUID.randomUUID().toString().take(8)}"
            val localPdf = File(appContext.filesDir, "docs/$docId/source.pdf")
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Building PDF from ${paths.size} camera captures...", 0, paths.size))
            }
            runCatching {
                pdfProcessor.createPdfFromBitmapFiles(paths.map { File(it) }, localPdf)
                val pages = coordinator.processPdfDocument(docId, "Camera Scan (${paths.size}p)", localPdf) { msg, cur, tot ->
                    _uiState.update {
                        it.copy(processing = ProcessingBannerState(true, msg, cur, tot))
                    }
                }
                _uiState.update { it.copy(capturedScanPaths = emptyList()) }
                selectLoadedDocument(docId, pages)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Camera scan failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun runReferenceFixturePipeline() {
        viewModelScope.launch {
            val docId = "ref_fixture_5p"
            val localPdf = File(appContext.filesDir, "docs/$docId/source.pdf")
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Loading 5-page Reference Scan...", 0, 5))
            }
            runCatching {
                pdfProcessor.copyAssetToLocalFile("fixtures/pdf_scan_reference.pdf", localPdf)
                val pages = coordinator.processPdfDocument(docId, "PDF Scan.pdf (5-Page Fixture)", localPdf) { msg, cur, tot ->
                    _uiState.update {
                        it.copy(processing = ProcessingBannerState(true, msg, cur, tot))
                    }
                }
                selectLoadedDocument(docId, pages)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Fixture failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun openDocument(docId: String) {
        viewModelScope.launch {
            val pages = repository.loadPages(docId)
            selectLoadedDocument(docId, pages)
        }
    }

    fun deleteDocument(docId: String) {
        viewModelScope.launch {
            repository.deleteDocument(docId)
            if (_uiState.value.selectedDocumentId == docId) {
                _uiState.update { it.copy(selectedDocumentId = null, pages = emptyList()) }
            }
        }
    }

    private fun selectLoadedDocument(docId: String, pages: List<PageAnalysisResult>) {
        _uiState.update {
            it.copy(
                selectedDocumentId = docId,
                selectedPageIndex = 0,
                pages = pages,
                processing = ProcessingBannerState(false),
                lastValidation = null,
                statusSnackbar = "Loaded ${pages.size} pages ready for RepliGo inspection"
            )
        }
        recomputeReflowSimulation()
    }

    fun selectPage(index: Int) {
        val pages = _uiState.value.pages
        if (index in pages.indices) {
            _uiState.update { it.copy(selectedPageIndex = index) }
            recomputeReflowSimulation()
        }
    }

    fun selectExportMode(mode: PdfExportMode) {
        _uiState.update { it.copy(selectedMode = mode) }
    }

    fun updateOcrLineText(pageIndex: Int, lineId: String, newTextRaw: String) {
        val pages = _uiState.value.pages.toMutableList()
        val page = pages.getOrNull(pageIndex) ?: return
        val normalized = VietnameseUnicodeNormalizer.normalizeNfc(newTextRaw)
        if (normalized.isEmpty()) return

        val updatedLines = page.lines.map { line ->
            if (line.id != lineId) line
            else rebuildLineWords(line, normalized)
        }
        val updatedPage = page.copy(lines = updatedLines)
        pages[pageIndex] = updatedPage
        persistPageEdit(pages, updatedPage)
    }

    fun cycleRegionType(pageIndex: Int, regionId: String) {
        val pages = _uiState.value.pages.toMutableList()
        val page = pages.getOrNull(pageIndex) ?: return
        val order = listOf(
            LayoutRegionType.PARAGRAPH,
            LayoutRegionType.TITLE,
            LayoutRegionType.LIST_ITEM,
            LayoutRegionType.CAPTION,
            LayoutRegionType.HEADER,
            LayoutRegionType.FOOTER
        )
        val updatedRegions = page.regions.map { reg ->
            if (reg.id != regionId) reg
            else {
                val next = order[(order.indexOf(reg.type) + 1) % order.size]
                reg.copy(type = next)
            }
        }
        val updatedPage = page.copy(regions = updatedRegions)
        pages[pageIndex] = updatedPage
        persistPageEdit(pages, updatedPage)
    }

    fun moveRegionReadingOrder(pageIndex: Int, regionId: String, delta: Int) {
        val pages = _uiState.value.pages.toMutableList()
        val page = pages.getOrNull(pageIndex) ?: return
        val sorted = page.regions.sortedBy { it.readingOrder }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == regionId }
        val target = (idx + delta).coerceIn(0, sorted.lastIndex)
        if (idx < 0 || idx == target) return
        val item = sorted.removeAt(idx)
        sorted.add(target, item)
        val reindexed = sorted.mapIndexed { i, r -> r.copy(readingOrder = i) }
        val updatedPage = page.copy(regions = reindexed)
        pages[pageIndex] = updatedPage
        persistPageEdit(pages, updatedPage)
    }

    fun removeTable(pageIndex: Int, tableId: String) {
        val pages = _uiState.value.pages.toMutableList()
        val page = pages.getOrNull(pageIndex) ?: return
        val updatedPage = page.copy(tables = page.tables.filterNot { it.id == tableId })
        pages[pageIndex] = updatedPage
        persistPageEdit(pages, updatedPage)
    }

    fun removeFigure(pageIndex: Int, figureId: String) {
        val pages = _uiState.value.pages.toMutableList()
        val page = pages.getOrNull(pageIndex) ?: return
        val updatedPage = page.copy(figures = page.figures.filterNot { it.id == figureId })
        pages[pageIndex] = updatedPage
        persistPageEdit(pages, updatedPage)
    }

    private fun rebuildLineWords(line: OcrLineBox, newText: String): OcrLineBox {
        val tokens = newText.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return line
        val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1)
        val totalW = line.boxPx.width.coerceAtLeast(20f)
        val spaceW = (line.fontSizePx * 0.28f).coerceAtLeast(4f)
        val usableW = (totalW - spaceW * (tokens.size - 1)).coerceAtLeast(totalW * 0.6f)
        var curX = line.boxPx.left
        val newWords = tokens.map { tok ->
            val wWidth = usableW * (tok.length.toFloat() / totalChars)
            val wRect = line.boxPx.copy(left = curX, right = curX + wWidth)
            curX += wWidth + spaceW
            com.example.core.OcrWordBox(
                text = tok,
                chars = charBoxBuilder.buildCharsForWord(tok, wRect, line.baselinePx, 1.0f),
                boxPx = wRect,
                baselinePx = line.baselinePx,
                fontSizePx = line.fontSizePx,
                confidence = 1.0f,
                style = line.style
            )
        }
        return line.copy(text = newText, words = newWords, confidence = 1.0f)
    }

    private fun persistPageEdit(pages: List<PageAnalysisResult>, updatedPage: PageAnalysisResult) {
        _uiState.update { it.copy(pages = pages) }
        recomputeReflowSimulation()
        val docId = _uiState.value.selectedDocumentId ?: return
        viewModelScope.launch {
            repository.updateSinglePage(docId, updatedPage)
        }
    }

    fun updateReflowPreviewParams(widthDp: Float, fontScale: Float) {
        _uiState.update {
            it.copy(
                reflowSimulation = it.reflowSimulation.copy(
                    viewportWidthDp = widthDp,
                    fontScale = fontScale
                )
            )
        }
        recomputeReflowSimulation()
    }

    private fun recomputeReflowSimulation() {
        val state = _uiState.value
        val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
        val mapper = PdfCoordinateMapper(page.geometry)
        val pageW300 = ((page.geometry.pdfWidthPts * 300f) / 72f).toInt().coerceAtLeast(100)
        val pageH300 = ((page.geometry.pdfHeightPts * 300f) / 72f).toInt().coerceAtLeast(100)
        val blocker = RepliGoBlockerEngine(pageW300, pageH300)

        val isHidden = state.selectedMode != PdfExportMode.REPLIGO_REFERENCE_MATCHING
        blocker.addImage(RgImageObj(RgRect(0, 0, pageW300, pageH300), "Im0"))

        if (state.selectedMode != PdfExportMode.SEARCHABLE_STANDARD) {
            for (fig in page.figures) {
                val pdfR = mapper.ocrRectToPdfRect(fig.boxPx)
                val x = mapper.pdfPtsToRepliGo300DpiX(pdfR.left)
                val y = mapper.pdfPtsToRepliGo300DpiY(pdfR.bottom)
                val w = (mapper.pdfPtsToRepliGo300DpiX(pdfR.right) - x).coerceAtLeast(10)
                val h = (mapper.pdfPtsToRepliGo300DpiY(pdfR.top) - y).coerceAtLeast(10)
                blocker.addImage(RgImageObj(RgRect(x, y, w, h), fig.id))
            }
            for (tbl in page.tables) {
                for (vec in tableVectorBuilder.buildConnectedGridVectors(tbl)) {
                    val x1 = mapper.pdfPtsToRepliGo300DpiX(mapper.ocrXToPdf(minOf(vec.x1Px, vec.x2Px)))
                    val x2 = mapper.pdfPtsToRepliGo300DpiX(mapper.ocrXToPdf(maxOf(vec.x1Px, vec.x2Px)))
                    val y1 = mapper.pdfPtsToRepliGo300DpiY(mapper.ocrYToPdf(minOf(vec.y1Px, vec.y2Px)))
                    val y2 = mapper.pdfPtsToRepliGo300DpiY(mapper.ocrYToPdf(maxOf(vec.y1Px, vec.y2Px)))
                    blocker.addPath(RgPathObj(RgRect(x1, y1, (x2 - x1).coerceAtLeast(2), (y2 - y1).coerceAtLeast(2))))
                }
            }
        }

        for (line in page.lines) {
            for (word in line.words) {
                val t = word.text
                if (t.isEmpty()) continue
                val fontPts = mapper.fontSizePxToPdfPts(word.fontSizePx)
                val font300 = ((fontPts * 300f) / 72f).toInt().coerceAtLeast(12)
                val xyPts = IntArray(t.length * 2)
                val glyphs = CharArray(t.length)
                val baseY300 = mapper.pdfPtsToRepliGo300DpiY(mapper.ocrYToPdf(word.baselinePx, word.boxPx.left))
                for (i in t.indices) {
                    val ch = word.chars.getOrNull(i)
                    val cxPx = ch?.boxPx?.left ?: (word.boxPx.left + i * (word.boxPx.width / t.length))
                    xyPts[i * 2] = mapper.pdfPtsToRepliGo300DpiX(mapper.ocrXToPdf(cxPx, word.baselinePx))
                    xyPts[i * 2 + 1] = baseY300
                    glyphs[i] = t[i]
                }
                val xEnd = mapper.pdfPtsToRepliGo300DpiX(mapper.ocrXToPdf(word.boxPx.right, word.baselinePx))
                val isBold = line.style.name.contains("BOLD")
                val isItalic = line.style.name.contains("ITALIC")
                val rgFont = RgFontObj(
                    fontSize = font300,
                    color = line.textColorRgb,
                    isBold = isBold,
                    isItalic = isItalic,
                    isSerif = true,
                    isFilled = !isHidden,
                    isStroked = false,
                    textRenderMode = if (isHidden) 3 else 0
                )
                blocker.addTextObj(
                    RgTextObj(
                        text = t,
                        glyphs = glyphs,
                        xyUserPts = xyPts,
                        userBBox = RgRect(xyPts[0], baseY300 - font300, (xEnd - xyPts[0]).coerceAtLeast(4), (font300 * 4) / 3),
                        fontObj = rgFont
                    )
                )
            }
        }

        blocker.makeBlocks()
        val viewportPx300 = (state.reflowSimulation.viewportWidthDp * 3.0f).toInt().coerceIn(720, 2200)
        val reflow = blocker.makeReflowBlocks(viewportPx300, marginPx = 28, fontScale = state.reflowSimulation.fontScale)
        _uiState.update {
            it.copy(
                reflowSimulation = it.reflowSimulation.copy(
                    blocks = reflow,
                    textBlocksCount = blocker.blocks.count { b -> b.type == 1 },
                    tableBlocksCount = blocker.blocks.count { b -> b.type == 3 },
                    graphicBlocksCount = blocker.blocks.count { b -> b.type == 2 }
                )
            )
        }
    }

    fun exportAndValidateCurrentDocument() {
        val state = _uiState.value
        val docId = state.selectedDocumentId ?: return
        val pages = state.pages
        if (pages.isEmpty()) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Generating ${state.selectedMode.displayName}...", 0, pages.size))
            }
            runCatching {
                val outFile = File(appContext.filesDir, "exports/${docId}_${state.selectedMode.name}.pdf")
                pdfBuilder.buildPdf(pages, state.selectedMode, outFile) { cur, tot ->
                    _uiState.update {
                        it.copy(processing = ProcessingBannerState(true, "Writing PDF page $cur/$tot", cur, tot))
                    }
                }
                _uiState.update {
                    it.copy(processing = ProcessingBannerState(true, "Running RepliGo compatibility validator...", pages.size, pages.size))
                }
                val summary = validationEngine.validatePdf(outFile)
                val title = documents.value.firstOrNull { it.id == docId }?.title ?: docId
                repository.recordExport(
                    documentId = docId,
                    documentTitle = title,
                    mode = state.selectedMode,
                    outputPdfPath = outFile.absolutePath,
                    scorePct = summary.passedCompatibilityScorePct,
                    summaryNote = "Score ${summary.passedCompatibilityScorePct}% | Tables=${summary.totalTableBlocksDetected} | Graphics=${summary.totalGraphicBlocksDetected}"
                )
                _uiState.update {
                    it.copy(
                        lastExportedPdfPath = outFile.absolutePath,
                        lastValidation = summary,
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Exported & verified: ${summary.passedCompatibilityScorePct}% RepliGo compatibility"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Export failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun validateReferenceRepliGoPdf() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(processing = ProcessingBannerState(true, "Analyzing reference PDF Scan OCR RepliGo.pdf...", 1, 1))
            }
            runCatching {
                val refFile = File(appContext.filesDir, "fixtures/pdf_scan_ocr_repligo_reference.pdf")
                pdfProcessor.copyAssetToLocalFile("fixtures/pdf_scan_ocr_repligo_reference.pdf", refFile)
                val summary = validationEngine.validatePdf(refFile)
                _uiState.update {
                    it.copy(
                        referenceValidation = summary,
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Reference PDF baseline: ${summary.totalTableBlocksDetected} table blocks, ${summary.totalGraphicBlocksDetected} graphics"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        processing = ProcessingBannerState(false),
                        statusSnackbar = "Reference audit failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun enqueueBackgroundExportWork() {
        val docId = _uiState.value.selectedDocumentId ?: return
        val doc = documents.value.firstOrNull { it.id == docId } ?: return
        val req = OneTimeWorkRequestBuilder<OcrPipelineWorker>()
            .setInputData(
                workDataOf(
                    OcrPipelineWorker.KEY_DOC_ID to doc.id,
                    OcrPipelineWorker.KEY_TITLE to doc.title,
                    OcrPipelineWorker.KEY_PDF_PATH to doc.sourcePdfPath,
                    OcrPipelineWorker.KEY_EXPORT_MODE to _uiState.value.selectedMode.name
                )
            )
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            "ocr_export_${doc.id}",
            ExistingWorkPolicy.REPLACE,
            req
        )
        _uiState.update { it.copy(statusSnackbar = "Queued background WorkManager export") }
    }

    suspend fun copyExportedPdfToUri(targetUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val path = _uiState.value.lastExportedPdfPath ?: return@withContext false
        val src = File(path)
        if (!src.exists()) return@withContext false
        runCatching {
            appContext.contentResolver.openOutputStream(targetUri)?.use { out ->
                FileInputStream(src).use { input -> input.copyTo(out) }
            }
            true
        }.getOrDefault(false)
    }
}

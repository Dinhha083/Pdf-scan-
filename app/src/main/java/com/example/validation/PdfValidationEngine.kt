package com.example.validation

import com.example.core.PdfExportMode
import com.example.ocr.VietnameseUnicodeNormalizer
import com.example.repligo.RepliGoBlockerEngine
import com.example.repligo.RgFontObj
import com.example.repligo.RgImageObj
import com.example.repligo.RgPathObj
import com.example.repligo.RgRect
import com.example.repligo.RgTextObj
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer

data class PageCompatibilityReport(
    val pageIndex: Int,
    val widthPts: Float,
    val heightPts: Float,
    val extractedCharCount: Int,
    val vietnameseDiacriticsCount: Int,
    val replacementCharCount: Int,
    val isNfcNormalized: Boolean,
    val type0FontCount: Int,
    val identityHCount: Int,
    val toUnicodeCount: Int,
    val vectorStrokeCount: Int,
    val imageXObjectCount: Int,
    val textRenderModesFound: Set<Int>,
    val simulatedTextBlocks: Int,
    val simulatedTableBlocks: Int,
    val simulatedGraphicBlocks: Int,
    val reflowLinesAtNarrowPhone: Int,
    val reflowLinesAtWideTablet: Int,
    val reflowWrapsCorrectly: Boolean,
    val bHasHiddenText: Boolean
)

data class PdfValidationSummary(
    val pdfFileName: String,
    val pageCount: Int,
    val hasBlankPages: Boolean,
    val allPagesHaveType0IdentityH: Boolean,
    val allPagesHaveToUnicode: Boolean,
    val zeroReplacementChars: Boolean,
    val allPagesNfcNormalized: Boolean,
    val totalTableBlocksDetected: Int,
    val totalGraphicBlocksDetected: Int,
    val totalTextBlocksDetected: Int,
    val reflowRespondsToWidth: Boolean,
    val pageReports: List<PageCompatibilityReport>,
    val passedCompatibilityScorePct: Int,
    val diagnosticNotes: List<String>
)

/**
 * Validates generated PDFs end-to-end by parsing the written PDF streams, fonts, ToUnicode CMaps,
 * vector paths, and image XObjects, and running them through `RepliGoBlockerEngine` to verify
 * Blocker segmentation and Reflow wrapping behavior.
 */
class PdfValidationEngine {

    suspend fun validatePdf(pdfFile: File): PdfValidationSummary = withContext(Dispatchers.IO) {
        PDDocument.load(pdfFile).use { doc ->
            val pageReports = mutableListOf<PageCompatibilityReport>()
            val notes = mutableListOf<String>()

            for (pageIdx in 0 until doc.numberOfPages) {
                val page = doc.getPage(pageIdx)
                val crop = page.cropBox ?: page.mediaBox
                val pageW300 = ((crop.width * 300f) / 72f).toInt().coerceAtLeast(100)
                val pageH300 = ((crop.height * 300f) / 72f).toInt().coerceAtLeast(100)

                // 1. Inspect Font dictionaries (Type0, Identity-H, ToUnicode)
                var type0Count = 0
                var identityHCount = 0
                var toUnicodeCount = 0
                val resources = page.resources
                if (resources != null) {
                    for (fname in resources.fontNames) {
                        val f = runCatching { resources.getFont(fname) }.getOrNull() ?: continue
                        val dict = f.cosObject
                        if (f is PDType0Font || dict.getNameAsString(COSName.SUBTYPE) == "Type0") {
                            type0Count++
                        }
                        if (dict.getNameAsString(COSName.ENCODING) == "Identity-H") {
                            identityHCount++
                        }
                        if (dict.containsKey(COSName.TO_UNICODE)) {
                            toUnicodeCount++
                        }
                    }
                }

                // 2. Inspect Image XObjects
                var imgXObjCount = 0
                val blocker = RepliGoBlockerEngine(pageW300, pageH300)
                if (resources != null) {
                    for (xname in resources.xObjectNames) {
                        val xo = runCatching { resources.getXObject(xname) }.getOrNull()
                        if (xo is PDImageXObject) {
                            imgXObjCount++
                        }
                    }
                }

                // 3. Parse content stream for vector strokes (m ... l S), Do images, and Tr modes
                var strokeCount = 0
                val renderModes = mutableSetOf<Int>()
                val parser = PDFStreamParser(page)
                parser.parse()
                val tokens = parser.tokens
                val numStack = mutableListOf<Float>()
                var curMoveX = 0f
                var curMoveY = 0f
                var curLineX = 0f
                var curLineY = 0f
                var hasPathLine = false
                var ctmA = 1f; var ctmD = 1f; var ctmE = 0f; var ctmF = 0f
                val ctmStack = ArrayDeque<FloatArray>()

                for (tok in tokens) {
                    when (tok) {
                        is COSNumber -> numStack.add(tok.floatValue())
                        is Operator -> {
                            when (tok.name) {
                                "q" -> ctmStack.addLast(floatArrayOf(ctmA, ctmD, ctmE, ctmF))
                                "Q" -> if (ctmStack.isNotEmpty()) {
                                    val s = ctmStack.removeLast()
                                    ctmA = s[0]; ctmD = s[1]; ctmE = s[2]; ctmF = s[3]
                                }
                                "cm" -> if (numStack.size >= 6) {
                                    val f = numStack.removeAt(numStack.lastIndex)
                                    val e = numStack.removeAt(numStack.lastIndex)
                                    val d = numStack.removeAt(numStack.lastIndex)
                                    numStack.removeAt(numStack.lastIndex)
                                    numStack.removeAt(numStack.lastIndex)
                                    val a = numStack.removeAt(numStack.lastIndex)
                                    ctmA = a; ctmD = d; ctmE = e; ctmF = f
                                }
                                "Do" -> {
                                    // Map drawn image box into 300 DPI RepliGo coordinates
                                    val x300 = ((ctmE - crop.lowerLeftX) * 300f / 72f).toInt()
                                    val yTop300 = ((crop.upperRightY - (ctmF + ctmD)) * 300f / 72f).toInt()
                                    val w300 = (kotlin.math.abs(ctmA) * 300f / 72f).toInt().coerceAtLeast(1)
                                    val h300 = (kotlin.math.abs(ctmD) * 300f / 72f).toInt().coerceAtLeast(1)
                                    blocker.addImage(RgImageObj(RgRect(x300, yTop300, w300, h300)))
                                }
                                "m" -> if (numStack.size >= 2) {
                                    curMoveY = numStack.removeAt(numStack.lastIndex)
                                    curMoveX = numStack.removeAt(numStack.lastIndex)
                                    hasPathLine = false
                                }
                                "l" -> if (numStack.size >= 2) {
                                    curLineY = numStack.removeAt(numStack.lastIndex)
                                    curLineX = numStack.removeAt(numStack.lastIndex)
                                    hasPathLine = true
                                }
                                "S", "s", "B", "b" -> {
                                    if (hasPathLine) {
                                        strokeCount++
                                        val px1 = curMoveX * ctmA + ctmE
                                        val py1 = curMoveY * ctmD + ctmF
                                        val px2 = curLineX * ctmA + ctmE
                                        val py2 = curLineY * ctmD + ctmF
                                        val xMin = ((minOf(px1, px2) - crop.lowerLeftX) * 300f / 72f).toInt()
                                        val xMax = ((maxOf(px1, px2) - crop.lowerLeftX) * 300f / 72f).toInt()
                                        val yMin = ((crop.upperRightY - maxOf(py1, py2)) * 300f / 72f).toInt()
                                        val yMax = ((crop.upperRightY - minOf(py1, py2)) * 300f / 72f).toInt()
                                        blocker.addPath(
                                            RgPathObj(
                                                RgRect(
                                                    xMin,
                                                    yMin,
                                                    (xMax - xMin).coerceAtLeast(2),
                                                    (yMax - yMin).coerceAtLeast(2)
                                                )
                                            )
                                        )
                                        hasPathLine = false
                                    }
                                }
                                "Tr" -> if (numStack.isNotEmpty()) {
                                    renderModes.add(numStack.last().toInt())
                                }
                            }
                            numStack.clear()
                        }
                        is COSBase -> {
                            if (tok !is COSName && tok !is COSString) numStack.clear()
                        }
                    }
                }
                if (renderModes.isEmpty()) renderModes.add(0)

                // 4. Extract positioned text via custom PDFTextStripper and feed into RepliGoBlockerEngine
                val collectedPositions = mutableListOf<List<TextPosition>>()
                val stripper = object : PDFTextStripper() {
                    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                        if (textPositions.isNotEmpty()) {
                            collectedPositions.add(textPositions.toList())
                        }
                        super.writeString(text, textPositions)
                    }
                }
                stripper.startPage = pageIdx + 1
                stripper.endPage = pageIdx + 1
                val extractedText = stripper.getText(doc)

                val dominantTr = if (renderModes.contains(3) && !renderModes.contains(0)) 3 else 0
                val isFilled = dominantTr != 3

                for (posList in collectedPositions) {
                    val runStr = buildString { posList.forEach { append(it.unicode) } }
                    if (runStr.isBlank()) continue
                    val first = posList.first()
                    val last = posList.last()
                    val fontSize300 = ((first.fontSizeInPt * 300f) / 72f).toInt().coerceAtLeast(12)
                    val xyPts = IntArray(posList.size * 2)
                    val glyphs = CharArray(posList.size)
                    for (k in posList.indices) {
                        val tp = posList[k]
                        xyPts[k * 2] = ((tp.xDirAdj * 300f) / 72f).toInt()
                        xyPts[k * 2 + 1] = ((tp.yDirAdj * 300f) / 72f).toInt()
                        glyphs[k] = tp.unicode.firstOrNull() ?: ' '
                    }
                    val x0 = xyPts[0]
                    val xEnd = (((last.xDirAdj + last.widthDirAdj) * 300f) / 72f).toInt().coerceAtLeast(x0 + 4)
                    val baseY = xyPts[1]
                    val fontName = first.font?.name?.lowercase().orEmpty()
                    val rgFont = RgFontObj(
                        fontSize = fontSize300,
                        color = 0xFF000000.toInt(),
                        isBold = "bold" in fontName,
                        isItalic = "italic" in fontName,
                        isSerif = "serif" in fontName,
                        isFilled = isFilled,
                        isStroked = false,
                        textRenderMode = dominantTr
                    )
                    blocker.addTextObj(
                        RgTextObj(
                            text = runStr,
                            glyphs = glyphs,
                            xyUserPts = xyPts,
                            userBBox = RgRect(x0, baseY - fontSize300, (xEnd - x0).coerceAtLeast(2), (fontSize300 * 4) / 3),
                            fontObj = rgFont
                        )
                    )
                }

                blocker.makeBlocks()
                val textBlocks = blocker.blocks.count { it.type == 1 }
                val graphicBlocks = blocker.blocks.count { it.type == 2 }
                val tableBlocks = blocker.blocks.count { it.type == 3 }

                val narrowReflow = blocker.makeReflowBlocks(viewportWidthPx = 980, marginPx = 24, fontScale = 1.0f)
                    .sumOf { it.reflowLines.size }
                val wideReflow = blocker.makeReflowBlocks(viewportWidthPx = 1900, marginPx = 24, fontScale = 1.0f)
                    .sumOf { it.reflowLines.size }

                val replacementCount = extractedText.count { it == '\uFFFD' }
                val isNfc = Normalizer.isNormalized(extractedText, Normalizer.Form.NFC)
                val diacritics = VietnameseUnicodeNormalizer.countVietnameseDiacritics(extractedText)

                pageReports.add(
                    PageCompatibilityReport(
                        pageIndex = pageIdx,
                        widthPts = crop.width,
                        heightPts = crop.height,
                        extractedCharCount = extractedText.trim().length,
                        vietnameseDiacriticsCount = diacritics,
                        replacementCharCount = replacementCount,
                        isNfcNormalized = isNfc,
                        type0FontCount = type0Count,
                        identityHCount = identityHCount,
                        toUnicodeCount = toUnicodeCount,
                        vectorStrokeCount = strokeCount,
                        imageXObjectCount = imgXObjCount,
                        textRenderModesFound = renderModes,
                        simulatedTextBlocks = textBlocks,
                        simulatedTableBlocks = tableBlocks,
                        simulatedGraphicBlocks = graphicBlocks,
                        reflowLinesAtNarrowPhone = narrowReflow,
                        reflowLinesAtWideTablet = wideReflow,
                        reflowWrapsCorrectly = narrowReflow >= wideReflow && (narrowReflow > 0 || tableBlocks > 0),
                        bHasHiddenText = blocker.bHasHiddenText
                    )
                )
            }

            val hasBlank = pageReports.any { it.extractedCharCount == 0 && it.imageXObjectCount == 0 }
            val allType0 = pageReports.all { it.type0FontCount > 0 && it.identityHCount > 0 }
            val allToUnicode = pageReports.all { it.toUnicodeCount > 0 }
            val zeroRepl = pageReports.all { it.replacementCharCount == 0 }
            val allNfc = pageReports.all { it.isNfcNormalized }
            val wraps = pageReports.all { it.reflowWrapsCorrectly }

            if (!allType0) notes.add("Some pages lack Type0 Identity-H fonts.")
            if (!allToUnicode) notes.add("Some pages lack ToUnicode CMap.")
            if (!zeroRepl) notes.add("Found U+FFFD replacement characters.")
            if (!allNfc) notes.add("Text is not strictly NFC normalized.")
            if (wraps) notes.add("Reflow line count adapts across narrow (980px) vs wide (1900px) widths.")

            var score = 0
            if (doc.numberOfPages > 0 && !hasBlank) score += 20
            if (allType0) score += 20
            if (allToUnicode) score += 20
            if (zeroRepl && allNfc) score += 20
            if (wraps) score += 20

            PdfValidationSummary(
                pdfFileName = pdfFile.name,
                pageCount = doc.numberOfPages,
                hasBlankPages = hasBlank,
                allPagesHaveType0IdentityH = allType0,
                allPagesHaveToUnicode = allToUnicode,
                zeroReplacementChars = zeroRepl,
                allPagesNfcNormalized = allNfc,
                totalTableBlocksDetected = pageReports.sumOf { it.simulatedTableBlocks },
                totalGraphicBlocksDetected = pageReports.sumOf { it.simulatedGraphicBlocks },
                totalTextBlocksDetected = pageReports.sumOf { it.simulatedTextBlocks },
                reflowRespondsToWidth = wraps,
                pageReports = pageReports,
                passedCompatibilityScorePct = score,
                diagnosticNotes = notes
            )
        }
    }
}

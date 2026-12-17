package com.example.repligo

import android.graphics.Color
import com.example.core.OcrLineBox
import com.example.core.PdfCoordinateMapper
import com.example.core.PdfExportMode
import com.example.fontengine.FontEngine
import com.example.ocr.VietnameseUnicodeNormalizer
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix

/**
 * Emits PDF text runs (`BT ... Tf ... rg ... Tm ... Tj ... ET`) ordered by reading order
 * and positioned word-by-word so RepliGo's `RenderOutputDev.drawChar()` and `Blocker.addTextObj()`
 * reconstruct exact `CharObj -> WordObj -> TextLineObj` coordinates and Vietnamese NFC Unicode.
 */
class RepliGoTextObjectBuilder {

    fun writeLine(
        cs: PDPageContentStream,
        line: OcrLineBox,
        mapper: PdfCoordinateMapper,
        fonts: FontEngine.LoadedFontBundle,
        mode: PdfExportMode
    ) {
        val words = line.words
        if (words.isEmpty()) return

        val renderingMode = when (mode) {
            PdfExportMode.REPLIGO_REFERENCE_MATCHING -> RenderingMode.FILL // Tr 0
            PdfExportMode.REPLIGO_REFLOW_FIRST -> RenderingMode.NEITHER    // Tr 3
            PdfExportMode.SEARCHABLE_STANDARD -> RenderingMode.NEITHER     // Tr 3
        }

        val fontSizePts = mapper.fontSizePxToPdfPts(line.fontSizePx)
        val r = Color.red(line.textColorRgb) / 255f
        val g = Color.green(line.textColorRgb) / 255f
        val b = Color.blue(line.textColorRgb) / 255f

        cs.beginText()
        cs.setRenderingMode(renderingMode)
        if (mode == PdfExportMode.REPLIGO_REFERENCE_MATCHING) {
            cs.setNonStrokingColor(r, g, b)
        }

        for (word in words) {
            val cleanWord = VietnameseUnicodeNormalizer.normalizeNfc(word.text)
            if (cleanWord.isEmpty()) continue
            val font = fonts.resolveFont(word.style, cleanWord)
            val safeWord = fonts.filterEncodable(font, cleanWord)
            if (safeWord.isEmpty()) continue

            val xPdf = mapper.ocrXToPdf(word.boxPx.left, word.baselinePx)
            val baselinePdf = mapper.ocrYToPdf(word.baselinePx, word.boxPx.left)

            val targetWidthPts = mapper.ocrDeltaXPts(word.boxPx.width).coerceAtLeast(1f)
            val naturalWidthPts = runCatching {
                (font.getStringWidth(safeWord) / 1000f) * fontSizePts
            }.getOrDefault(targetWidthPts).coerceAtLeast(1f)

            val hScalePct = ((targetWidthPts / naturalWidthPts) * 100f).coerceIn(72f, 132f)

            cs.setFont(font, fontSizePts)
            cs.setHorizontalScaling(hScalePct)
            cs.setTextMatrix(Matrix.getTranslateInstance(xPdf, baselinePdf))
            cs.showText(safeWord)
        }

        cs.setHorizontalScaling(100f)
        cs.endText()
    }
}

package com.example.fontengine

import android.content.Context
import com.example.core.TextStyleKind
import com.example.ocr.VietnameseUnicodeNormalizer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font

/**
 * Loads embedded Type0 CID Identity-H TrueType fonts with full Vietnamese Unicode coverage
 * and ToUnicode CMap support via Apache PDFBox Android.
 */
class FontEngine(private val context: Context) {

    class LoadedFontBundle(
        val serifRegular: PDType0Font,
        val serifBold: PDType0Font,
        val serifItalic: PDType0Font,
        val sansRegular: PDType0Font,
        val sansBold: PDType0Font,
        val mathFallbackSerif: PDType0Font,
        val mathFallbackSans: PDType0Font
    ) {
        fun resolveFont(style: TextStyleKind, text: String): PDType0Font {
            val preferred = when (style) {
                TextStyleKind.SERIF_REGULAR -> serifRegular
                TextStyleKind.SERIF_BOLD -> serifBold
                TextStyleKind.SERIF_ITALIC -> serifItalic
                TextStyleKind.SANS_REGULAR -> sansRegular
                TextStyleKind.SANS_BOLD -> sansBold
            }
            if (canEncodeAll(preferred, text)) return preferred
            val fallback = if (style == TextStyleKind.SANS_REGULAR || style == TextStyleKind.SANS_BOLD) {
                mathFallbackSans
            } else {
                mathFallbackSerif
            }
            return if (canEncodeAll(fallback, text)) fallback else preferred
        }

        fun filterEncodable(font: PDType0Font, text: String): String {
            val normalized = VietnameseUnicodeNormalizer.normalizeNfc(text)
            if (canEncodeAll(font, normalized)) return normalized
            return buildString(normalized.length) {
                for (ch in normalized) {
                    val s = ch.toString()
                    if (canEncodeAll(font, s)) {
                        append(ch)
                    } else {
                        append(' ')
                    }
                }
            }.trim()
        }

        private fun canEncodeAll(font: PDType0Font, text: String): Boolean {
            return runCatching {
                font.encode(text)
                true
            }.getOrDefault(false)
        }
    }

    fun loadIntoDocument(document: PDDocument): LoadedFontBundle {
        fun loadAssetFont(path: String): PDType0Font {
            return context.assets.open("fonts/$path").use { stream ->
                PDType0Font.load(document, stream, true)
            }
        }
        return LoadedFontBundle(
            serifRegular = loadAssetFont("NotoSerif-Regular.ttf"),
            serifBold = loadAssetFont("NotoSerif-Bold.ttf"),
            serifItalic = loadAssetFont("NotoSerif-Italic.ttf"),
            sansRegular = loadAssetFont("NotoSans-Regular.ttf"),
            sansBold = loadAssetFont("NotoSans-Bold.ttf"),
            mathFallbackSerif = loadAssetFont("DejaVuSerif.ttf"),
            mathFallbackSans = loadAssetFont("DejaVuSans.ttf")
        )
    }
}

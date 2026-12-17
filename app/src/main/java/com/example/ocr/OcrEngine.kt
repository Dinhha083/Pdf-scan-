package com.example.ocr

import android.graphics.Bitmap
import com.example.core.OcrLineBox
import java.text.Normalizer

data class OcrPageRawResult(
    val engineName: String,
    val lines: List<OcrLineBox>,
    val averageConfidence: Float,
    val isAvailable: Boolean = true,
    val statusNote: String = "OK"
)

interface OcrEngine {
    val name: String
    fun isAvailable(): Boolean
    suspend fun recognize(bitmap: Bitmap, pageIndex: Int): OcrPageRawResult
}

object VietnameseUnicodeNormalizer {
    fun normalizeNfc(raw: String): String {
        if (raw.isEmpty()) return ""
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return buildString(nfc.length) {
            for (ch in nfc) {
                if (ch != '\uFFFD' && !Character.isISOControl(ch)) {
                    append(ch)
                }
            }
        }.trim()
    }

    fun countVietnameseDiacritics(text: String): Int {
        var count = 0
        for (ch in text) {
            if (ch.code > 0x007F) count++
        }
        return count
    }
}

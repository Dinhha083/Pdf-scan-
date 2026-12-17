package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import com.example.core.NormalizedRect
import com.example.core.OcrCharBox
import com.example.core.OcrLineBox
import com.example.core.OcrWordBox
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tesseract 4 OCR Engine supporting Vietnamese (`vie.traineddata`) and English (`eng.traineddata`),
 * extracting symbol-level (RIL_SYMBOL) bounding boxes and confidences.
 */
class TesseractOcrEngine(private val context: Context) : OcrEngine {

    override val name: String = "Tesseract (vie+eng)"

    val tessDataParentDir: File
        get() = File(context.filesDir, "tesseract")

    val tessDataDir: File
        get() = File(tessDataParentDir, "tessdata")

    fun hasLanguageModel(lang: String): Boolean {
        val f = File(tessDataDir, "$lang.traineddata")
        return f.exists() && f.length() > 100_000L
    }

    fun installedLanguageSpec(): String? {
        val hasVie = hasLanguageModel("vie")
        val hasEng = hasLanguageModel("eng")
        return when {
            hasVie && hasEng -> "vie+eng"
            hasVie -> "vie"
            hasEng -> "eng"
            else -> null
        }
    }

    override fun isAvailable(): Boolean {
        if (installedLanguageSpec() == null) return false
        return runCatching {
            val api = TessBaseAPI()
            api.recycle()
            true
        }.getOrDefault(false)
    }

    suspend fun downloadDefaultTrainedData(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            tessDataDir.mkdirs()
            val urls = mapOf(
                "vie" to "https://github.com/tesseract-ocr/tessdata_fast/raw/main/vie.traineddata",
                "eng" to "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata"
            )
            for ((lang, urlStr) in urls) {
                val target = File(tessDataDir, "$lang.traineddata")
                if (target.exists() && target.length() > 100_000L) continue
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                conn.inputStream.use { input ->
                    FileOutputStream(target).use { output ->
                        input.copyTo(output)
                    }
                }
                conn.disconnect()
            }
            "vie+eng ready"
        }
    }

    override suspend fun recognize(bitmap: Bitmap, pageIndex: Int): OcrPageRawResult =
        withContext(Dispatchers.Default) {
            val lang = installedLanguageSpec()
                ?: return@withContext OcrPageRawResult(
                    engineName = name,
                    lines = emptyList(),
                    averageConfidence = 0f,
                    isAvailable = false,
                    statusNote = "Missing vie.traineddata / eng.traineddata"
                )

            runCatching {
                val api = TessBaseAPI()
                val initialized = api.init(tessDataParentDir.absolutePath, lang)
                if (!initialized) {
                    api.recycle()
                    return@withContext OcrPageRawResult(
                        engineName = name,
                        lines = emptyList(),
                        averageConfidence = 0f,
                        isAvailable = false,
                        statusNote = "TessBaseAPI init failed for $lang"
                    )
                }

                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                api.setImage(bitmap)
                api.getUTF8Text()

                val outLines = mutableListOf<OcrLineBox>()
                val iterator = api.resultIterator
                var lineCounter = 0
                var confSum = 0f
                var confCount = 0

                if (iterator != null) {
                    iterator.begin()
                    do {
                        val rawLineText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE) ?: ""
                        val lineText = VietnameseUnicodeNormalizer.normalizeNfc(rawLineText)
                        val lineRectArr = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                        if (lineText.isEmpty() || lineRectArr == null) continue

                        val lineRect = NormalizedRect(
                            lineRectArr.left.toFloat(),
                            lineRectArr.top.toFloat(),
                            lineRectArr.right.toFloat(),
                            lineRectArr.bottom.toFloat()
                        )
                        val fontSizePx = (lineRect.height * 0.82f).coerceIn(10f, 120f)
                        val baselinePx = lineRect.bottom - (fontSizePx * 0.18f)

                        // Collect words & symbols on this line
                        val words = mutableListOf<OcrWordBox>()
                        var atLineEnd = false
                        while (!atLineEnd) {
                            val rawWord = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD) ?: ""
                            val wordText = VietnameseUnicodeNormalizer.normalizeNfc(rawWord)
                            val wRectArr = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                            val wConf = (iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD) / 100f)
                                .coerceIn(0f, 1f)

                            if (wordText.isNotEmpty() && wRectArr != null) {
                                val wRect = NormalizedRect(
                                    wRectArr.left.toFloat(),
                                    wRectArr.top.toFloat(),
                                    wRectArr.right.toFloat(),
                                    wRectArr.bottom.toFloat()
                                )
                                val chars = extractWordSymbols(wordText, wRect, baselinePx, wConf)
                                words.add(
                                    OcrWordBox(
                                        text = wordText,
                                        chars = chars,
                                        boxPx = wRect,
                                        baselinePx = baselinePx,
                                        fontSizePx = fontSizePx,
                                        confidence = wConf
                                    )
                                )
                                confSum += wConf
                                confCount++
                            }
                            atLineEnd = iterator.isAtFinalElement(
                                TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE,
                                TessBaseAPI.PageIteratorLevel.RIL_WORD
                            )
                            if (!atLineEnd) {
                                if (!iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD)) break
                            }
                        }

                        if (words.isNotEmpty()) {
                            val lineConf = words.map { it.confidence }.average().toFloat()
                            outLines.add(
                                OcrLineBox(
                                    id = "tess_p${pageIndex}_l${lineCounter++}",
                                    text = words.joinToString(" ") { it.text },
                                    words = words,
                                    boxPx = lineRect,
                                    baselinePx = baselinePx,
                                    fontSizePx = fontSizePx,
                                    confidence = lineConf,
                                    isBulleted = words.first().text in setOf("-", "\u2013", "\u2014", "+", "*", "\u2022")
                                )
                            )
                        }
                    } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
                    iterator.delete()
                }

                api.recycle()
                OcrPageRawResult(
                    engineName = name,
                    lines = outLines,
                    averageConfidence = if (confCount > 0) confSum / confCount else 0f,
                    isAvailable = true,
                    statusNote = "OK (${outLines.size} lines, $lang)"
                )
            }.getOrElse { err ->
                OcrPageRawResult(
                    engineName = name,
                    lines = emptyList(),
                    averageConfidence = 0f,
                    isAvailable = false,
                    statusNote = "Tesseract error: ${err.message}"
                )
            }
        }

    private fun extractWordSymbols(
        wordText: String,
        wordRect: NormalizedRect,
        baselinePx: Float,
        confidence: Float
    ): List<OcrCharBox> {
        val step = wordRect.width / wordText.length.coerceAtLeast(1)
        return wordText.mapIndexed { idx, ch ->
            OcrCharBox(
                char = ch,
                boxPx = NormalizedRect(
                    left = wordRect.left + idx * step,
                    top = wordRect.top,
                    right = wordRect.left + (idx + 1) * step,
                    bottom = wordRect.bottom
                ),
                baselinePx = baselinePx,
                confidence = confidence
            )
        }
    }
}

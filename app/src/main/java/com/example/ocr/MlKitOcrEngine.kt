package com.example.ocr

import android.graphics.Bitmap
import com.example.core.NormalizedRect
import com.example.core.OcrLineBox
import com.example.core.OcrWordBox
import com.example.textobjects.CharacterBoxBuilder
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * On-device ML Kit Text Recognition engine supporting Vietnamese/English Latin text,
 * returning block/line/word/symbol bounding boxes normalized to NFC Unicode.
 */
class MlKitOcrEngine(
    private val charBoxBuilder: CharacterBoxBuilder = CharacterBoxBuilder()
) : OcrEngine {

    override val name: String = "ML Kit Latin"

    override fun isAvailable(): Boolean = true

    override suspend fun recognize(bitmap: Bitmap, pageIndex: Int): OcrPageRawResult =
        withContext(Dispatchers.Default) {
            runCatching {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val result: Text = suspendCancellableCoroutine { cont ->
                    recognizer.process(inputImage)
                        .addOnSuccessListener { text ->
                            if (cont.isActive) cont.resume(text)
                        }
                        .addOnFailureListener { exc ->
                            if (cont.isActive) cont.resume(Text("", emptyList<Text.TextBlock>()))
                        }
                }
                recognizer.close()

                val outLines = mutableListOf<OcrLineBox>()
                var confSum = 0f
                var confCount = 0
                var lineCounter = 0

                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val lineBox = line.boundingBox ?: continue
                        val lineText = VietnameseUnicodeNormalizer.normalizeNfc(line.text)
                        if (lineText.isEmpty()) continue

                        val lineRect = NormalizedRect(
                            lineBox.left.toFloat(),
                            lineBox.top.toFloat(),
                            lineBox.right.toFloat(),
                            lineBox.bottom.toFloat()
                        )
                        val fontSizePx = (lineRect.height * 0.82f).coerceIn(10f, 120f)
                        val baselinePx = lineRect.bottom - (fontSizePx * 0.18f)

                        val words = mutableListOf<OcrWordBox>()
                        for (element in line.elements) {
                            val eBox = element.boundingBox ?: continue
                            val eText = VietnameseUnicodeNormalizer.normalizeNfc(element.text)
                            if (eText.isEmpty()) continue
                            val eRect = NormalizedRect(
                                eBox.left.toFloat(),
                                eBox.top.toFloat(),
                                eBox.right.toFloat(),
                                eBox.bottom.toFloat()
                            )
                            val eConf = element.confidence.takeIf { it > 0f } ?: line.confidence.takeIf { it > 0f } ?: 0.85f
                            confSum += eConf
                            confCount++

                            val symbolRects = element.symbols.mapNotNull { sym ->
                                val sb = sym.boundingBox ?: return@mapNotNull null
                                val st = VietnameseUnicodeNormalizer.normalizeNfc(sym.text)
                                if (st.isEmpty()) return@mapNotNull null
                                st[0] to NormalizedRect(
                                    sb.left.toFloat(),
                                    sb.top.toFloat(),
                                    sb.right.toFloat(),
                                    sb.bottom.toFloat()
                                )
                            }

                            val charBoxes = if (symbolRects.size == eText.length) {
                                symbolRects.map { (ch, r) ->
                                    com.example.core.OcrCharBox(
                                        char = ch,
                                        boxPx = r,
                                        baselinePx = baselinePx,
                                        confidence = eConf
                                    )
                                }
                            } else {
                                charBoxBuilder.buildCharsForWord(eText, eRect, baselinePx, eConf)
                            }

                            words.add(
                                OcrWordBox(
                                    text = eText,
                                    chars = charBoxes,
                                    boxPx = eRect,
                                    baselinePx = baselinePx,
                                    fontSizePx = fontSizePx,
                                    confidence = eConf
                                )
                            )
                        }

                        if (words.isNotEmpty()) {
                            val lineConf = line.confidence.takeIf { it > 0f }
                                ?: words.map { it.confidence }.average().toFloat()
                            outLines.add(
                                OcrLineBox(
                                    id = "mlkit_p${pageIndex}_l${lineCounter++}",
                                    text = words.joinToString(" ") { it.text },
                                    words = words,
                                    boxPx = lineRect,
                                    baselinePx = baselinePx,
                                    fontSizePx = fontSizePx,
                                    confidence = lineConf,
                                    isBulleted = isBulletPrefix(words.first().text)
                                )
                            )
                        }
                    }
                }

                val avgConf = if (confCount > 0) confSum / confCount else 0f
                OcrPageRawResult(
                    engineName = name,
                    lines = outLines,
                    averageConfidence = avgConf,
                    isAvailable = outLines.isNotEmpty() || result.text.isEmpty(),
                    statusNote = if (outLines.isEmpty()) "No text detected by ML Kit" else "OK (${outLines.size} lines)"
                )
            }.getOrElse { err ->
                OcrPageRawResult(
                    engineName = name,
                    lines = emptyList(),
                    averageConfidence = 0f,
                    isAvailable = false,
                    statusNote = "ML Kit unavailable: ${err.message}"
                )
            }
        }

    private fun isBulletPrefix(firstWord: String): Boolean {
        return firstWord in setOf("-", "\u2013", "\u2014", "+", "*", "\u2022")
    }
}

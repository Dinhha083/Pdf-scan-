package com.example.ocr

import com.example.core.OcrLineBox
import com.example.core.OcrWordBox

/**
 * Combines OCR outputs from ML Kit and Tesseract:
 * - Matches overlapping lines via IoU
 * - Deduplicates repeated detections
 * - Chooses higher-confidence & diacritic-complete Vietnamese NFC text
 * - Preserves tighter character bounding boxes
 */
class OcrResultMerger {

    fun merge(
        primary: OcrPageRawResult,
        secondary: OcrPageRawResult
    ): OcrPageRawResult {
        if (!secondary.isAvailable || secondary.lines.isEmpty()) return primary
        if (!primary.isAvailable || primary.lines.isEmpty()) return secondary

        val merged = mutableListOf<OcrLineBox>()
        val usedSecondary = BooleanArray(secondary.lines.size)

        for (pLine in primary.lines) {
            var bestIdx = -1
            var bestIou = 0f
            for (j in secondary.lines.indices) {
                if (usedSecondary[j]) continue
                val iou = computeIoU(pLine.boxPx, secondary.lines[j].boxPx)
                if (iou > 0.35f && iou > bestIou) {
                    bestIou = iou
                    bestIdx = j
                }
            }
            if (bestIdx >= 0) {
                usedSecondary[bestIdx] = true
                val sLine = secondary.lines[bestIdx]
                merged.add(pickBetterLine(pLine, sLine))
            } else {
                merged.add(pLine)
            }
        }

        for (j in secondary.lines.indices) {
            if (!usedSecondary[j]) {
                val sLine = secondary.lines[j]
                val overlapsExisting = merged.any { computeIoU(it.boxPx, sLine.boxPx) > 0.45f }
                if (!overlapsExisting) {
                    merged.add(sLine)
                }
            }
        }

        val sorted = merged.sortedWith(compareBy({ it.boxPx.top }, { it.boxPx.left }))
        val avgConf = if (sorted.isNotEmpty()) sorted.map { it.confidence }.average().toFloat() else 0f
        return OcrPageRawResult(
            engineName = "${primary.engineName} + ${secondary.engineName}",
            lines = sorted,
            averageConfidence = avgConf,
            isAvailable = true,
            statusNote = "Merged ${sorted.size} lines"
        )
    }

    private fun pickBetterLine(a: OcrLineBox, b: OcrLineBox): OcrLineBox {
        val aDiac = VietnameseUnicodeNormalizer.countVietnameseDiacritics(a.text)
        val bDiac = VietnameseUnicodeNormalizer.countVietnameseDiacritics(b.text)

        // Prefer Tesseract Vietnamese diacritics when confidence is comparable, otherwise higher confidence
        val pickB = when {
            b.confidence > a.confidence + 0.08f -> true
            a.confidence > b.confidence + 0.08f -> false
            bDiac > aDiac && b.confidence >= a.confidence - 0.12f -> true
            else -> false
        }
        val winner = if (pickB) b else a
        val loser = if (pickB) a else b

        // Keep winner's text, but if loser has tighter word boxes matching word count, refine boxes
        val refinedWords: List<OcrWordBox> = if (winner.words.size == loser.words.size && loser.boxPx.height < winner.boxPx.height) {
            winner.words.mapIndexed { idx, w ->
                w.copy(boxPx = w.boxPx.intersectionOrSelf(loser.words[idx].boxPx))
            }
        } else {
            winner.words
        }

        return winner.copy(
            words = refinedWords,
            confidence = maxOf(a.confidence, b.confidence)
        )
    }

    private fun com.example.core.NormalizedRect.intersectionOrSelf(other: com.example.core.NormalizedRect): com.example.core.NormalizedRect {
        val ix = minOf(right, other.right) - maxOf(left, other.left)
        val iy = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return if (ix > 4f && iy > 4f) {
            com.example.core.NormalizedRect(
                left = (left + other.left) / 2f,
                top = (top + other.top) / 2f,
                right = (right + other.right) / 2f,
                bottom = (bottom + other.bottom) / 2f
            )
        } else this
    }

    private fun computeIoU(a: com.example.core.NormalizedRect, b: com.example.core.NormalizedRect): Float {
        val inter = a.intersectionArea(b)
        if (inter <= 0f) return 0f
        val union = (a.width * a.height) + (b.width * b.height) - inter
        return if (union > 0f) inter / union else 0f
    }
}

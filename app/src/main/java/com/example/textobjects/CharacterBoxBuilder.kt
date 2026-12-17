package com.example.textobjects

import com.example.core.NormalizedRect
import com.example.core.OcrCharBox

/**
 * Computes tight proportional character bounding boxes inside a word box so RepliGo's
 * `Blocker.addTextObj()` measures accurate per-glyph widths and inter-character spacing.
 */
class CharacterBoxBuilder {

    fun buildCharsForWord(
        wordText: String,
        wordRect: NormalizedRect,
        baselinePx: Float,
        confidence: Float
    ): List<OcrCharBox> {
        if (wordText.isEmpty()) return emptyList()
        val weights = FloatArray(wordText.length) { idx -> relativeWidthWeight(wordText[idx]) }
        val totalWeight = weights.sum().coerceAtLeast(1f)

        val chars = ArrayList<OcrCharBox>(wordText.length)
        var curX = wordRect.left
        for (i in wordText.indices) {
            val w = wordRect.width * (weights[i] / totalWeight)
            val nextX = if (i == wordText.lastIndex) wordRect.right else (curX + w)
            chars.add(
                OcrCharBox(
                    char = wordText[i],
                    boxPx = NormalizedRect(
                        left = curX,
                        top = wordRect.top,
                        right = nextX.coerceAtLeast(curX + 1f),
                        bottom = wordRect.bottom
                    ),
                    baselinePx = baselinePx,
                    confidence = confidence
                )
            )
            curX = nextX
        }
        return chars
    }

    private fun relativeWidthWeight(ch: Char): Float = when (ch) {
        'i', 'í', 'ì', 'ỉ', 'ĩ', 'ị', 'l', 'I', 'Í', 'Ì', 'Ỉ', 'Ĩ', 'Ị', '!', '|', '.', ',', ':', ';', '\'' -> 0.42f
        'f', 'j', 'r', 't', '(', ')', '[', ']', '-', '\u2013', '/' -> 0.56f
        'm', 'w', 'M', 'W', 'Ô', 'Ơ', 'Ư', 'Â', 'Ă', 'Đ', '%' -> 1.32f
        ' ' -> 0.45f
        else -> if (ch.isUpperCase()) 1.12f else 0.92f
    }
}

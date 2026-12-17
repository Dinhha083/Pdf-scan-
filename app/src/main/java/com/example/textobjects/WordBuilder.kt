package com.example.textobjects

import com.example.core.OcrWordBox
import com.example.core.TextStyleKind
import kotlin.math.abs

/**
 * Rebuilds word boundaries honoring RepliGo's `Blocker.fixUpWordsInTextLine()` threshold:
 * `maxDiff = fontSize / 7`
 * Ensures words within the same phrase stay properly spaced without merging adjacent table cells.
 */
class WordBuilder(
    private val charBoxBuilder: CharacterBoxBuilder = CharacterBoxBuilder()
) {

    fun refineWordsInLine(
        words: List<OcrWordBox>,
        verticalRuleXs: List<Float> = emptyList()
    ): List<OcrWordBox> {
        if (words.size <= 1) return words
        val sorted = words.sortedBy { it.boxPx.left }.toMutableList()
        val out = mutableListOf<OcrWordBox>()
        var current = sorted[0]

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val crossesRule = verticalRuleXs.any { rx ->
                rx > current.boxPx.right - 2f && rx < next.boxPx.left + 2f
            }
            val gap = next.boxPx.left - current.boxPx.right
            val maxDiff = current.fontSizePx / 7f
            val baseDiff = abs(current.baselinePx - next.baselinePx)
            val sizeDiff = abs(current.fontSizePx - next.fontSizePx)

            // Only merge sub-word fragments that were split tighter than maxDiff and don't cross a table rule
            if (!crossesRule && gap in -3f..maxDiff && baseDiff <= maxDiff && sizeDiff <= maxDiff) {
                val mergedText = current.text + next.text
                val mergedRect = current.boxPx.union(next.boxPx)
                val mergedConf = (current.confidence + next.confidence) / 2f
                val mergedChars = charBoxBuilder.buildCharsForWord(
                    mergedText,
                    mergedRect,
                    (current.baselinePx + next.baselinePx) / 2f,
                    mergedConf
                )
                current = current.copy(
                    text = mergedText,
                    chars = mergedChars,
                    boxPx = mergedRect,
                    confidence = mergedConf
                )
            } else {
                out.add(current)
                current = next
            }
        }
        out.add(current)
        return out
    }

    fun inferStyle(lineText: String, fontSizePx: Float, medianBodySizePx: Float): TextStyleKind {
        val trimmed = lineText.trim()
        val isHeadingSize = fontSizePx >= medianBodySizePx * 1.15f
        val isNumberedSubhead = Regex("^\\d+(\\.\\d+)+\\.?\\s+.*").matches(trimmed)
        val isUpperTitle = trimmed.length in 4..80 &&
            trimmed.count { it.isLetter() } >= 4 &&
            trimmed.filter { it.isLetter() }.all { it.isUpperCase() }
        val isTableOrCaptionPrefix = trimmed.startsWith("Bảng ") ||
            trimmed.startsWith("Hình ") ||
            trimmed.startsWith("Biểu đồ ")

        return when {
            isUpperTitle || isHeadingSize || isTableOrCaptionPrefix -> TextStyleKind.SERIF_BOLD
            isNumberedSubhead -> TextStyleKind.SERIF_ITALIC
            trimmed.startsWith("Chương ") || trimmed.startsWith("Bệnh học") -> TextStyleKind.SERIF_ITALIC
            else -> TextStyleKind.SERIF_REGULAR
        }
    }
}

package com.example.textobjects

import android.graphics.Bitmap
import com.example.core.OcrLineBox
import com.example.core.VectorLine
import com.example.imageprocessing.ImagePreprocessor

/**
 * Reconstructs OCR lines, splits lines that accidentally bridge across vertical table dividers
 * or column gutters, and assigns sampled ink colors & font styles.
 */
class TextLineBuilder(
    private val wordBuilder: WordBuilder = WordBuilder(),
    private val imagePreprocessor: ImagePreprocessor = ImagePreprocessor()
) {

    fun buildLines(
        rawLines: List<OcrLineBox>,
        verticalRuleLines: List<VectorLine>,
        sourceBitmap: Bitmap?,
        pageIndex: Int
    ): List<OcrLineBox> {
        if (rawLines.isEmpty()) return emptyList()
        val sortedSizes = rawLines.map { it.fontSizePx }.sorted()
        val medianBodySize = sortedSizes[sortedSizes.size / 2]

        val out = mutableListOf<OcrLineBox>()
        var seq = 0

        for (line in rawLines) {
            // Find any vertical rules strictly crossing this line's horizontal span
            val intersectingRuleXs = verticalRuleLines
                .filter { v ->
                    v.y1Px <= line.boxPx.centerY + 4f &&
                        v.y2Px >= line.boxPx.centerY - 4f &&
                        v.x1Px > line.boxPx.left + 8f &&
                        v.x1Px < line.boxPx.right - 8f
                }
                .map { it.x1Px }
                .sorted()

            if (intersectingRuleXs.isEmpty()) {
                val refinedWords = wordBuilder.refineWordsInLine(line.words)
                val joinedText = refinedWords.joinToString(" ") { it.text }
                val style = wordBuilder.inferStyle(joinedText, line.fontSizePx, medianBodySize)
                val inkColor = sourceBitmap?.let { imagePreprocessor.sampleDominantInkColor(it, line.boxPx) }
                    ?: line.textColorRgb
                out.add(
                    line.copy(
                        id = "line_p${pageIndex}_${seq++}",
                        text = joinedText,
                        words = refinedWords,
                        style = style,
                        textColorRgb = inkColor
                    )
                )
            } else {
                // Split words across each vertical table cell divider so adjacent cells never merge!
                val buckets = mutableListOf<MutableList<com.example.core.OcrWordBox>>()
                repeat(intersectingRuleXs.size + 1) { buckets.add(mutableListOf()) }
                for (w in line.words) {
                    val cx = w.boxPx.centerX
                    var bucketIdx = 0
                    while (bucketIdx < intersectingRuleXs.size && cx > intersectingRuleXs[bucketIdx]) {
                        bucketIdx++
                    }
                    buckets[bucketIdx].add(w)
                }
                for (bucket in buckets) {
                    if (bucket.isEmpty()) continue
                    val refined = wordBuilder.refineWordsInLine(bucket)
                    var unionRect = refined[0].boxPx
                    for (k in 1 until refined.size) unionRect = unionRect.union(refined[k].boxPx)
                    val joined = refined.joinToString(" ") { it.text }
                    val style = wordBuilder.inferStyle(joined, line.fontSizePx, medianBodySize)
                    val inkColor = sourceBitmap?.let { imagePreprocessor.sampleDominantInkColor(it, unionRect) }
                        ?: line.textColorRgb
                    out.add(
                        line.copy(
                            id = "line_p${pageIndex}_${seq++}",
                            text = joined,
                            words = refined,
                            boxPx = unionRect,
                            style = style,
                            textColorRgb = inkColor,
                            confidence = refined.map { it.confidence }.average().toFloat()
                        )
                    )
                }
            }
        }
        return out
    }
}

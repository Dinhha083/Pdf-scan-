package com.example.imageprocessing

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.NormalizedRect
import com.example.core.VectorLine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PreprocessedPageData(
    val width: Int,
    val height: Int,
    val luminance: IntArray, // 0..255
    val otsuThreshold: Int,
    val horizontalSegments: List<VectorLine>,
    val verticalSegments: List<VectorLine>,
    val darkImageRegions: List<NormalizedRect>,
    val enhancedBitmap: Bitmap
)

/**
 * Pure Kotlin image preprocessor & morphological line/figure detector:
 * - Grayscale luminance extraction
 * - Otsu adaptive thresholding
 * - Contrast-enhanced OCR bitmap generation
 * - Run-length projection for horizontal & vertical table/diagram lines
 * - Dark raster illustration region detector (e.g. X-ray, CT scan panels)
 */
class ImagePreprocessor {

    fun process(bitmap: Bitmap): PreprocessedPageData {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val lum = IntArray(w * h)
        val hist = IntArray(256)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (r * 77 + g * 150 + b * 29) shr 8
            lum[i] = y
            hist[y]++
        }

        val threshold = computeOtsuThreshold(hist, pixels.size).coerceIn(110, 210)
        val enhanced = createEnhancedOcrBitmap(w, h, lum, threshold)
        val hLines = detectHorizontalLines(w, h, lum, threshold)
        val vLines = detectVerticalLines(w, h, lum, threshold)
        val darkRegions = detectDarkIllustrationRegions(w, h, lum, pixels)

        return PreprocessedPageData(
            width = w,
            height = h,
            luminance = lum,
            otsuThreshold = threshold,
            horizontalSegments = hLines,
            verticalSegments = vLines,
            darkImageRegions = darkRegions,
            enhancedBitmap = enhanced
        )
    }

    fun sampleDominantInkColor(
        bitmap: Bitmap,
        boxPx: NormalizedRect
    ): Int {
        val x0 = boxPx.left.toInt().coerceIn(0, bitmap.width - 1)
        val y0 = boxPx.top.toInt().coerceIn(0, bitmap.height - 1)
        val x1 = boxPx.right.toInt().coerceIn(x0 + 1, bitmap.width)
        val y1 = boxPx.bottom.toInt().coerceIn(y0 + 1, bitmap.height)
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L
        val stepX = max(1, (x1 - x0) / 16)
        val stepY = max(1, (y1 - y0) / 8)
        for (y in y0 until y1 step stepY) {
            for (x in x0 until x1 step stepX) {
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if ((r + g + b) < 420) {
                    rSum += r
                    gSum += g
                    bSum += b
                    count++
                }
            }
        }
        if (count == 0L) return Color.rgb(18, 24, 38)
        return Color.rgb(
            (rSum / count).toInt().coerceIn(0, 90),
            (gSum / count).toInt().coerceIn(0, 95),
            (bSum / count).toInt().coerceIn(0, 110)
        )
    }

    private fun computeOtsuThreshold(hist: IntArray, total: Int): Int {
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i]
        var sumB = 0.0
        var wB = 0
        var maxVar = 0.0
        var bestThresh = 165
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * hist[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF.toDouble() * (mB - mF) * (mB - mF)
            if (between > maxVar) {
                maxVar = between
                bestThresh = t
            }
        }
        return bestThresh
    }

    private fun createEnhancedOcrBitmap(w: Int, h: Int, lum: IntArray, threshold: Int): Bitmap {
        val out = IntArray(w * h)
        val high = min(255, threshold + 38)
        val low = max(0, threshold - 65)
        val span = max(1, high - low)
        for (i in lum.indices) {
            val v = lum[i]
            val stretched = when {
                v >= high -> 255
                v <= low -> 0
                else -> ((v - low) * 255) / span
            }
            out[i] = Color.rgb(stretched, stretched, stretched)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun detectHorizontalLines(w: Int, h: Int, lum: IntArray, threshold: Int): List<VectorLine> {
        val minRun = (w * 0.045f).toInt().coerceAtLeast(50)
        val darkCut = min(195, threshold + 15)
        val raw = mutableListOf<VectorLine>()

        // Scan every 2nd row for speed; verify adjacent rows to measure thickness
        var y = 8
        while (y < h - 8) {
            var x = 8
            while (x < w - 8) {
                if (lum[y * w + x] < darkCut || lum[(y + 1) * w + x] < darkCut) {
                    val startX = x
                    var gap = 0
                    var endX = x
                    while (x < w - 8) {
                        val isDark = lum[y * w + x] < darkCut ||
                            lum[(y - 1) * w + x] < darkCut ||
                            lum[(y + 1) * w + x] < darkCut
                        if (isDark) {
                            endX = x
                            gap = 0
                        } else {
                            gap++
                            if (gap > 4) break
                        }
                        x++
                    }
                    val len = endX - startX
                    if (len >= minRun) {
                        // Ensure it's a thin stroke (not a solid filled black photo/X-ray)
                        val midX = (startX + endX) / 2
                        var thickness = 0
                        for (dy in -6..6) {
                            val ry = (y + dy).coerceIn(0, h - 1)
                            if (lum[ry * w + midX] < darkCut) thickness++
                        }
                        if (thickness in 1..9) {
                            raw.add(
                                VectorLine(
                                    x1Px = startX.toFloat(),
                                    y1Px = y.toFloat(),
                                    x2Px = endX.toFloat(),
                                    y2Px = y.toFloat(),
                                    strokeWidthPx = thickness.toFloat().coerceIn(1f, 3.5f),
                                    isHorizontal = true
                                )
                            )
                        }
                    }
                }
                x++
            }
            y += 2
        }
        return mergeNearbyHorizontalLines(raw)
    }

    private fun detectVerticalLines(w: Int, h: Int, lum: IntArray, threshold: Int): List<VectorLine> {
        val minRun = (h * 0.025f).toInt().coerceAtLeast(45)
        val darkCut = min(195, threshold + 15)
        val raw = mutableListOf<VectorLine>()

        var x = 8
        while (x < w - 8) {
            var y = 8
            while (y < h - 8) {
                if (lum[y * w + x] < darkCut || lum[y * w + (x + 1)] < darkCut) {
                    val startY = y
                    var gap = 0
                    var endY = y
                    while (y < h - 8) {
                        val isDark = lum[y * w + x] < darkCut ||
                            lum[y * w + (x - 1)] < darkCut ||
                            lum[y * w + (x + 1)] < darkCut
                        if (isDark) {
                            endY = y
                            gap = 0
                        } else {
                            gap++
                            if (gap > 4) break
                        }
                        y++
                    }
                    val len = endY - startY
                    if (len >= minRun) {
                        val midY = (startY + endY) / 2
                        var thickness = 0
                        for (dx in -6..6) {
                            val rx = (x + dx).coerceIn(0, w - 1)
                            if (lum[midY * w + rx] < darkCut) thickness++
                        }
                        if (thickness in 1..9) {
                            raw.add(
                                VectorLine(
                                    x1Px = x.toFloat(),
                                    y1Px = startY.toFloat(),
                                    x2Px = x.toFloat(),
                                    y2Px = endY.toFloat(),
                                    strokeWidthPx = thickness.toFloat().coerceIn(1f, 3.5f),
                                    isHorizontal = false
                                )
                            )
                        }
                    }
                }
                y++
            }
            x += 2
        }
        return mergeNearbyVerticalLines(raw)
    }

    private fun mergeNearbyHorizontalLines(lines: List<VectorLine>): List<VectorLine> {
        if (lines.isEmpty()) return emptyList()
        val sorted = lines.sortedWith(compareBy({ it.y1Px }, { it.x1Px }))
        val merged = mutableListOf<VectorLine>()
        for (line in sorted) {
            val matchIdx = merged.indexOfFirst { prev ->
                abs(prev.y1Px - line.y1Px) <= 6f &&
                    line.x1Px <= prev.x2Px + 18f &&
                    line.x2Px >= prev.x1Px - 18f
            }
            if (matchIdx >= 0) {
                val p = merged[matchIdx]
                merged[matchIdx] = p.copy(
                    x1Px = min(p.x1Px, line.x1Px),
                    x2Px = max(p.x2Px, line.x2Px),
                    y1Px = (p.y1Px + line.y1Px) / 2f,
                    y2Px = (p.y2Px + line.y2Px) / 2f
                )
            } else {
                merged.add(line)
            }
        }
        return merged
    }

    private fun mergeNearbyVerticalLines(lines: List<VectorLine>): List<VectorLine> {
        if (lines.isEmpty()) return emptyList()
        val sorted = lines.sortedWith(compareBy({ it.x1Px }, { it.y1Px }))
        val merged = mutableListOf<VectorLine>()
        for (line in sorted) {
            val matchIdx = merged.indexOfFirst { prev ->
                abs(prev.x1Px - line.x1Px) <= 6f &&
                    line.y1Px <= prev.y2Px + 18f &&
                    line.y2Px >= prev.y1Px - 18f
            }
            if (matchIdx >= 0) {
                val p = merged[matchIdx]
                merged[matchIdx] = p.copy(
                    y1Px = min(p.y1Px, line.y1Px),
                    y2Px = max(p.y2Px, line.y2Px),
                    x1Px = (p.x1Px + line.x1Px) / 2f,
                    x2Px = (p.x2Px + line.x2Px) / 2f
                )
            } else {
                merged.add(line)
            }
        }
        return merged
    }

    /**
     * Detects dense raster illustration regions (e.g., X-ray films, CT images, colored logos)
     * via coarse grid density clustering so FigureBuilder can preserve them independently.
     */
    private fun detectDarkIllustrationRegions(
        w: Int,
        h: Int,
        lum: IntArray,
        pixels: IntArray
    ): List<NormalizedRect> {
        val cellSize = 24
        val cols = w / cellSize
        val rows = h / cellSize
        if (cols < 4 || rows < 4) return emptyList()

        val active = Array(rows) { BooleanArray(cols) }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                var darkCount = 0
                var colorCount = 0
                var samples = 0
                val yStart = r * cellSize
                val xStart = c * cellSize
                for (y in yStart until yStart + cellSize step 3) {
                    for (x in xStart until xStart + cellSize step 3) {
                        val idx = y * w + x
                        if (lum[idx] < 90) darkCount++
                        val px = pixels[idx]
                        val pr = (px shr 16) and 0xFF
                        val pg = (px shr 8) and 0xFF
                        val pb = px and 0xFF
                        if (maxOf(abs(pr - pg), abs(pg - pb), abs(pr - pb)) > 45) colorCount++
                        samples++
                    }
                }
                if (samples > 0 && (darkCount.toFloat() / samples > 0.45f || colorCount.toFloat() / samples > 0.35f)) {
                    active[r][c] = true
                }
            }
        }

        val visited = Array(rows) { BooleanArray(cols) }
        val boxes = mutableListOf<NormalizedRect>()
        val queue = ArrayDeque<Pair<Int, Int>>()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (active[r][c] && !visited[r][c]) {
                    visited[r][c] = true
                    queue.add(r to c)
                    var minR = r; var maxR = r; var minC = c; var maxC = c
                    var count = 0
                    while (queue.isNotEmpty()) {
                        val (cr, cc) = queue.removeFirst()
                        count++
                        minR = min(minR, cr); maxR = max(maxR, cr)
                        minC = min(minC, cc); maxC = max(maxC, cc)
                        for (dr in -1..1) {
                            for (dc in -1..1) {
                                val nr = cr + dr
                                val nc = cc + dc
                                if (nr in 0 until rows && nc in 0 until cols && active[nr][nc] && !visited[nr][nc]) {
                                    visited[nr][nc] = true
                                    queue.add(nr to nc)
                                }
                            }
                        }
                    }
                    val boxW = (maxC - minC + 1) * cellSize
                    val boxH = (maxR - minR + 1) * cellSize
                    // Skip tiny corner headers/watermarks (< 96px) and thin lines
                    if (count >= 12 && boxW >= 96 && boxH >= 96) {
                        boxes.add(
                            NormalizedRect(
                                left = (minC * cellSize).toFloat(),
                                top = (minR * cellSize).toFloat(),
                                right = min(w, (maxC + 1) * cellSize).toFloat(),
                                bottom = min(h, (maxR + 1) * cellSize).toFloat()
                            )
                        )
                    }
                }
            }
        }
        return boxes
    }
}

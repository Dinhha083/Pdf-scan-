package com.example.core

import kotlin.math.abs

/**
 * Converts between top-left OCR image pixel coordinates, PDF bottom-left point coordinates
 * (accounting for MediaBox, CropBox, and page rotation), and RepliGo's internal 300 DPI user space.
 */
class PdfCoordinateMapper(private val geometry: PageGeometry) {

    private val cropWidthPts: Float = geometry.cropBoxPts.width.takeIf { it > 0f } ?: geometry.pdfWidthPts
    private val cropHeightPts: Float = geometry.cropBoxPts.height.takeIf { it > 0f } ?: geometry.pdfHeightPts

    val scaleXToPdfPts: Float = cropWidthPts / geometry.imageWidthPx.coerceAtLeast(1).toFloat()
    val scaleYToPdfPts: Float = cropHeightPts / geometry.imageHeightPx.coerceAtLeast(1).toFloat()

    /**
     * Converts OCR image pixel X (origin top-left) to PDF user space X (origin bottom-left).
     */
    fun ocrXToPdf(xPx: Float, yPx: Float = 0f): Float {
        return when (((geometry.rotationDegrees % 360) + 360) % 360) {
            90 -> geometry.cropBoxPts.left + (yPx / geometry.imageHeightPx.coerceAtLeast(1)) * cropWidthPts
            180 -> geometry.cropBoxPts.right - (xPx * scaleXToPdfPts)
            270 -> geometry.cropBoxPts.right - (yPx / geometry.imageHeightPx.coerceAtLeast(1)) * cropWidthPts
            else -> geometry.cropBoxPts.left + (xPx * scaleXToPdfPts)
        }
    }

    /**
     * Converts OCR image pixel Y (origin top-left, increasing downward) to PDF user space Y (origin bottom-left, increasing upward).
     */
    fun ocrYToPdf(yPx: Float, xPx: Float = 0f): Float {
        return when (((geometry.rotationDegrees % 360) + 360) % 360) {
            90 -> geometry.cropBoxPts.top + (xPx / geometry.imageWidthPx.coerceAtLeast(1)) * cropHeightPts
            180 -> geometry.cropBoxPts.top + (yPx * scaleYToPdfPts)
            270 -> geometry.cropBoxPts.bottom - (xPx / geometry.imageWidthPx.coerceAtLeast(1)) * cropHeightPts
            else -> geometry.cropBoxPts.bottom - (yPx * scaleYToPdfPts)
        }
    }

    fun ocrRectToPdfRect(rectPx: NormalizedRect): NormalizedRect {
        val x1 = ocrXToPdf(rectPx.left, rectPx.top)
        val x2 = ocrXToPdf(rectPx.right, rectPx.bottom)
        val y1 = ocrYToPdf(rectPx.top, rectPx.left)
        val y2 = ocrYToPdf(rectPx.bottom, rectPx.right)
        return NormalizedRect(
            left = minOf(x1, x2),
            top = minOf(y1, y2),
            right = maxOf(x1, x2),
            bottom = maxOf(y1, y2)
        )
    }

    fun fontSizePxToPdfPts(fontSizePx: Float): Float {
        val avgScale = (scaleXToPdfPts + scaleYToPdfPts) / 2f
        return (fontSizePx * avgScale).coerceIn(5.5f, 48f)
    }

    fun strokePxToPdfPts(strokePx: Float): Float {
        return (strokePx * ((scaleXToPdfPts + scaleYToPdfPts) / 2f)).coerceIn(0.45f, 3.0f)
    }

    fun pdfPtsToRepliGo300DpiX(xPts: Float): Int {
        return ((xPts - geometry.cropBoxPts.left) * REPLIGO_DPI / 72f + 0.5f).toInt()
    }

    fun pdfPtsToRepliGo300DpiY(yPts: Float): Int {
        // RepliGo's RenderOutputDev maps PDF bottom-left to top-down 300 DPI page space
        return ((geometry.cropBoxPts.bottom - yPts) * REPLIGO_DPI / 72f + 0.5f).toInt()
    }

    fun ocrRectToRepliGo300Dpi(rectPx: NormalizedRect): NormalizedRect {
        val pdfRect = ocrRectToPdfRect(rectPx)
        val x0 = pdfPtsToRepliGo300DpiX(pdfRect.left).toFloat()
        val x1 = pdfPtsToRepliGo300DpiX(pdfRect.right).toFloat()
        val yTop = pdfPtsToRepliGo300DpiY(pdfRect.bottom).toFloat() // pdf bottom is visual top in PDF rect above? Wait: pdfRect.top is minY, pdfRect.bottom is maxY!
        val yBot = pdfPtsToRepliGo300DpiY(pdfRect.top).toFloat()
        return NormalizedRect(
            left = minOf(x0, x1),
            top = minOf(yTop, yBot),
            right = maxOf(x0, x1),
            bottom = maxOf(yTop, yBot)
        )
    }

    fun ocrDeltaXPts(dxPx: Float): Float = abs(dxPx * scaleXToPdfPts)
    fun ocrDeltaYPts(dyPx: Float): Float = abs(dyPx * scaleYToPdfPts)

    companion object {
        const val REPLIGO_DPI = 300f
    }
}

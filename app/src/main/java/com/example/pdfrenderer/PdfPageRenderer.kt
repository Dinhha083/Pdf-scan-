package com.example.pdfrenderer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.core.PageGeometry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Renders PDF pages to high-resolution bitmaps using:
 * 1) Direct lossless extraction of full-page embedded scan XObject when present (preserves original pixels e.g. 1430x2035),
 * 2) Android native `PdfRenderer` for composite/vector PDFs.
 */
class PdfPageRenderer(private val context: Context) {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun renderPageToFile(
        pdfFile: File,
        pageIndex: Int,
        geometry: PageGeometry,
        outputPngFile: File
    ): Bitmap = withContext(Dispatchers.IO) {
        outputPngFile.parentFile?.mkdirs()

        // Try direct full-page scan extraction first (ideal for scanned PDFs like PDF Scan.pdf)
        val extracted = extractLargestScanImage(pdfFile, pageIndex)
        val bitmap = if (extracted != null &&
            extracted.width >= (geometry.imageWidthPx * 0.85f) &&
            extracted.height >= (geometry.imageHeightPx * 0.85f)
        ) {
            extracted
        } else {
            extracted?.recycle()
            renderWithAndroidPdfRenderer(pdfFile, pageIndex, geometry.imageWidthPx, geometry.imageHeightPx)
                ?: createBlankFallbackBitmap(geometry.imageWidthPx, geometry.imageHeightPx)
        }

        FileOutputStream(outputPngFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bitmap
    }

    private fun extractLargestScanImage(pdfFile: File, pageIndex: Int): Bitmap? {
        return runCatching {
            PDDocument.load(pdfFile).use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return null
                val page = doc.getPage(pageIndex)
                val resources = page.resources ?: return null
                var bestImage: PDImageXObject? = null
                var bestArea = 0L
                for (name in resources.xObjectNames) {
                    val xobj = runCatching { resources.getXObject(name) }.getOrNull()
                    if (xobj is PDImageXObject) {
                        val area = xobj.width.toLong() * xobj.height.toLong()
                        if (area > bestArea) {
                            bestArea = area
                            bestImage = xobj
                        }
                    }
                }
                val target = bestImage ?: return null
                val rawBmp = runCatching { target.image }.getOrNull()
                if (rawBmp == null || isBlankZeroBitmap(rawBmp)) {
                    decodeWithJvmImageIo(target)?.let { realBmp ->
                        rawBmp?.recycle()
                        return realBmp
                    }
                }
                rawBmp
            }
        }.getOrNull()
    }

    private fun isBlankZeroBitmap(bmp: Bitmap): Boolean {
        if (bmp.width < 4 || bmp.height < 4) return false
        return bmp.getPixel(0, 0) == 0 &&
            bmp.getPixel(bmp.width / 2, bmp.height / 2) == 0 &&
            bmp.getPixel(bmp.width - 1, bmp.height - 1) == 0
    }

    private fun decodeWithJvmImageIo(xobj: PDImageXObject): Bitmap? {
        return runCatching {
            val imageIoClass = Class.forName("javax.imageio.ImageIO")
            val readMethod = imageIoClass.getMethod("read", java.io.InputStream::class.java)
            val stopFilters = listOf(com.tom_roush.pdfbox.cos.COSName.DCT_DECODE.name)
            val buffered = xobj.createInputStream(stopFilters).use { stream ->
                readMethod.invoke(null, stream)
            } ?: return null
            val biClass = buffered.javaClass
            val w = biClass.getMethod("getWidth").invoke(buffered) as Int
            val h = biClass.getMethod("getHeight").invoke(buffered) as Int
            val getRgb = biClass.getMethod(
                "getRGB",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                IntArray::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            val pixels = IntArray(w * h)
            getRgb.invoke(buffered, 0, 0, w, h, pixels, 0, w)
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    private fun renderWithAndroidPdfRenderer(
        pdfFile: File,
        pageIndex: Int,
        targetW: Int,
        targetH: Int
    ): Bitmap? {
        return runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex !in 0 until renderer.pageCount) return null
                    renderer.openPage(pageIndex).use { page ->
                        val w = targetW.coerceAtLeast(page.width * 2).coerceAtMost(2400)
                        val h = targetH.coerceAtLeast(page.height * 2).coerceAtMost(3200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        }.getOrNull()
    }

    private fun createBlankFallbackBitmap(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w.coerceIn(400, 2000), h.coerceIn(600, 2800), Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.WHITE)
        return bmp
    }
}

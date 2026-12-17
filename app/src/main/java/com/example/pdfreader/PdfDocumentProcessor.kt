package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.core.NormalizedRect
import com.example.core.PageGeometry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class PdfInspectionInfo(
    val pageCount: Int,
    val pageGeometries: List<PageGeometry>,
    val hasExistingTextLayer: Boolean,
    val isPureScannedPdf: Boolean
)

class PdfDocumentProcessor(private val context: Context) {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun copyUriToLocalFile(uri: Uri, targetFile: File): File = withContext(Dispatchers.IO) {
        targetFile.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Cannot open input stream for URI: $uri")
        targetFile
    }

    suspend fun copyAssetToLocalFile(assetPath: String, targetFile: File): File = withContext(Dispatchers.IO) {
        targetFile.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        }
        targetFile
    }

    suspend fun inspectPdf(pdfFile: File): PdfInspectionInfo = withContext(Dispatchers.IO) {
        PDDocument.load(pdfFile).use { doc ->
            val stripper = PDFTextStripper()
            val text = runCatching { stripper.getText(doc).trim() }.getOrDefault("")
            val geometries = mutableListOf<PageGeometry>()

            for (i in 0 until doc.numberOfPages) {
                val page = doc.getPage(i)
                val mediaBox = page.mediaBox
                val cropBox = page.cropBox ?: mediaBox
                val rotation = page.rotation

                // Check embedded scan image dimensions if present
                var imgW = 0
                var imgH = 0
                val resources = page.resources
                if (resources != null) {
                    for (name in resources.xObjectNames) {
                        val xobj = runCatching { resources.getXObject(name) }.getOrNull()
                        if (xobj is PDImageXObject) {
                            if (xobj.width * xobj.height > imgW * imgH) {
                                imgW = xobj.width
                                imgH = xobj.height
                            }
                        }
                    }
                }

                val effW = if (rotation == 90 || rotation == 270) cropBox.height else cropBox.width
                val effH = if (rotation == 90 || rotation == 270) cropBox.width else cropBox.height

                if (imgW <= 0 || imgH <= 0) {
                    // Default target render resolution ~ 200-300 DPI (or ~1430x2035 for 516x733 pts)
                    imgW = ((effW / 72f) * 200f).toInt().coerceAtLeast(1200)
                    imgH = ((effH / 72f) * 200f).toInt().coerceAtLeast(1600)
                }

                geometries.add(
                    PageGeometry(
                        pageIndex = i,
                        imageWidthPx = imgW,
                        imageHeightPx = imgH,
                        pdfWidthPts = effW,
                        pdfHeightPts = effH,
                        mediaBoxPts = NormalizedRect(
                            mediaBox.lowerLeftX,
                            mediaBox.lowerLeftY,
                            mediaBox.upperRightX,
                            mediaBox.upperRightY
                        ),
                        cropBoxPts = NormalizedRect(
                            cropBox.lowerLeftX,
                            cropBox.lowerLeftY,
                            cropBox.upperRightX,
                            cropBox.upperRightY
                        ),
                        rotationDegrees = rotation
                    )
                )
            }

            PdfInspectionInfo(
                pageCount = doc.numberOfPages,
                pageGeometries = geometries,
                hasExistingTextLayer = text.length > 20,
                isPureScannedPdf = text.length <= 20
            )
        }
    }

    suspend fun createPdfFromImages(imageUris: List<Uri>, outPdfFile: File): File = withContext(Dispatchers.IO) {
        outPdfFile.parentFile?.mkdirs()
        PDDocument().use { doc ->
            for (uri in imageUris) {
                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                } ?: continue
                val pageW = (bmp.width * 72f) / 200f
                val pageH = (bmp.height * 72f) / 200f
                val page = com.tom_roush.pdfbox.pdmodel.PDPage(
                    com.tom_roush.pdfbox.pdmodel.common.PDRectangle(pageW, pageH)
                )
                doc.addPage(page)
                val pdImg = com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(doc, bmp, 0.90f)
                com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(pdImg, 0f, 0f, pageW, pageH)
                }
                bmp.recycle()
            }
            doc.save(outPdfFile)
        }
        outPdfFile
    }

    suspend fun createPdfFromBitmapFiles(imageFiles: List<File>, outPdfFile: File): File = withContext(Dispatchers.IO) {
        outPdfFile.parentFile?.mkdirs()
        PDDocument().use { doc ->
            for (file in imageFiles) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                val pageW = (bmp.width * 72f) / 200f
                val pageH = (bmp.height * 72f) / 200f
                val page = com.tom_roush.pdfbox.pdmodel.PDPage(
                    com.tom_roush.pdfbox.pdmodel.common.PDRectangle(pageW, pageH)
                )
                doc.addPage(page)
                val pdImg = com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(doc, bmp, 0.90f)
                com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(pdImg, 0f, 0f, pageW, pageH)
                }
                bmp.recycle()
            }
            doc.save(outPdfFile)
        }
        outPdfFile
    }
}

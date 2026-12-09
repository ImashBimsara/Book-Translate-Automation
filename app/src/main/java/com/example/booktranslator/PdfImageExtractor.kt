package com.example.booktranslator

import android.graphics.Bitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject

object PdfImageExtractor {

    data class ExtractedPageImage(
        val pageNumber: Int,
        val topY: Float,
        val bitmap: Bitmap
    )

    fun extractImagesWithPositions(document: PDDocument): List<ExtractedPageImage> {
        val results = mutableListOf<ExtractedPageImage>()

        for (pageIndex in 0 until document.numberOfPages) {
            val page = document.getPage(pageIndex)
            val pageNum = pageIndex + 1
            val resources = page.resources ?: continue

            var imgIndexInPage = 0
            try {
                for (name in resources.xObjectNames) {
                    val xObject = resources.getXObject(name)
                    if (xObject is PDImageXObject) {
                        val bmp: Bitmap? = xObject.image
                        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                            results.add(
                                ExtractedPageImage(
                                    pageNumber = pageNum,
                                    topY = imgIndexInPage * 100f,
                                    bitmap = bmp
                                )
                            )
                            imgIndexInPage++
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        return results.sortedWith(compareBy({ it.pageNumber }, { it.topY }))
    }
}

package com.example.booktranslator

import android.graphics.Bitmap
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix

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
            val pageHeight = page.mediaBox?.height ?: 792f

            val engine = object : PDFGraphicsStreamEngine(page) {
                override fun drawImage(pdImage: PDImageXObject) {
                    try {
                        val bmp = pdImage.image ?: return
                        val ctm: Matrix = graphicsState.currentTransformationMatrix
                        // PDF coordinate origin is bottom-left; convert to top-down Y
                        val pdfBottomY = ctm.translateY
                        val pdfHeight = kotlin.math.abs(ctm.scalingY).takeIf { it > 1f } ?: ctm.yScale
                        val topDownY = (pageHeight - (pdfBottomY + pdfHeight)).coerceAtLeast(0f)

                        results.add(
                            ExtractedPageImage(
                                pageNumber = pageNum,
                                topY = topDownY,
                                bitmap = bmp
                            )
                        )
                    } catch (_: Exception) {
                    }
                }

                override fun appendRectangle(p0: java.awt.geom.Point2D, p1: java.awt.geom.Point2D, p2: java.awt.geom.Point2D, p3: java.awt.geom.Point2D) {}
                override fun clip(windingRule: Int) {}
                override fun moveTo(x: Float, y: Float) {}
                override fun lineTo(x: Float, y: Float) {}
                override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {}
                override fun getCurrentPoint(): java.awt.geom.Point2D = java.awt.geom.Point2D.Float(0f, 0f)
                override fun closePath() {}
                override fun endPath() {}
                override fun strokePath() {}
                override fun fillPath(windingRule: Int) {}
                override fun fillAndStrokePath(windingRule: Int) {}
                override fun shadingFill(shadingName: COSName) {}
            }

            try {
                engine.processPage(page)
            } catch (_: Exception) {
            }
        }

        return results.sortedWith(compareBy({ it.pageNumber }, { it.topY }))
    }
}

package com.example.booktranslator

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream

object SinhalaPdfGenerator {

    // A4 size in points (595 x 842)
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 42f
    private const val MARGIN_TOP = 45f
    private const val FOOTER_AREA_HEIGHT = 42f
    private const val CONTENT_BOTTOM = PAGE_HEIGHT - FOOTER_AREA_HEIGHT - 12f

    data class SectionBlock(
        val title: String?,
        val description: String
    )

    fun generateTranslatedPdf(
        outputFile: File,
        bookTitle: String,
        blocks: List<SectionBlock>
    ): File {
        val document = PdfDocument()

        // Title style (ලොකු size)
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 30, 48)
            textSize = 18f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        // Description / Body style (කියවීමට පහසු size)
        val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 30, 30)
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        // Footer style
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(110, 110, 110)
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(210, 210, 210)
            strokeWidth = 1f
        }

        val usableWidth = (PAGE_WIDTH - (MARGIN_X * 2)).toInt()
        var pageNumber = 1
        var currentPage = startNewPage(document, pageNumber, bookTitle, footerPaint, dividerPaint)
        var canvas: Canvas = currentPage.canvas
        var yPos = MARGIN_TOP

        fun ensureSpace(neededHeight: Float) {
            if (yPos + neededHeight > CONTENT_BOTTOM) {
                document.finishPage(currentPage)
                pageNumber++
                currentPage = startNewPage(document, pageNumber, bookTitle, footerPaint, dividerPaint)
                canvas = currentPage.canvas
                yPos = MARGIN_TOP
            }
        }

        for (block in blocks) {
            if (!block.title.isNullOrBlank()) {
                val titleLayout = createLayout(block.title.trim(), titlePaint, usableWidth, 1.25f)
                ensureSpace(titleLayout.height + 10f)
                canvas.save()
                canvas.translate(MARGIN_X, yPos)
                titleLayout.draw(canvas)
                canvas.restore()
                yPos += titleLayout.height + 8f
            }

            if (block.description.isNotBlank()) {
                val paragraphs = block.description.split(Regex("\n+"))
                for (para in paragraphs) {
                    val trimmedPara = para.trim()
                    if (trimmedPara.isEmpty()) continue

                    val descLayout = createLayout(trimmedPara, descPaint, usableWidth, 1.35f)
                    if (yPos + descLayout.height <= CONTENT_BOTTOM) {
                        ensureSpace(descLayout.height + 8f)
                        canvas.save()
                        canvas.translate(MARGIN_X, yPos)
                        descLayout.draw(canvas)
                        canvas.restore()
                        yPos += descLayout.height + 10f
                    } else {
                        var lineStart = 0
                        while (lineStart < descLayout.lineCount) {
                            if (yPos + descPaint.textSize * 1.4f > CONTENT_BOTTOM) {
                                document.finishPage(currentPage)
                                pageNumber++
                                currentPage = startNewPage(document, pageNumber, bookTitle, footerPaint, dividerPaint)
                                canvas = currentPage.canvas
                                yPos = MARGIN_TOP
                            }
                            val lineTop = descLayout.getLineTop(lineStart)
                            var lineEnd = lineStart
                            while (lineEnd < descLayout.lineCount) {
                                val nextBottom = descLayout.getLineBottom(lineEnd) - lineTop
                                if (yPos + nextBottom > CONTENT_BOTTOM && lineEnd > lineStart) {
                                    break
                                }
                                lineEnd++
                            }
                            if (lineEnd == lineStart) lineEnd = lineStart + 1

                            val sliceBottom = descLayout.getLineBottom(lineEnd - 1) - lineTop
                            canvas.save()
                            canvas.translate(MARGIN_X, yPos - lineTop)
                            canvas.clipRect(
                                0f,
                                lineTop.toFloat(),
                                usableWidth.toFloat(),
                                descLayout.getLineBottom(lineEnd - 1).toFloat()
                            )
                            descLayout.draw(canvas)
                            canvas.restore()

                            yPos += sliceBottom + 4f
                            lineStart = lineEnd
                        }
                        yPos += 8f
                    }
                }
            }

            yPos += 6f
        }

        document.finishPage(currentPage)

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { out ->
            document.writeTo(out)
        }
        document.close()
        return outputFile
    }

    private fun startNewPage(
        document: PdfDocument,
        pageNumber: Int,
        bookTitle: String,
        footerPaint: Paint,
        dividerPaint: Paint
    ): PdfDocument.Page {
        val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
        val page = document.startPage(pageInfo)
        val canvas = page.canvas

        val footerY = PAGE_HEIGHT - 22f
        canvas.drawLine(MARGIN_X, footerY - 10f, PAGE_WIDTH - MARGIN_X, footerY - 10f, dividerPaint)

        val safeTitle = if (bookTitle.length > 55) bookTitle.take(52) + "..." else bookTitle
        canvas.drawText(safeTitle, MARGIN_X, footerY, footerPaint)

        val pageLabel = "Page $pageNumber"
        val labelWidth = footerPaint.measureText(pageLabel)
        canvas.drawText(pageLabel, PAGE_WIDTH - MARGIN_X - labelWidth, footerY, footerPaint)

        return page
    }

    @Suppress("DEPRECATION")
    private fun createLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        spacingMultiplier: Float
    ): StaticLayout {
        return StaticLayout(
            text,
            paint,
            width,
            Layout.Alignment.ALIGN_NORMAL,
            spacingMultiplier,
            0f,
            false
        )
    }
}

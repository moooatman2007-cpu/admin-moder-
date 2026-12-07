package com.example.export

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.GeneratedReportTable
import java.io.File
import java.io.FileOutputStream

object ReportExportManager {
    fun buildCsvContent(headers: List<String>, rows: List<List<String>>): String {
        val sb = StringBuilder()
        // UTF-8 BOM so Excel renders Arabic cleanly
        sb.append('\uFEFF')
        sb.append(headers.joinToString(",") { escapeCsv(it) }).append("\n")
        for (row in rows) {
            sb.append(row.joinToString(",") { escapeCsv(it) }).append("\n")
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(",") || clean.contains("\"")) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }

    fun exportCsvAndShare(
        context: Context,
        fileNamePrefix: String,
        headers: List<String>,
        rows: List<List<String>>
    ): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "${fileNamePrefix}_${System.currentTimeMillis()}.csv")
        file.writeText(buildCsvContent(headers, rows), Charsets.UTF_8)
        shareFile(context, file, "text/csv", "مشاركة تقرير CSV - MIDAR Admin")
        return file
    }

    fun exportPdfAndShare(
        context: Context,
        fileNamePrefix: String,
        report: GeneratedReportTable
    ): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "${fileNamePrefix}_${System.currentTimeMillis()}.pdf")

        val pdf = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val contentWidth = pageWidth - margin * 2

        val titlePaint = Paint().apply {
            color = Color.rgb(16, 78, 62)
            textSize = 18f
            isFakeBoldText = true
        }
        val subtitlePaint = Paint().apply {
            color = Color.DKGRAY
            textSize = 11f
        }
        val headerPaint = Paint().apply {
            color = Color.BLACK
            textSize = 11f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply {
            color = Color.BLACK
            textSize = 10f
        }
        val linePaint = Paint().apply {
            color = Color.LTGRAY
            strokeWidth = 1f
        }

        var pageNumber = 1
        var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas
        var y = 48f

        canvas.drawText("MIDAR Admin — ${report.category.titleAr}", margin, y, titlePaint)
        y += 20f
        canvas.drawText("الفترة: ${report.range.labelAr}  |  تاريخ التصدير: ${report.generatedAtLabel}", margin, y, subtitlePaint)
        y += 14f
        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += 20f

        if (report.summaryMetrics.isNotEmpty()) {
            canvas.drawText("ملخص المؤشرات:", margin, y, headerPaint)
            y += 16f
            report.summaryMetrics.forEach { (label, valText) ->
                canvas.drawText("• $label: $valText", margin + 8f, y, bodyPaint)
                y += 15f
            }
            y += 8f
            canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
            y += 18f
        }

        val colCount = report.headers.size.coerceAtLeast(1)
        val colWidth = contentWidth / colCount

        fun drawRow(cells: List<String>, paint: Paint) {
            cells.forEachIndexed { idx, cell ->
                val x = margin + idx * colWidth
                val clipped = if (cell.length > 22) cell.take(20) + ".." else cell
                canvas.drawText(clipped, x, y, paint)
            }
            y += 16f
        }

        drawRow(report.headers, headerPaint)
        canvas.drawLine(margin, y - 10f, pageWidth - margin, y - 10f, linePaint)

        for (row in report.rows) {
            if (y > pageHeight - 48f) {
                pdf.finishPage(page)
                pageNumber++
                page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                y = 48f
                drawRow(report.headers, headerPaint)
                canvas.drawLine(margin, y - 10f, pageWidth - margin, y - 10f, linePaint)
            }
            drawRow(row, bodyPaint)
        }

        pdf.finishPage(page)
        FileOutputStream(file).use { out ->
            pdf.writeTo(out)
        }
        pdf.close()

        shareFile(context, file, "application/pdf", "مشاركة تقرير PDF - MIDAR Admin")
        return file
    }

    private fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

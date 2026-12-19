package com.jjm.invoiceprint.print

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.print.PrintAttributes
import android.print.PrintManager
import androidx.core.content.FileProvider
import java.io.File

object PrintHelper {

    /**
     * Opens the Android system print dialog for an A4 PDF (real printers and "Save as PDF").
     * Returns false when the print service cannot be started, so the caller can offer a fallback.
     */
    fun printPdf(context: Context, pdfFile: File, pageCount: Int, jobName: String): Boolean {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
        return try {
            val attributes = PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build()
            printManager.print(jobName, PdfFilePrintAdapter(pdfFile, pageCount), attributes)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Opens the generated PDF in another app; falls back to the system share sheet. */
    fun openPdf(context: Context, pdfFile: File) {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
        }.getOrNull() ?: return
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(viewIntent)
        } catch (_: ActivityNotFoundException) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(sendIntent, null)) }
        } catch (_: Throwable) {
            // No viewer and no chooser available.
        }
    }
}

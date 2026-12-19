package com.jjm.invoiceprint

import com.jjm.invoiceprint.pdf.A4Item
import com.jjm.invoiceprint.pdf.InvoiceProcessor
import com.jjm.invoiceprint.pdf.PdfLayout
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InvoiceProcessorTest {

    private fun createSamplePdf(dir: File, name: String, width: Float, height: Float, rotation: Int = 0): File {
        val file = File(dir, name)
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(width, height))
            if (rotation != 0) page.setRotation(rotation)
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.setNonStrokingColor(0.8f, 0.1f, 0.1f)
                stream.addRect(20f, 20f, width - 40f, height - 40f)
                stream.fill()
            }
            document.save(file)
        }
        return file
    }

    @Test
    fun composesTwoInvoicesPerA4Page() {
        val dir = Files.createTempDirectory("invoices").toFile()
        try {
            val first = createSamplePdf(dir, "first.pdf", 683.15f, 504f)
            val second = createSamplePdf(dir, "second.pdf", 683.15f, 504f)
            val third = createSamplePdf(dir, "third.pdf", 683.15f, 504f)
            val output = File(dir, "out/a4.pdf")

            val pages = InvoiceProcessor.composeA4(
                listOf(A4Item(first, 0), A4Item(second, 0), A4Item(third, 0)),
                output,
            )
            assertEquals(2, pages)
            assertTrue(output.exists())

            PDDocument.load(output).use { document ->
                assertEquals(2, document.numberOfPages)
                repeat(document.numberOfPages) { index ->
                    val box = document.getPage(index).getMediaBox()
                    assertEquals(PdfLayout.PAGE_WIDTH, box.getWidth(), 0.01f)
                    assertEquals(PdfLayout.PAGE_HEIGHT, box.getHeight(), 0.01f)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun handlesRotatedSourcePages() {
        val dir = Files.createTempDirectory("invoices-rot").toFile()
        try {
            val rotated = createSamplePdf(dir, "rotated.pdf", 504f, 683.15f, rotation = 90)
            val output = File(dir, "a4.pdf")
            val pages = InvoiceProcessor.composeA4(listOf(A4Item(rotated, 0)), output)
            assertEquals(1, pages)

            PDDocument.load(rotated).use { document ->
                val size = InvoiceProcessor.displaySize(document.getPage(0))
                // 90° page: displayed as landscape 683.15 x 504.
                assertEquals(683.15f, size.width, 0.01f)
                assertEquals(504f, size.height, 0.01f)
            }
            assertNotNull(InvoiceProcessor.rotationMatrix(90, 504f, 683.15f))
            assertNotNull(InvoiceProcessor.rotationMatrix(270, 504f, 683.15f))
            assertNotNull(InvoiceProcessor.rotationMatrix(180, 504f, 683.15f))
            assertNull(InvoiceProcessor.rotationMatrix(0, 504f, 683.15f))
        } finally {
            dir.deleteRecursively()
        }
    }
}

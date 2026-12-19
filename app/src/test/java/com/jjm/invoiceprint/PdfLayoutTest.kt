package com.jjm.invoiceprint

import com.jjm.invoiceprint.pdf.PdfLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLayoutTest {

    @Test
    fun twoSlotsPerPage() {
        assertEquals(0, PdfLayout.pageCount(0))
        assertEquals(1, PdfLayout.pageCount(1))
        assertEquals(1, PdfLayout.pageCount(2))
        assertEquals(2, PdfLayout.pageCount(3))
        assertEquals(3, PdfLayout.pageCount(6))
    }

    @Test
    fun invoiceFitsCellAndKeepsAspectRatio() {
        // Sample invoice page: 683.15 x 504 pt (241 x 178 mm, landscape).
        val sourceWidth = 683.15f
        val sourceHeight = 504f
        for (slot in 0 until PdfLayout.SLOTS_PER_PAGE) {
            val placement = PdfLayout.place(slot, sourceWidth, sourceHeight)
            assertTrue(placement.width <= PdfLayout.CELL_WIDTH + 0.01f)
            assertTrue(placement.height <= PdfLayout.CELL_HEIGHT + 0.01f)
            assertEquals(sourceWidth / sourceHeight, placement.width / placement.height, 0.001f)
            assertTrue(placement.x >= PdfLayout.MARGIN - 0.01f)
            assertTrue(placement.y >= PdfLayout.cellBottom(slot) - 0.01f)
            assertTrue(placement.y + placement.height <= PdfLayout.cellBottom(slot) + PdfLayout.CELL_HEIGHT + 0.01f)
        }
    }

    @Test
    fun slotsDoNotOverlapAndStayInsidePage() {
        val top = PdfLayout.place(0, 683.15f, 504f)
        val bottom = PdfLayout.place(1, 683.15f, 504f)
        assertTrue(bottom.y + bottom.height < top.y)
        assertEquals(top.x, bottom.x, 0.001f)
        assertTrue(top.y + top.height <= PdfLayout.PAGE_HEIGHT - PdfLayout.MARGIN + 0.01f)
        assertTrue(bottom.y >= PdfLayout.MARGIN - 0.01f)
    }

    @Test
    fun portraitSourceIsCenteredInSlot() {
        val placement = PdfLayout.place(0, 420f, 595f)
        val centerX = placement.x + placement.width / 2f
        assertEquals(PdfLayout.PAGE_WIDTH / 2f, centerX, 0.01f)
        val cellCenterY = PdfLayout.cellBottom(0) + PdfLayout.CELL_HEIGHT / 2f
        assertEquals(cellCenterY, placement.y + placement.height / 2f, 0.01f)
    }
}

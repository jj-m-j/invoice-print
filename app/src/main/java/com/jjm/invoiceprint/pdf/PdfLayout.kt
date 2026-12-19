package com.jjm.invoiceprint.pdf

import kotlin.math.min

/** Geometry of the two-invoices-per-A4 layout, shared by the PDF writer and the screen preview. */
object PdfLayout {
    /** A4 portrait in PostScript points (595.28 x 841.89 pt). */
    const val PAGE_WIDTH = 595.276f
    const val PAGE_HEIGHT = 841.89f

    /** Page margins and the gap between the two invoice cells, in points. */
    const val MARGIN = 12f
    const val GAP = 12f

    const val SLOTS_PER_PAGE = 2
    const val CELL_WIDTH = PAGE_WIDTH - 2f * MARGIN
    const val CELL_HEIGHT = (PAGE_HEIGHT - 2f * MARGIN - GAP) / 2f

    /** A page placed on the sheet; [x]/[y] are the bottom-left corner in PDF points. */
    data class Placement(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val scale: Float,
    )

    /** Bottom edge of a cell in PDF coordinates (origin bottom-left). Slot 0 is the top half. */
    fun cellBottom(slotIndex: Int): Float = if (slotIndex == 0) MARGIN + CELL_HEIGHT + GAP else MARGIN

    /**
     * Fits a [sourceWidth] x [sourceHeight] page (already rotated as displayed) into the given
     * slot, keeping its aspect ratio and centering it inside the cell.
     */
    fun place(slotIndex: Int, sourceWidth: Float, sourceHeight: Float): Placement {
        require(sourceWidth > 0f && sourceHeight > 0f) { "Invalid page size" }
        val scale = min(CELL_WIDTH / sourceWidth, CELL_HEIGHT / sourceHeight)
        val width = sourceWidth * scale
        val height = sourceHeight * scale
        val x = MARGIN + (CELL_WIDTH - width) / 2f
        val y = cellBottom(slotIndex) + (CELL_HEIGHT - height) / 2f
        return Placement(x, y, width, height, scale)
    }

    fun pageCount(slotCount: Int): Int = (slotCount + SLOTS_PER_PAGE - 1) / SLOTS_PER_PAGE
}

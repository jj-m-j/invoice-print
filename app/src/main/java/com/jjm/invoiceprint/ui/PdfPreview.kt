package com.jjm.invoiceprint.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jjm.invoiceprint.R
import com.jjm.invoiceprint.data.InvoiceInfo
import com.jjm.invoiceprint.pdf.PdfLayout
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.roundToInt

data class PreviewSlot(
    val slotIndex: Int,
    val filePath: String,
    val pageIndex: Int,
    val width: Float,
    val height: Float,
)

data class PreviewPage(val slots: List<PreviewSlot>)

/** Flattens the selected invoices into A4 pages of two slots, in list order. */
fun buildPreviewPages(selected: List<InvoiceInfo>): List<PreviewPage> {
    val slots = ArrayList<PreviewSlot>()
    selected.forEach { info ->
        info.pageSizes.forEachIndexed { index, size ->
            slots += PreviewSlot(
                slotIndex = slots.size % PdfLayout.SLOTS_PER_PAGE,
                filePath = info.filePath,
                pageIndex = index,
                width = size.width,
                height = size.height,
            )
        }
    }
    return slots.chunked(PdfLayout.SLOTS_PER_PAGE).map { PreviewPage(it) }
}

private const val PREVIEW_WIDTH_PX = 600

@Composable
fun A4PreviewPager(pages: List<PreviewPage>, modifier: Modifier = Modifier) {
    val pagerState = rememberPagerState(pageCount = { pages.size })
    LaunchedEffect(pages.size) {
        if (pages.isNotEmpty() && pagerState.currentPage > pages.lastIndex) {
            pagerState.scrollToPage(pages.lastIndex)
        }
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
            pageSpacing = 12.dp,
        ) { index ->
            A4PreviewPage(page = pages[index], modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.preview_page_indicator, pagerState.currentPage + 1, pages.size),
            style = COUITheme.textStyles.bodyS,
            color = COUITheme.colorScheme.labelSecondary,
        )
    }
}

@Composable
private fun A4PreviewPage(page: PreviewPage, modifier: Modifier = Modifier) {
    val first = page.slots.getOrNull(0)
    val second = page.slots.getOrNull(1)
    val firstImage by produceState<ImageBitmap?>(null, first?.filePath, first?.pageIndex) {
        value = first?.let { PdfPageRenderer.render(it.filePath, it.pageIndex, PREVIEW_WIDTH_PX) }
    }
    val secondImage by produceState<ImageBitmap?>(null, second?.filePath, second?.pageIndex) {
        value = second?.let { PdfPageRenderer.render(it.filePath, it.pageIndex, PREVIEW_WIDTH_PX) }
    }

    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .aspectRatio(PdfLayout.PAGE_WIDTH / PdfLayout.PAGE_HEIGHT)
            .clip(shape)
            // Paper is white in both light and dark mode; this is a document surface, not a UI area.
            .background(Color.White)
            .border(1.dp, COUITheme.colorScheme.divider, shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawSlot(first, firstImage)
            drawSlot(second, secondImage)
        }
    }
}

private fun DrawScope.drawSlot(slot: PreviewSlot?, bitmap: ImageBitmap?) {
    if (slot == null || bitmap == null) return
    val placement = PdfLayout.place(slot.slotIndex, slot.width, slot.height)
    val scaleX = size.width / PdfLayout.PAGE_WIDTH
    val scaleY = size.height / PdfLayout.PAGE_HEIGHT
    val left = (placement.x * scaleX).roundToInt()
    val top = ((PdfLayout.PAGE_HEIGHT - placement.y - placement.height) * scaleY).roundToInt()
    val width = (placement.width * scaleX).roundToInt()
    val height = (placement.height * scaleY).roundToInt()
    if (width <= 0 || height <= 0) return
    drawImage(
        image = bitmap,
        dstOffset = IntOffset(left, top),
        dstSize = IntSize(width, height),
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(bitmap.width, bitmap.height),
    )
}

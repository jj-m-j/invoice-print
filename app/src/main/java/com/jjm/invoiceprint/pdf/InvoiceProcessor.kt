package com.jjm.invoiceprint.pdf

import androidx.compose.runtime.Immutable
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode

/** Display size of a PDF page in points, after applying the page rotation. */
@Immutable
data class PageSize(val width: Float, val height: Float)

/** Two invoice pages to place on the A4 output. */
data class A4Item(val file: File, val pageIndex: Int)

data class InvoiceMeta(
    val invoiceNumber: String?,
    val issueDate: String?,
    val amount: String?,
    val buyer: String?,
    val seller: String?,
    val documentType: String?,
)

data class ParsedInvoice(
    val pageCount: Int,
    val pageSizes: List<PageSize>,
    val meta: InvoiceMeta,
)

/** Extracts invoice number, date, amount and parties from the PDF text (or the file name). */
object InvoiceMetaParser {
    private val whitespace = Regex("""[\s\u00A0]+""")
    private val invoiceNumberRegex = Regex("""发\s*票\s*号\s*码\s*[:：]\s*(\d{8,24})""")
    private val issueDateRegex = Regex("""开\s*票\s*日\s*期\s*[:：]\s*(\d{4})\s*年\s*(\d{1,2})\s*月\s*(\d{1,2})\s*日""")
    private val totalLabelRegex = Regex("""价\s*税\s*合\s*计""")
    private val lowerAmountRegex = Regex("""小\s*写\s*[)）]?\s*[:：]?\s*[¥￥]?\s*(\d[\d,]*(?:\.\d+)?)""")
    private val buyerRegex = Regex("""(?:购\s*买\s*方\s*名\s*称|购\s*买\s*方)\s*[:：]?\s*([^\s]{2,40})""")
    private val sellerRegex = Regex("""销\s*货\s*单\s*位\s*名\s*称\s*[:：]?\s*([^\s]{2,40})""")
    private val digitsRegex = Regex("""^\d{8,24}$""")
    private val bracketedTypeRegex = Regex("""[（(]([^（()）]*发票[^（()）]*)[）)]""")
    private val bannedNameWords = listOf(
        "统一社会信用", "识别号", "纳税人", "名称", "电话", "地址", "开户", "账号",
        "发票", "数电票", "电子票", "税号", "代码",
    )

    fun parse(text: String, fileName: String): InvoiceMeta {
        val compact = text.replace(whitespace, " ").trim()
        val fileParts = fileNameParts(fileName)

        val invoiceNumber = invoiceNumberRegex.find(compact)?.groupValues?.get(1)
            ?: fileParts.firstOrNull { digitsRegex.matches(it) }

        val dateMatch = issueDateRegex.find(compact)
        val issueDate = dateMatch?.let {
            "%04d-%02d-%02d".format(
                it.groupValues[1].toInt(),
                it.groupValues[2].toInt(),
                it.groupValues[3].toInt(),
            )
        }

        val amount = parseAmount(compact)
        val buyer = cleanName(buyerRegex.find(compact)?.groupValues?.get(1)) ?: fileBuyer(fileParts)
        val seller = cleanName(sellerRegex.find(compact)?.groupValues?.get(1))
        val documentType = fileParts.firstNotNullOfOrNull { parseDocumentType(it) }

        return InvoiceMeta(
            invoiceNumber = invoiceNumber,
            issueDate = issueDate,
            amount = amount,
            buyer = buyer,
            seller = seller,
            documentType = documentType,
        )
    }

    private fun parseAmount(text: String): String? {
        val totalIndex = totalLabelRegex.find(text)?.range?.first
        if (totalIndex != null) {
            val match = lowerAmountRegex.find(text, totalIndex)
            if (match != null && match.range.first - totalIndex <= 100) {
                return normalizeAmount(match.groupValues[1])
            }
        }
        val amounts = lowerAmountRegex.findAll(text)
            .mapNotNull { normalizeAmount(it.groupValues[1]) }
            .toList()
        if (amounts.isEmpty()) return null
        return amounts.maxByOrNull { it.toBigDecimalOrNull() ?: BigDecimal.ZERO }
    }

    private fun normalizeAmount(raw: String): String? {
        val value = raw.replace(",", "").toBigDecimalOrNull() ?: return null
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    private fun fileNameParts(fileName: String): List<String> =
        fileName.substringBeforeLast('.').split('_').map { it.trim() }.filter { it.isNotEmpty() }

    private fun fileBuyer(parts: List<String>): String? {
        if (parts.size < 2) return null
        return cleanName(parts.first())
    }

    private fun parseDocumentType(part: String): String? {
        if (!part.contains("发票")) return null
        val bracketed = bracketedTypeRegex.find(part)?.groupValues?.get(1)
        if (bracketed != null) return bracketed.trim()
        val cleaned = part.replace("数电票", "").replace("电子发票", "").trim(' ', '（', '）', '(', ')')
        return cleaned.ifBlank { null }
    }

    private fun cleanName(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.length in 2..40 } ?: return null
        if (bannedNameWords.any { value.contains(it) }) return null
        if (digitsRegex.matches(value)) return null
        return value
    }
}

/** Reads invoice PDFs and lays their pages out two per A4 sheet. */
object InvoiceProcessor {

    fun inspect(file: File, fileName: String): ParsedInvoice {
        PDDocument.load(file).use { document ->
            val pageCount = document.numberOfPages
            if (pageCount <= 0) {
                return ParsedInvoice(0, emptyList(), InvoiceMeta(null, null, null, null, null, null))
            }
            val pageSizes = (0 until pageCount).map { index -> displaySize(document.getPage(index)) }
            val text = runCatching {
                PDFTextStripper().apply {
                    setStartPage(1)
                    setEndPage(1)
                    setSortByPosition(false)
                }.getText(document)
            }.getOrDefault("")
            return ParsedInvoice(pageCount, pageSizes, InvoiceMetaParser.parse(text, fileName))
        }
    }

    /**
     * Wraps every selected invoice page into a new A4 portrait PDF, two pages per sheet, keeping
     * the original vector content by importing each source page as a Form XObject.
     *
     * @return the number of A4 pages written.
     */
    fun composeA4(items: List<A4Item>, outFile: File): Int {
        require(items.isNotEmpty()) { "No invoice pages to lay out" }
        val pageCount = PdfLayout.pageCount(items.size)
        val openDocuments = HashMap<String, PDDocument>()
        try {
            PDDocument().use { output ->
                val cloneUtility = PDFCloneUtility(output)
                items.chunked(PdfLayout.SLOTS_PER_PAGE).forEach { slots ->
                    val sheet = PDPage(PDRectangle(PdfLayout.PAGE_WIDTH, PdfLayout.PAGE_HEIGHT))
                    output.addPage(sheet)
                    PDPageContentStream(output, sheet).use { stream ->
                        // White sheet background (the page is otherwise transparent).
                        stream.setNonStrokingColor(1f, 1f, 1f)
                        stream.addRect(0f, 0f, PdfLayout.PAGE_WIDTH, PdfLayout.PAGE_HEIGHT)
                        stream.fill()

                        slots.forEachIndexed { slotIndex, item ->
                            val source = openDocuments.getOrPut(item.file.absolutePath) {
                                PDDocument.load(item.file)
                            }
                            val sourcePage = source.getPage(item.pageIndex)
                            val form = importPageAsForm(output, sourcePage, cloneUtility)
                            val size = displaySize(sourcePage)
                            val placement = PdfLayout.place(slotIndex, size.width, size.height)
                            val crop = sourcePage.getCropBox()
                            val rotation = rotationMatrix(sourcePage.getRotation(), crop.getWidth(), crop.getHeight())

                            stream.saveGraphicsState()
                            stream.transform(Matrix.getTranslateInstance(placement.x, placement.y))
                            stream.transform(Matrix.getScaleInstance(placement.scale, placement.scale))
                            if (rotation != null) stream.transform(rotation)
                            stream.drawForm(form)
                            stream.restoreGraphicsState()
                        }
                    }
                }
                output.getDocumentInformation().setTitle("Invoice print")
                outFile.absoluteFile.parentFile?.mkdirs()
                output.save(outFile)
            }
        } finally {
            openDocuments.values.forEach { runCatching { it.close() } }
        }
        return pageCount
    }

    internal fun displaySize(page: PDPage): PageSize {
        val box = page.getCropBox()
        val rotation = normalizedRotation(page.getRotation())
        return if (rotation == 90 || rotation == 270) {
            PageSize(box.getHeight(), box.getWidth())
        } else {
            PageSize(box.getWidth(), box.getHeight())
        }
    }

    internal fun normalizedRotation(rotation: Int): Int = ((rotation % 360) + 360) % 360

    /** Matrix that turns the unrotated page (width x height) into its displayed orientation. */
    internal fun rotationMatrix(rotation: Int, width: Float, height: Float): Matrix? =
        when (normalizedRotation(rotation)) {
            90 -> Matrix(0f, -1f, 1f, 0f, 0f, width)
            180 -> Matrix(-1f, 0f, 0f, -1f, width, height)
            270 -> Matrix(0f, 1f, -1f, 0f, height, 0f)
            else -> null
        }

    private fun importPageAsForm(
        output: PDDocument,
        page: PDPage,
        cloneUtility: PDFCloneUtility,
    ): PDFormXObject {
        val box = page.getCropBox()
        val form = PDFormXObject(output)
        form.setFormType(1)
        form.setBBox(PDRectangle(0f, 0f, box.getWidth(), box.getHeight()))
        page.getResources()?.let { resources ->
            val cloned = cloneUtility.cloneForNewDocument(resources.getCOSObject()) as? COSDictionary
            if (cloned != null) form.setResources(PDResources(cloned))
        }
        val shiftX = box.getLowerLeftX()
        val shiftY = box.getLowerLeftY()
        form.getContentStream().createOutputStream(COSName.FLATE_DECODE).use { target ->
            if (shiftX != 0f || shiftY != 0f) {
                target.write("q 1 0 0 1 ${-shiftX} ${-shiftY} cm\n".toByteArray(Charsets.US_ASCII))
            }
            page.getContents()?.use { source -> source.copyTo(target) }
            if (shiftX != 0f || shiftY != 0f) {
                target.write("\nQ\n".toByteArray(Charsets.US_ASCII))
            }
        }
        return form
    }
}

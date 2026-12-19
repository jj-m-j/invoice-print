package com.jjm.invoiceprint.data

import androidx.compose.runtime.Immutable
import com.jjm.invoiceprint.pdf.PageSize

/** One imported invoice PDF and the metadata read from it. */
@Immutable
data class InvoiceInfo(
    val id: String,
    val fileName: String,
    val filePath: String,
    val invoiceNumber: String?,
    val issueDate: String?,
    val amount: String?,
    val buyer: String?,
    val seller: String?,
    val documentType: String?,
    val pageCount: Int,
    val pageSizes: List<PageSize>,
    val importedAt: Long,
    val sha256: String,
)

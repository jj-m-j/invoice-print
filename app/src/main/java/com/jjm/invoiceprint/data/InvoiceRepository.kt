package com.jjm.invoiceprint.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.jjm.invoiceprint.pdf.A4Item
import com.jjm.invoiceprint.pdf.InvoiceProcessor
import com.jjm.invoiceprint.pdf.PageSize
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class ImportProgress(val done: Int, val total: Int)

sealed interface RepositoryEvent {
    data class ImportFinished(
        val imported: Int,
        val duplicates: Int,
        val failed: Int,
    ) : RepositoryEvent
}

/**
 * Owns the imported invoice list: copies incoming PDFs into app storage, reads their metadata,
 * removes duplicates and persists the index. All PDF work runs on [Dispatchers.IO].
 */
class InvoiceRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storageDir = File(appContext.filesDir, "invoices").apply { mkdirs() }
    private val indexFile = File(storageDir, "index.json")
    private val importMutex = Mutex()

    private val _invoices = MutableStateFlow<List<InvoiceInfo>>(emptyList())
    val invoices: StateFlow<List<InvoiceInfo>> = _invoices.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedIds: StateFlow<Set<String>> = _selectedIds.asStateFlow()

    private val _importProgress = MutableStateFlow<ImportProgress?>(null)
    val importProgress: StateFlow<ImportProgress?> = _importProgress.asStateFlow()

    private val _events = Channel<RepositoryEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        runCatching { PDFBoxResourceLoader.init(appContext) }
        loadIndex()
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            importMutex.withLock { importInternal(uris) }
        }
    }

    private fun importInternal(uris: List<Uri>) {
        val total = uris.size
        var imported = 0
        var duplicates = 0
        var failed = 0
        _importProgress.value = ImportProgress(done = 0, total = total)
        uris.forEachIndexed { index, uri ->
            _importProgress.value = ImportProgress(done = index, total = total)
            var createdFile: File? = null
            try {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Cannot open $uri")
                if (!looksLikePdf(bytes)) {
                    failed++
                    return@forEachIndexed
                }
                val sha = sha256Hex(bytes)
                if (_invoices.value.any { it.sha256 == sha }) {
                    duplicates++
                    return@forEachIndexed
                }
                val displayName = queryDisplayName(uri)
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: "invoice.pdf"
                val id = sha.take(16)
                val destination = File(storageDir, "$id.pdf")
                destination.writeBytes(bytes)
                createdFile = destination

                val parsed = InvoiceProcessor.inspect(destination, displayName)
                val number = parsed.meta.invoiceNumber
                if (number != null && _invoices.value.any { it.invoiceNumber == number }) {
                    destination.delete()
                    createdFile = null
                    duplicates++
                    return@forEachIndexed
                }
                if (parsed.pageCount <= 0) {
                    destination.delete()
                    createdFile = null
                    failed++
                    return@forEachIndexed
                }

                val info = InvoiceInfo(
                    id = id,
                    fileName = displayName,
                    filePath = destination.absolutePath,
                    invoiceNumber = parsed.meta.invoiceNumber,
                    issueDate = parsed.meta.issueDate,
                    amount = parsed.meta.amount,
                    buyer = parsed.meta.buyer,
                    seller = parsed.meta.seller,
                    documentType = parsed.meta.documentType,
                    pageCount = parsed.pageCount,
                    pageSizes = parsed.pageSizes,
                    importedAt = System.currentTimeMillis(),
                    sha256 = sha,
                )
                _invoices.value = _invoices.value + info
                _selectedIds.value = _selectedIds.value + id
                createdFile = null
                imported++
            } catch (e: CancellationException) {
                createdFile?.delete()
                throw e
            } catch (_: Throwable) {
                createdFile?.delete()
                failed++
            }
        }
        saveIndex()
        _importProgress.value = null
        _events.trySend(RepositoryEvent.ImportFinished(imported, duplicates, failed))
    }

    fun setSelected(id: String, selected: Boolean) {
        _selectedIds.value = if (selected) _selectedIds.value + id else _selectedIds.value - id
    }

    fun setAllSelected(selected: Boolean) {
        _selectedIds.value = if (selected) _invoices.value.map { it.id }.toSet() else emptySet()
    }

    fun deleteInvoice(id: String) {
        val target = _invoices.value.firstOrNull { it.id == id } ?: return
        _invoices.value = _invoices.value.filterNot { it.id == id }
        _selectedIds.value = _selectedIds.value - id
        scope.launch {
            importMutex.withLock {
                runCatching { File(target.filePath).delete() }
                saveIndex()
            }
        }
    }

    fun clearAll() {
        val old = _invoices.value
        _invoices.value = emptyList()
        _selectedIds.value = emptySet()
        scope.launch {
            importMutex.withLock {
                old.forEach { runCatching { File(it.filePath).delete() } }
                saveIndex()
            }
        }
    }

    suspend fun buildA4Pdf(invoices: List<InvoiceInfo>, outFile: File): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val items = invoices.flatMap { info ->
                    (0 until info.pageCount).map { page -> A4Item(File(info.filePath), page) }
                }
                require(items.isNotEmpty()) { "No invoices selected" }
                InvoiceProcessor.composeA4(items, outFile)
            }
        }

    private fun loadIndex() {
        runCatching {
            if (!indexFile.exists()) return
            val array = JSONArray(indexFile.readText())
            val loaded = ArrayList<InvoiceInfo>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val filePath = obj.optString("filePath")
                if (id.isEmpty() || filePath.isEmpty() || !File(filePath).exists()) continue
                val sizes = ArrayList<PageSize>()
                obj.optJSONArray("pageSizes")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val size = arr.optJSONObject(j) ?: continue
                        val width = size.optDouble("width").toFloat()
                        val height = size.optDouble("height").toFloat()
                        if (width > 0f && height > 0f) sizes += PageSize(width, height)
                    }
                }
                if (sizes.isEmpty()) continue
                loaded += InvoiceInfo(
                    id = id,
                    fileName = obj.optString("fileName"),
                    filePath = filePath,
                    invoiceNumber = obj.optStringOrNull("invoiceNumber"),
                    issueDate = obj.optStringOrNull("issueDate"),
                    amount = obj.optStringOrNull("amount"),
                    buyer = obj.optStringOrNull("buyer"),
                    seller = obj.optStringOrNull("seller"),
                    documentType = obj.optStringOrNull("documentType"),
                    pageCount = obj.optInt("pageCount", sizes.size),
                    pageSizes = sizes,
                    importedAt = obj.optLong("importedAt"),
                    sha256 = obj.optString("sha256"),
                )
            }
            _invoices.value = loaded
            _selectedIds.value = loaded.map { it.id }.toSet()
        }
    }

    private fun saveIndex() {
        runCatching {
            val array = JSONArray()
            _invoices.value.forEach { info ->
                array.put(JSONObject().apply {
                    put("id", info.id)
                    put("fileName", info.fileName)
                    put("filePath", info.filePath)
                    put("invoiceNumber", info.invoiceNumber ?: JSONObject.NULL)
                    put("issueDate", info.issueDate ?: JSONObject.NULL)
                    put("amount", info.amount ?: JSONObject.NULL)
                    put("buyer", info.buyer ?: JSONObject.NULL)
                    put("seller", info.seller ?: JSONObject.NULL)
                    put("documentType", info.documentType ?: JSONObject.NULL)
                    put("pageCount", info.pageCount)
                    put("pageSizes", JSONArray().apply {
                        info.pageSizes.forEach { size ->
                            put(JSONObject().apply {
                                put("width", size.width.toDouble())
                                put("height", size.height.toDouble())
                            })
                        }
                    })
                    put("importedAt", info.importedAt)
                    put("sha256", info.sha256)
                })
            }
            val text = array.toString()
            val temp = File(storageDir, "index.json.tmp")
            temp.writeText(text)
            if (!temp.renameTo(indexFile)) {
                indexFile.writeText(text)
                temp.delete()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
    }.getOrNull()

    private fun looksLikePdf(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 1024)
        if (limit <= 0) return false
        return String(bytes, 0, limit, Charsets.ISO_8859_1).contains("%PDF-")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4])
                append(HEX[value and 0x0f])
            }
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    companion object {
        private const val HEX = "0123456789abcdef"

        @Volatile
        private var instance: InvoiceRepository? = null

        fun get(context: Context): InvoiceRepository =
            instance ?: synchronized(this) {
                instance ?: InvoiceRepository(context).also { instance = it }
            }
    }
}

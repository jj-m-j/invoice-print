package com.jjm.invoiceprint.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.jjm.invoiceprint.R
import com.jjm.invoiceprint.data.InvoiceInfo
import com.jjm.invoiceprint.data.InvoiceRepository
import com.jjm.invoiceprint.data.RepositoryEvent
import com.jjm.invoiceprint.pdf.PdfLayout
import com.jjm.invoiceprint.print.PrintHelper
import com.jjm.invoiceprint.update.UpdateChannel
import com.jjm.invoiceprint.update.UpdateCheckResult
import com.jjm.invoiceprint.update.UpdateInfo
import com.jjm.invoiceprint.update.UpdateManager
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarScrim
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.VerticalScrollBar
import io.github.suqi8.coui.kmp.basic.rememberScrollBarAdapter
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Add
import io.github.suqi8.coui.kmp.icon.extended.Delete
import io.github.suqi8.coui.kmp.icon.extended.File
import io.github.suqi8.coui.kmp.icon.extended.Info
import io.github.suqi8.coui.kmp.icon.extended.Notes
import io.github.suqi8.coui.kmp.icon.extended.Filter
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
import io.github.suqi8.coui.kmp.interfaces.ExperimentalScrollBarApi
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.overlay.OverlayLoadingDialog
import io.github.suqi8.coui.kmp.preference.CheckboxPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File as JavaFile
import java.time.Instant
import java.time.ZoneId

private const val THUMB_WIDTH_PX = 180

private sealed interface ErrorState {
    data class PrintFailed(val pdfPath: String) : ErrorState
    data class ExportFailed(val detail: String) : ErrorState
}

private sealed interface AutoUpdateState {
    data object Idle : AutoUpdateState
    data class Available(val info: UpdateInfo) : AutoUpdateState
    data class Downloading(val percent: Int) : AutoUpdateState
    data class Failed(val download: Boolean) : AutoUpdateState
}

@OptIn(ExperimentalScrollBarApi::class)
@Composable
fun MainScreen(repository: InvoiceRepository, onOpenAbout: () -> Unit, modifier: Modifier = Modifier) {
    val invoices by repository.invoices.collectAsState()
    val selectedIds by repository.selectedIds.collectAsState()
    val importProgress by repository.importProgress.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var generating by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var errorState by remember { mutableStateOf<ErrorState?>(null) }
    var dateFilter by rememberSaveable { mutableStateOf<String?>(null) }

    val importDates = remember(invoices) {
        invoices.groupBy { importDateKey(it.importedAt) }
            .map { (date, items) -> date to items.size }
            .sortedByDescending { it.first }
    }
    val activeDate = dateFilter?.takeIf { value -> importDates.any { it.first == value } }
    val visibleInvoices = remember(invoices, activeDate) {
        if (activeDate == null) invoices else invoices.filter { importDateKey(it.importedAt) == activeDate }
    }
    val selectedInvoices = remember(visibleInvoices, selectedIds) {
        visibleInvoices.filter { it.id in selectedIds }
    }
    val totalSlots = remember(visibleInvoices) { visibleInvoices.sumOf { it.pageCount } }
    val selectedSlots = remember(selectedInvoices) { selectedInvoices.sumOf { it.pageCount } }
    val a4Pages = PdfLayout.pageCount(selectedSlots)
    val allSelected = visibleInvoices.isNotEmpty() && visibleInvoices.all { it.id in selectedIds }
    val previewPages = remember(selectedInvoices) { buildPreviewPages(selectedInvoices) }

    val updatePrefs = remember(context) { context.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    val packageInfo = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }
    val appVersionName = packageInfo?.versionName?.takeIf { it.isNotBlank() } ?: "1.0.5"
    val appVersionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 1
    var autoUpdate by remember { mutableStateOf<AutoUpdateState>(AutoUpdateState.Idle) }
    var autoUpdateJob by remember { mutableStateOf<Job?>(null) }
    val cancelAutoUpdate: () -> Unit = {
        autoUpdateJob?.cancel()
        autoUpdateJob = null
        UpdateManager.cancel()
        autoUpdate = AutoUpdateState.Idle
    }

    // Cold start: silently check for a newer release; only prompt when one exists.
    LaunchedEffect(Unit) {
        val channel = UpdateChannel.fromId(updatePrefs.getString("channel", null))
        val prefix = updatePrefs.getString("custom_prefix", "") ?: ""
        when (val result = UpdateManager.checkForUpdate(appVersionCode, channel, prefix)) {
            is UpdateCheckResult.Available -> autoUpdate = AutoUpdateState.Available(result.info)
            else -> Unit
        }
    }

    fun startAutoDownload(info: UpdateInfo) {
        autoUpdate = AutoUpdateState.Downloading(0)
        autoUpdateJob = scope.launch {
            val channel = UpdateChannel.fromId(updatePrefs.getString("channel", null))
            val prefix = updatePrefs.getString("custom_prefix", "") ?: ""
            val result = UpdateManager.downloadApk(context, info, channel, prefix) { percent ->
                withContext(Dispatchers.Main) {
                    autoUpdate = AutoUpdateState.Downloading(percent)
                }
            }
            result.onSuccess { file ->
                autoUpdate = AutoUpdateState.Idle
                if (!UpdateManager.installApk(context, file)) {
                    snackbarHostState.showSnackbar(context.getString(R.string.update_install_failed))
                }
            }.onFailure {
                autoUpdate = AutoUpdateState.Failed(download = true)
            }
        }
    }
    val filterItems = buildList {
        add(context.getString(R.string.filter_all_dates, invoices.size))
        importDates.forEach { (date, count) ->
            add(context.getString(R.string.filter_date_item, date, count))
        }
    }
    val filterIndex = if (activeDate == null) 0 else importDates.indexOfFirst { it.first == activeDate } + 1

    LaunchedEffect(repository) {
        repository.events.collect { event ->
            when (event) {
                is RepositoryEvent.ImportFinished -> {
                    val message = when {
                        event.failed > 0 -> context.getString(
                            R.string.import_result_with_failed,
                            event.imported,
                            event.duplicates,
                            event.failed,
                        )
                        event.imported > 0 && event.duplicates > 0 -> context.getString(
                            R.string.import_result_with_duplicates,
                            event.imported,
                            event.duplicates,
                        )
                        event.imported > 0 -> context.getString(R.string.import_result_snackbar, event.imported)
                        event.duplicates > 0 -> context.getString(R.string.import_duplicates_only, event.duplicates)
                        else -> context.getString(R.string.import_failed_only, event.failed)
                    }
                    dateFilter = null
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) repository.importUris(uris)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val targets = selectedInvoices
            generating = true
            scope.launch {
                val outFile = JavaFile(context.cacheDir, "print/invoice_a4_export.pdf").apply { parentFile?.mkdirs() }
                val built = repository.buildA4Pdf(targets, outFile)
                built.onFailure { errorState = ErrorState.ExportFailed(it.message ?: it.javaClass.simpleName) }
                if (built.isSuccess) {
                    val saved = runCatching {
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: error("Cannot open the selected file")
                        output.use { stream -> outFile.inputStream().use { input -> input.copyTo(stream) } }
                    }
                    saved.onSuccess { snackbarHostState.showSnackbar(context.getString(R.string.export_success)) }
                        .onFailure { errorState = ErrorState.ExportFailed(it.message ?: it.javaClass.simpleName) }
                }
                generating = false
            }
        }
    }

    val startImport: () -> Unit = { pickLauncher.launch(arrayOf("application/pdf")) }

    val startPrint: () -> Unit = {
        if (!generating && selectedInvoices.isNotEmpty()) {
            val targets = selectedInvoices
            generating = true
            scope.launch {
                val outFile = JavaFile(context.cacheDir, "print/invoice_a4.pdf").apply { parentFile?.mkdirs() }
                val built = repository.buildA4Pdf(targets, outFile)
                generating = false
                built.onSuccess { pages ->
                    val jobName = context.getString(R.string.print_job_name)
                    val started = PrintHelper.printPdf(context, outFile, pages, jobName)
                    if (!started) errorState = ErrorState.PrintFailed(outFile.absolutePath)
                }.onFailure { errorState = ErrorState.ExportFailed(it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    val startExport: () -> Unit = {
        if (selectedInvoices.isNotEmpty()) {
            exportLauncher.launch(context.getString(R.string.export_file_name, a4Pages))
        }
    }

    CouiPageScaffold(
        title = stringResource(R.string.app_name),
        modifier = modifier,
        wide = isWideWindow(),
        snackbarHostState = snackbarHostState,
        actions = {
            IconButton(onClick = onOpenAbout) {
                Icon(
                    imageVector = COUIIcons.Info,
                    contentDescription = stringResource(R.string.about_title),
                    tint = COUITheme.colorScheme.labelPrimary,
                )
            }
            IconButton(onClick = startImport) {
                Icon(
                    imageVector = COUIIcons.Add,
                    contentDescription = stringResource(R.string.action_import),
                    tint = COUITheme.colorScheme.labelPrimary,
                )
            }
        },
        bottomBar = {
            if (invoices.isNotEmpty()) {
                PrintBottomBar(
                    pageCount = a4Pages,
                    hasSelection = selectedSlots > 0,
                    generating = generating,
                    onExport = startExport,
                    onPrint = startPrint,
                )
            }
        },
    ) { pageScope ->
        Box(Modifier.fillMaxSize()) {
            if (invoices.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.empty_title),
                    subtitle = stringResource(R.string.empty_subtitle),
                    actionText = stringResource(R.string.import_invoices),
                    onActionClick = startImport,
                    illustration = {
                        Icon(
                            imageVector = COUIIcons.File,
                            contentDescription = null,
                            tint = COUITheme.colorScheme.primary,
                            modifier = Modifier.size(72.dp),
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pageScope.contentPadding)
                        .padding(horizontal = 8.dp),
                )
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.couiPageScroll(pageScope),
                        contentPadding = pageScope.contentPadding,
                        flingBehavior = rememberCOUIFlingBehavior(),
                    ) {
                        item(key = "summary") {
                            PreferenceCategory(title = stringResource(R.string.summary_title))
                            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                                CardListGroup {
                                    item {
                                        BasicComponent(
                                            title = stringResource(R.string.summary_selected, selectedSlots, totalSlots),
                                            summary = stringResource(R.string.summary_pages, a4Pages),
                                            startAction = {
                                                Icon(
                                                    imageVector = COUIIcons.Notes,
                                                    contentDescription = null,
                                                    tint = COUITheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            },
                                        )
                                    }
                                    item {
                                        OverlayDropdownPreference(
                                            title = stringResource(R.string.filter_title),
                                            summary = stringResource(R.string.filter_summary),
                                            items = filterItems,
                                            selectedIndex = filterIndex,
                                            onSelectedIndexChange = { index ->
                                                dateFilter = if (index == 0) {
                                                    null
                                                } else {
                                                    importDates.getOrNull(index - 1)?.first
                                                }
                                            },
                                            startAction = {
                                                Icon(
                                                    imageVector = COUIIcons.Filter,
                                                    contentDescription = null,
                                                    tint = COUITheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            },
                                        )
                                    }
                                    item {
                                        BasicComponent(
                                            title = stringResource(
                                                if (allSelected) R.string.action_deselect_all else R.string.action_select_all,
                                            ),
                                            startAction = {
                                                Icon(
                                                    imageVector = COUIIcons.SelectAll,
                                                    contentDescription = null,
                                                    tint = COUITheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            },
                                            onClick = {
                                                visibleInvoices.forEach { invoice -> repository.setSelected(invoice.id, !allSelected) }
                                            },
                                        )
                                    }
                                    item {
                                        BasicComponent(
                                            title = stringResource(R.string.action_clear_all),
                                            startAction = {
                                                Icon(
                                                    imageVector = COUIIcons.Delete,
                                                    contentDescription = null,
                                                    tint = COUITheme.colorScheme.labelSecondary,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            },
                                            onClick = { showClearDialog = true },
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "preview") {
                            PreferenceCategory(title = stringResource(R.string.preview_title))
                            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                                if (previewPages.isEmpty()) {
                                    BasicComponent(
                                        title = stringResource(R.string.preview_empty),
                                        summary = stringResource(R.string.preview_empty_summary),
                                    )
                                } else {
                                    A4PreviewPager(
                                        pages = previewPages,
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    )
                                }
                            }
                        }

                        item(key = "invoice_header") {
                            PreferenceCategory(title = stringResource(R.string.invoice_list_title))
                        }

                        item(key = "invoice_card") {
                            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                                CardListGroup {
                                    visibleInvoices.forEach { invoice ->
                                        item(key = invoice.id) {
                                            InvoiceRow(
                                                invoice = invoice,
                                                checked = invoice.id in selectedIds,
                                                onCheckedChange = { repository.setSelected(invoice.id, it) },
                                                onDelete = { repository.deleteInvoice(invoice.id) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    VerticalScrollBar(
                        adapter = rememberScrollBarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        trackPadding = pageScope.contentPadding,
                    )
                }
            }

            if (invoices.isNotEmpty()) {
                FloatingNavigationBarScrim(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    color = COUITheme.colorScheme.backgroundWithCard,
                )
            }

            OverlayLoadingDialog(
                show = importProgress != null,
                title = stringResource(R.string.importing_title),
                text = importProgress?.let { progress ->
                    stringResource(
                        R.string.importing_progress,
                        (progress.done + 1).coerceAtMost(progress.total),
                        progress.total,
                    )
                },
            )

            OverlayDialog(
                show = showClearDialog,
                title = stringResource(R.string.clear_dialog_title),
                summary = stringResource(R.string.clear_dialog_summary, invoices.size),
                onDismissRequest = { showClearDialog = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = stringResource(R.string.cancel),
                        onClick = { showClearDialog = false },
                    ),
                    positive = null,
                    neutral = DialogButtonBarAction(
                        text = stringResource(R.string.clear),
                        onClick = {
                            showClearDialog = false
                            repository.clearAll()
                        },
                    ),
                )
            }

            val error = errorState
            OverlayDialog(
                show = error != null,
                title = when (error) {
                    is ErrorState.PrintFailed -> stringResource(R.string.print_failed_title)
                    is ErrorState.ExportFailed -> stringResource(R.string.export_failed_title)
                    null -> ""
                },
                summary = when (error) {
                    is ErrorState.PrintFailed -> stringResource(R.string.print_failed_summary)
                    is ErrorState.ExportFailed -> stringResource(R.string.export_failed_summary, error.detail)
                    null -> null
                },
                onDismissRequest = { errorState = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = stringResource(R.string.close),
                        onClick = { errorState = null },
                    ),
                    positive = if (error is ErrorState.PrintFailed) {
                        DialogButtonBarAction(
                            text = stringResource(R.string.open_pdf),
                            recommended = true,
                            onClick = {
                                errorState = null
                                PrintHelper.openPdf(context, JavaFile(error.pdfPath))
                            },
                        )
                    } else {
                        null
                    },
                )
            }

            val auto = autoUpdate
            OverlayLoadingDialog(
                show = auto is AutoUpdateState.Downloading,
                title = stringResource(R.string.update_downloading_title),
                text = if (auto is AutoUpdateState.Downloading) {
                    stringResource(R.string.update_downloading_progress, auto.percent)
                } else {
                    ""
                },
                onDismissRequest = cancelAutoUpdate,
                cancelAction = DialogButtonBarAction(
                    text = stringResource(R.string.cancel),
                    onClick = cancelAutoUpdate,
                ),
            )
            val autoAvailableInfo = (auto as? AutoUpdateState.Available)?.info
            var lastAutoInfo by remember { mutableStateOf<UpdateInfo?>(null) }
            SideEffect { if (autoAvailableInfo != null) lastAutoInfo = autoAvailableInfo }
            OverlayDialog(
                show = autoAvailableInfo != null,
                title = stringResource(R.string.update_available_title, lastAutoInfo?.versionName.orEmpty()),
                summary = stringResource(R.string.update_available_summary, appVersionName),
                onDismissRequest = { autoUpdate = AutoUpdateState.Idle },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = stringResource(R.string.cancel),
                        onClick = { autoUpdate = AutoUpdateState.Idle },
                    ),
                    positive = DialogButtonBarAction(
                        text = stringResource(R.string.update_download),
                        recommended = true,
                        onClick = { autoAvailableInfo?.let { startAutoDownload(it) } },
                    ),
                )
            }
            OverlayDialog(
                show = auto is AutoUpdateState.Failed,
                title = stringResource(R.string.update_download_failed_title),
                summary = stringResource(R.string.update_download_failed_summary),
                onDismissRequest = { autoUpdate = AutoUpdateState.Idle },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = stringResource(R.string.close),
                        onClick = { autoUpdate = AutoUpdateState.Idle },
                    ),
                    positive = DialogButtonBarAction(
                        text = stringResource(R.string.update_open_release),
                        recommended = true,
                        onClick = {
                            autoUpdate = AutoUpdateState.Idle
                            openUrl(context, UpdateManager.RELEASE_PAGE_URL)
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun PrintBottomBar(
    pageCount: Int,
    hasSelection: Boolean,
    generating: Boolean,
    onExport: () -> Unit,
    onPrint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onExport,
                enabled = hasSelection && !generating,
                colors = ButtonDefaults.buttonColors(),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.export_pdf),
                    style = COUITheme.textStyles.buttonL,
                    maxLines = 1,
                )
            }
            Button(
                onClick = onPrint,
                enabled = hasSelection && !generating,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (generating) {
                        stringResource(R.string.working_generating)
                    } else {
                        stringResource(R.string.print_action, pageCount)
                    },
                    style = COUITheme.textStyles.buttonL,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun InvoiceRow(
    invoice: InvoiceInfo,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CheckboxPreference(
        title = invoiceTitle(invoice),
        summary = invoiceSummary(invoice),
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        startAction = { InvoiceThumbnail(invoice) },
        endActions = {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = COUIIcons.Delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = COUITheme.colorScheme.labelSecondary,
                )
            }
        },
    )
}

@Composable
private fun invoiceTitle(invoice: InvoiceInfo): String {
    val parts = listOfNotNull(
        invoice.buyer?.takeIf { it.isNotBlank() },
        invoice.documentType?.takeIf { it.isNotBlank() },
    )
    return when {
        parts.isNotEmpty() -> parts.joinToString(" · ")
        !invoice.invoiceNumber.isNullOrBlank() -> stringResource(R.string.invoice_number_title, invoice.invoiceNumber)
        else -> invoice.fileName
    }
}

@Composable
private fun invoiceSummary(invoice: InvoiceInfo): String {
    val pieces = ArrayList<String>()
    invoice.invoiceNumber?.let { pieces += stringResource(R.string.invoice_number_short, it) }
    invoice.issueDate?.let { pieces += it }
    invoice.amount?.let { pieces += stringResource(R.string.amount_format, it) }
    if (invoice.pageCount > 1) pieces += stringResource(R.string.page_count_short, invoice.pageCount)
    return if (pieces.isEmpty()) invoice.fileName else pieces.joinToString(" · ")
}

@Composable
private fun InvoiceThumbnail(invoice: InvoiceInfo, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(initialValue = null, invoice.id) {
        value = PdfPageRenderer.render(invoice.filePath, 0, THUMB_WIDTH_PX)
    }
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .size(width = 56.dp, height = 42.dp)
            .clip(shape)
            // Paper preview: white in both light and dark mode.
            .background(Color.White)
            .border(1.dp, COUITheme.colorScheme.divider, shape),
        contentAlignment = Alignment.Center,
    ) {
        image?.let { bitmap ->
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun importDateKey(importedAt: Long): String =
    Instant.ofEpochMilli(importedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

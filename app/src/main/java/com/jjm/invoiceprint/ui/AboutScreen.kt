package com.jjm.invoiceprint.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.jjm.invoiceprint.R
import com.jjm.invoiceprint.update.UpdateChannel
import com.jjm.invoiceprint.update.UpdateCheckResult
import com.jjm.invoiceprint.update.UpdateInfo
import com.jjm.invoiceprint.update.UpdateManager
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Download
import io.github.suqi8.coui.kmp.icon.extended.Link
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.overlay.OverlayLoadingDialog
import io.github.suqi8.coui.kmp.preference.AppInfoPreference
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.EditTextPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PROJECT_URL = "https://github.com/jj-m-j/invoice-print"
private const val COUI_URL = "https://github.com/suqi8/coui"

private sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val percent: Int) : UpdateUiState
    data class Failed(val download: Boolean) : UpdateUiState
}

/** Keeps the update dialog across recomposition / predictive-back remounts (in-flight states reset). */
private val UpdateUiStateSaver: Saver<MutableState<UpdateUiState>, Any> = listSaver(
    save = { state ->
        when (val value = state.value) {
            is UpdateUiState.Idle -> listOf("idle")
            is UpdateUiState.Checking -> listOf("checking")
            is UpdateUiState.Available -> listOf(
                "available",
                value.info.versionCode.toString(),
                value.info.versionName,
                value.info.apkUrl,
                value.info.sha256,
                value.info.size.toString(),
            )
            is UpdateUiState.Downloading -> listOf("downloading", value.percent.toString())
            is UpdateUiState.Failed -> listOf("failed", if (value.download) "1" else "0")
        }
    },
    restore = { items ->
        val restored = when (items.firstOrNull()) {
            "available" -> UpdateUiState.Available(
                UpdateInfo(
                    versionCode = items.getOrNull(1)?.toIntOrNull() ?: 0,
                    versionName = items.getOrNull(2).orEmpty(),
                    apkUrl = items.getOrNull(3).orEmpty(),
                    sha256 = items.getOrNull(4).orEmpty(),
                    size = items.getOrNull(5)?.toLongOrNull() ?: 0L,
                ),
            )
            "failed" -> UpdateUiState.Failed(download = items.getOrNull(1) == "1")
            else -> UpdateUiState.Idle
        }
        mutableStateOf(restored)
    },
)

@Composable
fun AboutScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var updateState by rememberSaveable(stateSaver = UpdateUiStateSaver) {
        mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
    }
    var updateJob by remember { mutableStateOf<Job?>(null) }
    val cancelUpdate: () -> Unit = {
        updateJob?.cancel()
        updateJob = null
        UpdateManager.cancel()
        updateState = UpdateUiState.Idle
    }

    val prefs = remember(context) { context.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    var channelId by remember { mutableStateOf(prefs.getString("channel", UpdateChannel.AUTO.id) ?: UpdateChannel.AUTO.id) }
    val channel = UpdateChannel.fromId(channelId)
    var customPrefix by remember { mutableStateOf(prefs.getString("custom_prefix", "") ?: "") }
    val channelItems = listOf(
        stringResource(R.string.update_channel_auto),
        stringResource(R.string.update_channel_github),
        stringResource(R.string.update_channel_jsdelivr),
        stringResource(R.string.update_channel_gitee),
        stringResource(R.string.update_channel_custom),
    )

    val packageInfo = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }
    val versionName = packageInfo?.versionName?.takeIf { it.isNotBlank() } ?: "1.0.1"
    val versionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 1

    val startCheck: () -> Unit = {
        if (updateState !is UpdateUiState.Checking && updateState !is UpdateUiState.Downloading) {
            updateState = UpdateUiState.Checking
            updateJob = scope.launch {
                when (val result = UpdateManager.checkForUpdate(versionCode, channel, customPrefix)) {
                    is UpdateCheckResult.Available -> updateState = UpdateUiState.Available(result.info)
                    is UpdateCheckResult.UpToDate -> {
                        updateState = UpdateUiState.Idle
                        snackbarHostState.showSnackbar(context.getString(R.string.update_latest))
                    }
                    is UpdateCheckResult.Failed -> updateState = UpdateUiState.Failed(download = false)
                }
            }
        }
    }

    fun startDownload(info: UpdateInfo) {
        updateState = UpdateUiState.Downloading(0)
        updateJob = scope.launch {
            val result = UpdateManager.downloadApk(context, info, channel, customPrefix) { percent ->
                withContext(Dispatchers.Main) {
                    updateState = UpdateUiState.Downloading(percent)
                }
            }
            result.onSuccess { file ->
                updateState = UpdateUiState.Idle
                if (!UpdateManager.installApk(context, file)) {
                    snackbarHostState.showSnackbar(context.getString(R.string.update_install_failed))
                }
            }.onFailure {
                updateState = UpdateUiState.Failed(download = true)
            }
        }
    }

    CouiPageScaffold(
        title = stringResource(R.string.about_title),
        modifier = modifier,
        onBack = onBack,
        wide = isWideWindow(),
        snackbarHostState = snackbarHostState,
    ) { pageScope ->
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = rememberLazyListState(),
                modifier = Modifier.couiPageScroll(pageScope),
                contentPadding = pageScope.contentPadding,
                flingBehavior = rememberCOUIFlingBehavior(),
            ) {
                item(key = "app_info") {
                    AppInfoPreference(
                        appName = stringResource(R.string.app_name),
                        appVersion = stringResource(R.string.about_version, versionName),
                        icon = {
                            // Launcher icon brand colour (same as ic_launcher_background), not a UI colour.
                            Box(
                                modifier = Modifier.fillMaxSize().background(Color(0xFF1B6EF3)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_launcher_foreground),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item(key = "update") {
                    PreferenceCategory(title = stringResource(R.string.about_update))
                    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                        CardListGroup {
                            item {
                                BasicComponent(
                                    title = stringResource(R.string.update_check_title),
                                    summary = stringResource(R.string.update_check_summary, versionName),
                                    startAction = {
                                        Icon(
                                            imageVector = COUIIcons.Refresh,
                                            contentDescription = null,
                                            tint = COUITheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    },
                                    onClick = startCheck,
                                )
                            }
                            item {
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.update_channel_title),
                                    summary = stringResource(R.string.update_channel_summary),
                                    items = channelItems,
                                    selectedIndex = channel.ordinal,
                                    onSelectedIndexChange = { index ->
                                        val selected = UpdateChannel.entries.getOrNull(index) ?: UpdateChannel.AUTO
                                        channelId = selected.id
                                        prefs.edit().putString("channel", selected.id).apply()
                                    },
                                    startAction = {
                                        Icon(
                                            imageVector = COUIIcons.Download,
                                            contentDescription = null,
                                            tint = COUITheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    },
                                )
                            }
                            if (channel == UpdateChannel.CUSTOM) {
                                item {
                                    EditTextPreference(
                                        value = customPrefix,
                                        onValueChange = { value ->
                                            val normalized = value.trim()
                                            customPrefix = normalized
                                            prefs.edit().putString("custom_prefix", normalized).apply()
                                        },
                                        title = stringResource(R.string.update_custom_mirror_title),
                                        positiveButtonText = stringResource(R.string.common_ok),
                                        negativeButtonText = stringResource(R.string.cancel),
                                        summary = stringResource(R.string.update_custom_mirror_summary),
                                        hint = UpdateManager.DEFAULT_CUSTOM_PREFIX,
                                        startAction = {
                                            Icon(
                                                imageVector = COUIIcons.Link,
                                                contentDescription = null,
                                                tint = COUITheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "links") {
                    PreferenceCategory(title = stringResource(R.string.about_links))
                    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                        CardListGroup {
                            item {
                                ArrowPreference(
                                    title = stringResource(R.string.app_name),
                                    summary = PROJECT_URL.removePrefix("https://"),
                                    startAction = { LinkIcon() },
                                    onClick = { openUrl(context, PROJECT_URL) },
                                )
                            }
                            item {
                                ArrowPreference(
                                    title = stringResource(R.string.about_coui_title),
                                    summary = COUI_URL.removePrefix("https://"),
                                    startAction = { LinkIcon() },
                                    onClick = { openUrl(context, COUI_URL) },
                                )
                            }
                        }
                    }
                }
            }

            val state = updateState
            val downloading = state is UpdateUiState.Downloading
            OverlayLoadingDialog(
                show = state is UpdateUiState.Checking || downloading,
                title = stringResource(if (downloading) R.string.update_downloading_title else R.string.update_check_title),
                text = if (state is UpdateUiState.Downloading) {
                    stringResource(R.string.update_downloading_progress, state.percent)
                } else {
                    stringResource(R.string.update_checking)
                },
                onDismissRequest = cancelUpdate,
                cancelAction = DialogButtonBarAction(
                    text = stringResource(R.string.cancel),
                    onClick = cancelUpdate,
                ),
            )

            if (state is UpdateUiState.Available) {
                OverlayDialog(
                    show = true,
                    title = stringResource(R.string.update_available_title, state.info.versionName),
                    summary = stringResource(R.string.update_available_summary, versionName),
                    onDismissRequest = { updateState = UpdateUiState.Idle },
                ) {
                    DialogButtonBar(
                        negative = DialogButtonBarAction(
                            text = stringResource(R.string.cancel),
                            onClick = { updateState = UpdateUiState.Idle },
                        ),
                        positive = DialogButtonBarAction(
                            text = stringResource(R.string.update_download),
                            recommended = true,
                            onClick = { startDownload(state.info) },
                        ),
                    )
                }
            }

            if (state is UpdateUiState.Failed) {
                OverlayDialog(
                    show = true,
                    title = stringResource(
                        if (state.download) R.string.update_download_failed_title else R.string.update_failed_title,
                    ),
                    summary = stringResource(
                        if (state.download) R.string.update_download_failed_summary else R.string.update_failed_summary,
                    ),
                    onDismissRequest = { updateState = UpdateUiState.Idle },
                ) {
                    DialogButtonBar(
                        negative = DialogButtonBarAction(
                            text = stringResource(R.string.close),
                            onClick = { updateState = UpdateUiState.Idle },
                        ),
                        positive = DialogButtonBarAction(
                            text = stringResource(R.string.update_open_release),
                            recommended = true,
                            onClick = {
                                updateState = UpdateUiState.Idle
                                openUrl(context, UpdateManager.RELEASE_PAGE_URL)
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkIcon() {
    Icon(
        imageVector = COUIIcons.Link,
        contentDescription = null,
        tint = COUITheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
    )
}

private fun openUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
}

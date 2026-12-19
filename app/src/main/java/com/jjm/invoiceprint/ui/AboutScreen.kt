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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jjm.invoiceprint.R
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Link
import io.github.suqi8.coui.kmp.preference.AppInfoPreference
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.PagerFooterPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior

private const val PROJECT_URL = "https://github.com/jj-m-j/invoice-print"
private const val COUI_URL = "https://github.com/suqi8/coui"

@Composable
fun AboutScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifEmpty { "1.0.0" }
    }
    CouiPageScaffold(
        title = stringResource(R.string.about_title),
        modifier = modifier,
        onBack = onBack,
        wide = isWideWindow(),
    ) { pageScope ->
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
            item(key = "links") {
                PreferenceCategory(title = stringResource(R.string.about_links))
                Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    CardListGroup {
                        item {
                            ArrowPreference(
                                title = stringResource(R.string.about_project_title),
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
            item(key = "footer") {
                PagerFooterPreference(
                    title = stringResource(R.string.about_footer_title),
                    summary = stringResource(R.string.about_footer_summary),
                )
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

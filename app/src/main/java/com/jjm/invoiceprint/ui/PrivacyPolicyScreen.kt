package com.jjm.invoiceprint.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.jjm.invoiceprint.R
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.FullPageStatementDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import io.github.suqi8.coui.kmp.window.WindowUserStatementDialog

/**
 * First-launch privacy policy, shown as COUI's UserStatementDialog (welcome title, app name,
 * message, statement with a clickable privacy link, agree / exit buttons).
 */
@Composable
fun PrivacyPolicyScreen(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPolicyText by rememberSaveable { mutableStateOf(false) }
    if (showPolicyText) {
        PolicyTextPage(onBack = { showPolicyText = false }, modifier = modifier)
    } else {
        WindowUserStatementDialog(
            show = true,
            onConfirm = onAgree,
            onExit = onDecline,
            logo = painterResource(R.drawable.ic_launcher_logo),
            title = stringResource(R.string.privacy_welcome),
            appName = stringResource(R.string.app_name),
            appMessage = stringResource(R.string.privacy_welcome_message),
            statement = rememberPrivacyStatement(onClick = { showPolicyText = true }),
            confirmText = stringResource(R.string.privacy_agree),
            exitText = stringResource(R.string.privacy_decline),
            onDismissRequest = null,
        )
    }
}

@Composable
private fun rememberPrivacyStatement(onClick: () -> Unit): AnnotatedString {
    val lead = stringResource(R.string.privacy_statement_lead)
    val linkText = stringResource(R.string.privacy_link)
    val tail = stringResource(R.string.privacy_statement_tail)
    val linkStyles = FullPageStatementDefaults.linkStyles()
    val currentOnClick by rememberUpdatedState(onClick)
    return remember(lead, linkText, tail, linkStyles) {
        buildAnnotatedString {
            append(lead)
            append(" ")
            withLink(
                LinkAnnotation.Clickable(tag = "privacy", styles = linkStyles) {
                    currentOnClick()
                },
            ) {
                append(linkText)
            }
            append(tail)
        }
    }
}

@Composable
private fun PolicyTextPage(onBack: () -> Unit, modifier: Modifier = Modifier) {
    CouiPageScaffold(
        title = stringResource(R.string.privacy_title),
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
            item(key = "policy") {
                Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    Text(
                        text = stringResource(R.string.privacy_content),
                        modifier = Modifier.padding(16.dp),
                        style = COUITheme.textStyles.bodyM,
                        color = COUITheme.colorScheme.labelPrimary,
                    )
                }
            }
        }
    }
}

package com.jjm.invoiceprint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.buildAnnotatedString
import com.jjm.invoiceprint.R
import io.github.suqi8.coui.kmp.basic.FullPageStatement
import io.github.suqi8.coui.kmp.theme.COUITheme

/** First-launch privacy policy, shown as a COUI full-page statement. */
@Composable
fun PrivacyPolicyScreen(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val content = buildAnnotatedString { append(stringResource(R.string.privacy_content)) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(COUITheme.colorScheme.backgroundWithCard)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        FullPageStatement(
            title = stringResource(R.string.privacy_title),
            content = content,
            primaryButtonText = stringResource(R.string.privacy_agree),
            onPrimaryButtonClick = onAgree,
            secondaryButtonText = stringResource(R.string.privacy_decline),
            onSecondaryButtonClick = onDecline,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

package com.jjm.invoiceprint.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.ThemeController

/** COUI 17 theme following the system light / dark mode. */
@Composable
fun InvoicePrintTheme(content: @Composable () -> Unit) {
    val controller = remember { ThemeController(ColorSchemeMode.System) }
    COUITheme(controller = controller, content = content)
}

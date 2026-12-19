package com.jjm.invoiceprint.ui

import io.github.suqi8.coui.kmp.nav.core.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : NavKey {
    @Serializable
    data object Main : Route

    @Serializable
    data object About : Route
}

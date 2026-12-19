package com.jjm.invoiceprint

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.jjm.invoiceprint.data.InvoiceRepository
import com.jjm.invoiceprint.ui.AboutScreen
import com.jjm.invoiceprint.ui.InvoicePrintTheme
import com.jjm.invoiceprint.ui.MainScreen
import com.jjm.invoiceprint.ui.PrivacyPolicyScreen
import com.jjm.invoiceprint.ui.Route
import io.github.suqi8.coui.kmp.nav.core.NavDisplay
import io.github.suqi8.coui.kmp.nav.core.rememberNavBackStack

class MainActivity : ComponentActivity() {
    private val repository: InvoiceRepository by lazy { InvoiceRepository.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        setContent {
            InvoicePrintTheme {
                val context = LocalContext.current
                val prefs = remember(context) {
                    context.getSharedPreferences("app", Context.MODE_PRIVATE)
                }
                var privacyAccepted by rememberSaveable {
                    mutableStateOf(prefs.getBoolean("privacy_accepted", false))
                }
                if (!privacyAccepted) {
                    PrivacyPolicyScreen(
                        onAgree = {
                            prefs.edit().putBoolean("privacy_accepted", true).apply()
                            privacyAccepted = true
                        },
                        onDecline = { (context as? android.app.Activity)?.finish() },
                    )
                } else {
                    val backStack = rememberNavBackStack<Route>(Route.Main)
                    NavDisplay(
                        backStack = backStack,
                        modifier = Modifier.fillMaxSize(),
                        onBack = { backStack.removeLastOrNull() },
                    ) {
                        entry<Route.Main> {
                            MainScreen(
                                repository = repository,
                                onOpenAbout = { backStack.add(Route.About) },
                            )
                        }
                        entry<Route.About> {
                            AboutScreen(onBack = { backStack.removeLastOrNull() })
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uris = extractUris(intent)
        if (uris.isNotEmpty()) repository.importUris(uris)
    }
}

/** URIs carried by "Open with" (VIEW) and share (SEND / SEND_MULTIPLE) intents. */
internal fun extractUris(intent: Intent?): List<Uri> {
    if (intent == null) return emptyList()
    val result = LinkedHashSet<Uri>()
    when (intent.action) {
        Intent.ACTION_VIEW -> intent.data?.let { result += it }
        Intent.ACTION_SEND -> {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { result += it }
        }
        Intent.ACTION_SEND_MULTIPLE -> {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { result += it }
        }
        else -> return emptyList()
    }
    intent.data?.let { result += it }
    val clip = intent.clipData
    if (clip != null) {
        for (index in 0 until clip.itemCount) {
            clip.getItemAt(index).uri?.let { result += it }
        }
    }
    return result.toList()
}

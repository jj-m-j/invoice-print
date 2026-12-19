package com.jjm.invoiceprint

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.jjm.invoiceprint.data.InvoiceRepository
import com.jjm.invoiceprint.ui.AboutScreen
import com.jjm.invoiceprint.ui.InvoicePrintTheme
import com.jjm.invoiceprint.ui.MainScreen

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
                var showAbout by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showAbout) { showAbout = false }
                if (showAbout) {
                    AboutScreen(onBack = { showAbout = false })
                } else {
                    MainScreen(repository = repository, onOpenAbout = { showAbout = true })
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

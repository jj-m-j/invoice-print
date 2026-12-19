package com.jjm.invoiceprint.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val size: Long,
)

sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object Failed : UpdateCheckResult
}

/**
 * Checks GitHub Releases for a newer APK and downloads it.
 *
 * GitHub is slow or blocked in some networks, so every request tries several sources:
 * jsDelivr mirrors of this repository (update.json on main, the APK on the `apk` branch),
 * raw.githubusercontent.com, GitHub API, and a few public GitHub proxy prefixes.
 */
object UpdateManager {
    private const val REPO = "jj-m-j/invoice-print"
    private const val USER_AGENT = "InvoicePrint-Android"
    const val RELEASE_PAGE_URL = "https://github.com/$REPO/releases/tag/latest-build"

    private val manifestUrls = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO@main/update.json",
        "https://fastly.jsdelivr.net/gh/$REPO@main/update.json",
        "https://gcore.jsdelivr.net/gh/$REPO@main/update.json",
        "https://raw.githubusercontent.com/$REPO/main/update.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/$REPO/main/update.json",
        "https://ghfast.top/https://raw.githubusercontent.com/$REPO/main/update.json",
        "https://ghproxy.net/https://raw.githubusercontent.com/$REPO/main/update.json",
    )

    private val releaseApiUrls = listOf(
        "https://api.github.com/repos/$REPO/releases/tags/latest-build",
        "https://gh-proxy.com/https://api.github.com/repos/$REPO/releases/tags/latest-build",
        "https://ghfast.top/https://api.github.com/repos/$REPO/releases/tags/latest-build",
    )

    private val apkMirrorUrls = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
        "https://fastly.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
        "https://gcore.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
    )

    private val proxyPrefixes = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
    )

    suspend fun checkForUpdate(currentVersionCode: Int): UpdateCheckResult = withContext(Dispatchers.IO) {
        for (url in manifestUrls) {
            val info = runCatching { fetchManifest(url) }.getOrNull()
            if (info != null) return@withContext compare(info, currentVersionCode)
        }
        for (url in releaseApiUrls) {
            val info = runCatching { fetchRelease(url) }.getOrNull()
            if (info != null) return@withContext compare(info, currentVersionCode)
        }
        UpdateCheckResult.Failed
    }

    private fun compare(info: UpdateInfo, currentVersionCode: Int): UpdateCheckResult =
        if (info.versionCode > currentVersionCode) UpdateCheckResult.Available(info) else UpdateCheckResult.UpToDate

    private fun fetchManifest(url: String): UpdateInfo? {
        val text = getText(url) ?: return null
        val json = JSONObject(text)
        return UpdateInfo(
            versionCode = json.optInt("versionCode"),
            versionName = json.optString("versionName"),
            apkUrl = json.optString("apk"),
            sha256 = json.optString("sha256"),
            size = json.optLong("size"),
        ).takeIf { it.versionCode > 0 && it.apkUrl.isNotBlank() }
    }

    private fun fetchRelease(url: String): UpdateInfo? {
        val text = getText(url) ?: return null
        val json = JSONObject(text)
        val body = json.optString("body")
        val versionCode = Regex("""versionCode=(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val versionName = Regex("""versionName=(\S+)""").find(body)?.groupValues?.get(1).orEmpty()
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") == "invoice-print-release.apk") {
                apkUrl = asset.optString("browser_download_url")
                break
            }
        }
        if (apkUrl.isBlank()) return null
        return UpdateInfo(versionCode, versionName, apkUrl, "", 0L)
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: suspend (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "invoice-print-${info.versionName.ifBlank { "update" }}.apk")
        val sources = buildList {
            addAll(apkMirrorUrls)
            if (info.apkUrl.isNotBlank()) {
                add(info.apkUrl)
                proxyPrefixes.forEach { prefix -> add(prefix + info.apkUrl) }
            }
        }
        var lastError: Throwable? = null
        for (source in sources) {
            val temp = File(dir, "download.tmp")
            try {
                val connection = open(source, connectTimeoutMs = 6000, readTimeoutMs = 15000)
                val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.size
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var done = 0L
                        var lastPercent = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0) {
                                val percent = ((done * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    onProgress(percent)
                                }
                            }
                        }
                    }
                }
                connection.disconnect()
                if (info.sha256.isNotBlank() && !sha256(temp).equals(info.sha256, ignoreCase = true)) {
                    temp.delete()
                    lastError = IllegalStateException("Checksum mismatch")
                    continue
                }
                if (!looksLikeApk(temp)) {
                    temp.delete()
                    lastError = IllegalStateException("Not an APK")
                    continue
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                onProgress(100)
                return@withContext Result.success(target)
            } catch (t: Throwable) {
                runCatching { temp.delete() }
                lastError = t
            }
        }
        Result.failure(lastError ?: IllegalStateException("No download source"))
    }

    /** Opens the system package installer for the downloaded APK. */
    fun installApk(context: Context, file: File): Boolean {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun getText(url: String): String? = runCatching {
        val connection = open(url, connectTimeoutMs = 2500, readTimeoutMs = 4000)
        try {
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size > 256 * 1024) null else String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun open(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): HttpURLConnection {
        var current = URL(url)
        var redirects = 0
        while (true) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, application/octet-stream, */*")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = connection.responseCode
            if (code in 300..399 && redirects < 5) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Redirect without location")
                current = URL(current, location)
                redirects++
                continue
            }
            if (code !in 200..299) {
                connection.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            return connection
        }
    }

    private fun looksLikeApk(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(2)
        return runCatching {
            file.inputStream().use { it.read(header) } == 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
        }.getOrDefault(false)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte ->
            val value = byte.toInt() and 0xff
            "%02x".format(value)
        }
    }
}

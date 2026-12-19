package com.jjm.invoiceprint.update

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** Where the app fetches update.json and the APK from. */
enum class UpdateChannel(val id: String) {
    AUTO("auto"),
    GITHUB("github"),
    JSDELIVR("jsdelivr"),
    GITEE("gitee"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromId(id: String?): UpdateChannel = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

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
 * Checks for a newer APK published on GitHub Releases.
 *
 * update.json is signed (ECDSA P-256) and verified with the public key embedded below, and the
 * downloaded APK is checked against the signed SHA-256. Mirrors (Gitee, jsDelivr CDN, a custom
 * GitHub proxy prefix) therefore cannot tamper with the update even if they are untrusted.
 */
object UpdateManager {
    private const val REPO = "jj-m-j/invoice-print"
    private const val GITEE_REPO = "frozen520/invoice-print"
    private const val USER_AGENT = "InvoicePrint-Android"
    const val RELEASE_PAGE_URL = "https://github.com/$REPO/releases/tag/latest-build"
    const val DEFAULT_CUSTOM_PREFIX = "https://your-proxy.example.com/"

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    /** Aborts the in-flight manifest / APK request (used when the user cancels). */
    fun cancel() {
        val connection = activeConnection
        activeConnection = null
        runCatching { connection?.disconnect() }
    }

    /** DER-encoded ECDSA P-256 public key of the update manifest signing key. */
    private const val UPDATE_PUBLIC_KEY_B64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEnuz/VeSnamKFRhZgWN9C2aUEl1w3ZiPJudbVZTD3Wdf/JG2ys4q0JTwStTltKcmB7vkfOATY4CNNn7l1JaazgA=="

    private const val GITHUB_RAW_MANIFEST = "https://raw.githubusercontent.com/$REPO/main/update.json"

    private val giteeManifestUrls = listOf(
        "https://gitee.com/$GITEE_REPO/raw/dist/update.json",
    )

    private val jsdelivrManifestUrls = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO@main/update.json",
        "https://fastly.jsdelivr.net/gh/$REPO@main/update.json",
        "https://gcore.jsdelivr.net/gh/$REPO@main/update.json",
    )

    private val giteeApkUrls = listOf(
        "https://gitee.com/$GITEE_REPO/raw/dist/invoice-print-release.apk",
    )

    private val jsdelivrApkUrls = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
        "https://fastly.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
        "https://gcore.jsdelivr.net/gh/$REPO@apk/invoice-print-release.apk",
    )

    private fun manifestUrls(channel: UpdateChannel, customPrefix: String): List<String> {
        val prefix = normalizePrefix(customPrefix)
        return when (channel) {
            UpdateChannel.GITHUB -> listOf(GITHUB_RAW_MANIFEST)
            UpdateChannel.JSDELIVR -> jsdelivrManifestUrls
            UpdateChannel.GITEE -> giteeManifestUrls
            UpdateChannel.CUSTOM -> if (prefix.isBlank()) listOf(GITHUB_RAW_MANIFEST) else listOf(prefix + GITHUB_RAW_MANIFEST)
            UpdateChannel.AUTO -> buildList {
                add(GITHUB_RAW_MANIFEST)
                addAll(giteeManifestUrls)
                addAll(jsdelivrManifestUrls)
                if (prefix.isNotBlank()) add(prefix + GITHUB_RAW_MANIFEST)
            }
        }
    }

    private fun apkUrls(channel: UpdateChannel, info: UpdateInfo, customPrefix: String): List<String> {
        val prefix = normalizePrefix(customPrefix)
        val github = info.apkUrl.takeIf { it.isNotBlank() }
        return when (channel) {
            UpdateChannel.GITHUB -> listOfNotNull(github)
            UpdateChannel.JSDELIVR -> jsdelivrApkUrls + listOfNotNull(github)
            UpdateChannel.GITEE -> giteeApkUrls + listOfNotNull(github)
            UpdateChannel.CUSTOM -> buildList {
                if (prefix.isNotBlank() && github != null) add(prefix + github)
                if (github != null) add(github)
            }
            UpdateChannel.AUTO -> buildList {
                addAll(giteeApkUrls)
                addAll(jsdelivrApkUrls)
                if (prefix.isNotBlank() && github != null) add(prefix + github)
                if (github != null) add(github)
            }
        }
    }

    private fun normalizePrefix(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    suspend fun checkForUpdate(
        currentVersionCode: Int,
        channel: UpdateChannel,
        customPrefix: String,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        var anySucceeded = false
        for (url in manifestUrls(channel, customPrefix)) {
            currentCoroutineContext().ensureActive()
            val info = try {
                fetchManifest(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: continue
            anySucceeded = true
            if (info.versionCode > currentVersionCode) return@withContext UpdateCheckResult.Available(info)
        }
        if (anySucceeded) UpdateCheckResult.UpToDate else UpdateCheckResult.Failed
    }

    private fun fetchManifest(url: String): UpdateInfo? {
        val text = getText(url) ?: return null
        val wrapper = JSONObject(text)
        val payload = wrapper.optString("payload")
        val signature = wrapper.optString("signature")
        if (payload.isBlank() || signature.isBlank()) return null
        if (!verifySignature(payload, signature)) return null
        val json = JSONObject(payload)
        return UpdateInfo(
            versionCode = json.optInt("versionCode"),
            versionName = json.optString("versionName"),
            apkUrl = json.optString("apk"),
            sha256 = json.optString("sha256"),
            size = json.optLong("size"),
        ).takeIf { it.versionCode > 0 && it.apkUrl.isNotBlank() }
    }

    private fun verifySignature(payload: String, signatureB64: String): Boolean = runCatching {
        val keyBytes = Base64.decode(UPDATE_PUBLIC_KEY_B64, Base64.DEFAULT)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(payload.toByteArray(Charsets.UTF_8))
        verifier.verify(Base64.decode(signatureB64, Base64.DEFAULT))
    }.getOrDefault(false)

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        channel: UpdateChannel,
        customPrefix: String,
        onProgress: suspend (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "invoice-print-${info.versionName.ifBlank { "update" }}.apk")
        val sources = apkUrls(channel, info, customPrefix)
        var lastError: Throwable? = null
        for (source in sources) {
            currentCoroutineContext().ensureActive()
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
                if (activeConnection === connection) activeConnection = null
                connection.disconnect()
                currentCoroutineContext().ensureActive()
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
                if (t is CancellationException) throw t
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
            if (activeConnection === connection) activeConnection = null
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
            activeConnection = connection
            return connection
        }
    }

    private fun looksLikeApk(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(2)
        return runCatching {
            file.inputStream().use { it.read(header) } == 2 &&
                header[0] == 'P'.code.toByte() &&
                header[1] == 'K'.code.toByte()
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
            "%02x".format(byte.toInt() and 0xff)
        }
    }
}

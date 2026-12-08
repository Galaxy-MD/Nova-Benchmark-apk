package com.novamark.omega.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.novamark.omega.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class RemoteReleaseInfo(
    val latestVersion: String,
    val versionCode: Int,
    val apkUrl: String,
    val releaseNotes: String
)

data class UpdateUiState(
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadPct: Int = 0,
    val updateAvailable: Boolean = false,
    val remoteInfo: RemoteReleaseInfo? = null,
    val statusMessage: String = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})"
)

object UpdateManager {
    private const val BASE_URL = "https://novamark-leaderboard.ton-domaine.workers.dev"

    suspend fun checkForUpdate(): Result<RemoteReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("$BASE_URL/version")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
            }
            val code = conn.responseCode
            val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            conn.disconnect()

            if (code !in 200..299) {
                error("HTTP $code")
            }

            val obj = JSONObject(text)
            RemoteReleaseInfo(
                latestVersion = obj.optString("latestVersion", BuildConfig.VERSION_NAME),
                versionCode = obj.optInt("versionCode", BuildConfig.VERSION_CODE),
                apkUrl = obj.optString("apkUrl", ""),
                releaseNotes = obj.optString("releaseNotes", "")
            )
        }
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (apkUrl.isBlank()) error("URL APK manquante")

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updatesDir, "novamark-update.apk")

            val url = URL(apkUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                instanceFollowRedirects = true
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                error("Téléchargement HTTP $code")
            }

            val totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
            var downloadedBytes = 0L

            conn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0L) {
                            val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            withContext(Dispatchers.Main) { onProgress(pct) }
                        }
                    }
                    output.flush()
                }
            }
            conn.disconnect()

            withContext(Dispatchers.Main) {
                onProgress(100)
                val authority = "${context.packageName}.fileprovider"
                val uri = FileProvider.getUriForFile(context, authority, apkFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
            }
        }
    }
}

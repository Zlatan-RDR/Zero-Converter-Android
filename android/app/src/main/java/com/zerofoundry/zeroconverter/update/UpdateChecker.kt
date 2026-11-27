package com.zerofoundry.zeroconverter.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zerofoundry.zeroconverter.BuildConfig
import com.zerofoundry.zeroconverter.MainActivity
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val htmlUrl: String,
    val changelog: String,
    val apkDownloadUrl: String?,
    val expectedSha256: String?,
)

sealed class UpdateCheckState {
    data object Idle : UpdateCheckState()
    data object Checking : UpdateCheckState()
    data object UpToDate : UpdateCheckState()
    data object NoReleasesYet : UpdateCheckState()
    data class Available(val release: ReleaseInfo) : UpdateCheckState()
    data class Downloading(val progressPercent: Int) : UpdateCheckState()
    data class Error(val message: String) : UpdateCheckState()
}

object UpdateRepository {
    private val _state = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val state: StateFlow<UpdateCheckState> = _state.asStateFlow()

    fun setState(newState: UpdateCheckState) {
        _state.value = newState
    }
}

object UpdateChecker {
    private const val WORK_NAME = "zeroconverter_daily_update_check"
    private const val CHANNEL_ID = "zc_app_updates"
    private const val NOTIFICATION_ID = 3001

    fun schedulePeriodic(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    suspend fun checkNow(context: Context, notifyIfAvailable: Boolean): UpdateCheckState =
        withContext(Dispatchers.IO) {
            UpdateRepository.setState(UpdateCheckState.Checking)
            val endpoint = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ZeroConverter-Android/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code == 404) {
                    val state = UpdateCheckState.NoReleasesYet
                    UpdateRepository.setState(state)
                    return@withContext state
                }
                if (code !in 200..299) {
                    val err = UpdateCheckState.Error("HTTP $code")
                    UpdateRepository.setState(err)
                    return@withContext err
                }

                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name")
                val htmlUrl = json.optString("html_url")
                val notes = json.optString("body", "")

                val assetPairs = mutableListOf<Pair<String, String>>()
                var sha256AssetUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name")
                        val url = a.optString("browser_download_url")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            assetPairs.add(name to url)
                        } else if (name.endsWith(".sha256", ignoreCase = true) ||
                            name.contains("SHA256", ignoreCase = true)
                        ) {
                            sha256AssetUrl = url
                        }
                    }
                }
                val apkUrl = selectReleaseApkAsset(assetPairs, Build.SUPPORTED_ABIS)

                val expectedSha = extractSha256FromText(notes)
                    ?: sha256AssetUrl?.let { fetchSha256Asset(it) }

                val current = BuildConfig.VERSION_NAME
                val state = if (isNewerVersion(tag, current)) {
                    val release = ReleaseInfo(
                        tagName = tag,
                        htmlUrl = htmlUrl,
                        changelog = notes,
                        apkDownloadUrl = apkUrl,
                        expectedSha256 = expectedSha,
                    )
                    if (notifyIfAvailable) {
                        postUpdateNotification(context, release)
                    }
                    UpdateCheckState.Available(release)
                } else {
                    UpdateCheckState.UpToDate
                }
                UpdateRepository.setState(state)
                state
            } catch (e: Exception) {
                val err = UpdateCheckState.Error(e.message ?: "Network error")
                UpdateRepository.setState(err)
                err
            }
        }

    /**
     * Downloads APK ONLY after explicit user confirmation, verifies SHA-256 if provided,
     * and launches system installer via FileProvider.
     */
    suspend fun downloadAndInstall(context: Context, release: ReleaseInfo): Result<Unit> =
        withContext(Dispatchers.IO) {
            val url = release.apkDownloadUrl
            if (url.isNullOrBlank()) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return@withContext Result.success(Unit)
            }

            try {
                UpdateRepository.setState(UpdateCheckState.Downloading(0))
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "ZeroConverter-${release.tagName}.apk")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                val total = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L

                conn.inputStream.use { inp ->
                    apkFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = inp.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            if (total > 0) {
                                val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                UpdateRepository.setState(UpdateCheckState.Downloading(pct))
                            }
                        }
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                val expected = release.expectedSha256?.lowercase()
                if (expected != null && actualSha != expected) {
                    apkFile.delete()
                    val msg = "SHA-256 mismatch (expected $expected, got $actualSha)"
                    UpdateRepository.setState(UpdateCheckState.Error(msg))
                    return@withContext Result.failure(SecurityException(msg))
                }

                val apkUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile,
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                UpdateRepository.setState(UpdateCheckState.Available(release))
                Result.success(Unit)
            } catch (e: Exception) {
                UpdateRepository.setState(UpdateCheckState.Error(e.message ?: "Download failed"))
                Result.failure(e)
            }
        }

    fun selectReleaseApkAsset(
        assets: List<Pair<String, String>>,
        supportedAbis: Array<String>,
    ): String? {
        val apks = assets.filter { (name, _) -> name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        val is64Bit = supportedAbis.any { it.contains("64", ignoreCase = true) }
        val preferredToken = if (is64Bit) "arm64" else "arm32"
        return apks.firstOrNull { (name, _) -> name.contains(preferredToken, ignoreCase = true) }?.second
            ?: apks.firstOrNull { (name, _) -> !is64Bit && name.contains("armeabi", ignoreCase = true) }?.second
            ?: apks.firstOrNull { (name, _) -> name.contains("release", ignoreCase = true) }?.second
            ?: apks.first().second
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseSemver(remoteTag)
        val currentParts = parseSemver(currentVersion)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun parseSemver(raw: String): List<Int> =
        raw.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-')
            .split('.')
            .map { it.toIntOrNull() ?: 0 }

    private fun extractSha256FromText(text: String): String? {
        val regex = Regex("""\b([a-fA-F0-9]{64})\b""")
        return regex.find(text)?.groupValues?.getOrNull(1)?.lowercase()
    }

    private fun fetchSha256Asset(url: String): String? = runCatching {
        val text = URL(url).readText()
        extractSha256FromText(text)
    }.getOrNull()

    private fun postUpdateNotification(context: Context, release: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_SETTINGS_ABOUT
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.zc_native_update_title, release.tagName))
            .setContentText(context.getString(R.string.zc_native_update_body))
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }
}

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val settings = AppSettingsRepository(applicationContext)
        if (!settings.state.value.autoUpdateCheck) {
            return Result.success()
        }
        UpdateChecker.checkNow(applicationContext, notifyIfAvailable = true)
        return Result.success()
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * In-app self-updater for AnkiDroid AA. Downloads the latest release APK from GitHub (or reads a
 * user-selected local APK) and installs it via [PackageInstaller.Session], leveraging Device Owner
 * privileges to perform in-place upgrades without requiring a PC or ADB.
 */
object KioskSelfUpdater {
    const val GITHUB_LATEST_RELEASE_API = "https://api.github.com/repos/reimmm/Anki-Android/releases/latest"
    const val GITHUB_APK_DOWNLOAD_URL =
        "https://github.com/reimmm/Anki-Android/raw/apk-download/AnkiDroid-AA-arm64-v8a.apk"
    const val ACTION_SELF_UPDATE_STATUS = "com.ichi2.anki.kiosk.ACTION_SELF_UPDATE_STATUS"
    private const val UPDATE_CACHE_DIR = "self_update"
    private const val UPDATE_APK_FILE = "AnkiDroid-AA-update.apk"
    private const val STATUS_REQUEST_CODE = 29455

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val releaseName: String,
        val apkUrl: String,
    )

    data class ApkMetadata(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
    )

    suspend fun fetchLatestRelease(): Result<ReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request =
                    Request
                        .Builder()
                        .url(GITHUB_LATEST_RELEASE_API)
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "AnkiDroid-AA-Updater")
                        .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val rawBody = response.body.string()
                    if (rawBody.isBlank()) {
                        throw IOException("Empty response body")
                    }
                    parseReleaseJson(rawBody)
                }
            }
        }

    @VisibleForTesting
    internal fun parseReleaseJson(rawJson: String): ReleaseInfo {
        val json = JSONObject(rawJson)
        val tagName = json.optString("tag_name").trim()
        if (tagName.isEmpty()) {
            throw IOException("Missing tag_name in GitHub release JSON")
        }
        val releaseName = json.optString("name").trim().ifEmpty { tagName }
        var apkUrl = GITHUB_APK_DOWNLOAD_URL
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                val downloadUrl = asset.optString("browser_download_url")
                if (assetName.endsWith(".apk") && downloadUrl.startsWith("https://")) {
                    apkUrl = downloadUrl
                    break
                }
            }
        }
        return ReleaseInfo(
            tagName = tagName,
            versionName = tagName.removePrefix("v"),
            releaseName = releaseName,
            apkUrl = apkUrl,
        )
    }

    /**
     * Returns true when [remoteTagOrVersion] represents a newer release than [currentVersionName].
     */
    fun isNewerRelease(
        currentVersionName: String,
        remoteTagOrVersion: String,
    ): Boolean {
        val current = parseVersionKey(currentVersionName)
        val remote = parseVersionKey(remoteTagOrVersion)
        if (current != null && remote != null) {
            for (i in 0 until maxOf(current.baseParts.size, remote.baseParts.size)) {
                val c = current.baseParts.getOrElse(i) { 0 }
                val r = remote.baseParts.getOrElse(i) { 0 }
                if (r != c) return r > c
            }
            return remote.aaSuffix > current.aaSuffix
        }
        return remoteTagOrVersion.trim().removePrefix("v") != currentVersionName.trim().removePrefix("v")
    }

    private data class ParsedVersion(
        val baseParts: List<Int>,
        val aaSuffix: Int,
    )

    private fun parseVersionKey(raw: String): ParsedVersion? {
        val cleaned = raw.trim().removePrefix("v")
        val match = Regex("""^(\d+(?:\.\d+)*)(?:-aa\.(\d+))?""").find(cleaned) ?: return null
        val base = match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
        if (base.isEmpty()) return null
        val suffix = match.groupValues[2].toIntOrNull() ?: 0
        return ParsedVersion(baseParts = base, aaSuffix = suffix)
    }

    suspend fun downloadApkToCache(
        context: Context,
        url: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetFile = prepareUpdateCacheFile(context)
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("User-Agent", "AnkiDroid-AA-Updater")
                        .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val body = response.body
                    val totalBytes = body.contentLength()
                    body.byteStream().use { input ->
                        targetFile.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var downloaded = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                onProgress(downloaded, totalBytes)
                            }
                            output.flush()
                        }
                    }
                }
                verifyZipHeader(targetFile)
                targetFile
            }
        }

    suspend fun copyUriToCache(
        context: Context,
        uri: Uri,
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetFile = prepareUpdateCacheFile(context)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 16 * 1024)
                        output.flush()
                    }
                } ?: throw IOException("Unable to read selected APK file")
                verifyZipHeader(targetFile)
                targetFile
            }
        }

    fun inspectApk(
        context: Context,
        apkFile: File,
    ): Result<ApkMetadata> =
        runCatching {
            val pm = context.packageManager
            val info =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
                } ?: throw IOException("Invalid APK file")
            val versionCode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    info.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
            ApkMetadata(
                packageName = info.packageName,
                versionCode = versionCode,
                versionName = info.versionName.orEmpty(),
            )
        }

    suspend fun installApkFile(
        context: Context,
        apkFile: File,
        fromStoreOrNetwork: Boolean,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val metadata = inspectApk(appCtx, apkFile).getOrThrow()
                if (metadata.packageName != appCtx.packageName) {
                    throw IllegalArgumentException(
                        "Package mismatch: expected ${appCtx.packageName}, got ${metadata.packageName}",
                    )
                }

                val installer = appCtx.packageManager.packageInstaller
                abandonStaleSessions(installer)

                val params =
                    PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(appCtx.packageName)
                        setSize(apkFile.length())
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            setPackageSource(
                                if (fromStoreOrNetwork) {
                                    PackageInstaller.PACKAGE_SOURCE_OTHER
                                } else {
                                    PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE
                                },
                            )
                        }
                    }

                val sessionId = installer.createSession(params)
                val session = installer.openSession(sessionId)
                try {
                    session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                        apkFile.inputStream().use { input ->
                            input.copyTo(out, bufferSize = 32 * 1024)
                        }
                        session.fsync(out)
                    }
                    val callbackIntent =
                        Intent(appCtx, KioskSelfUpdateReceiver::class.java).apply {
                            action = ACTION_SELF_UPDATE_STATUS
                        }
                    val flags =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                        } else {
                            PendingIntent.FLAG_UPDATE_CURRENT
                        }
                    val pendingIntent =
                        PendingIntent.getBroadcast(
                            appCtx,
                            STATUS_REQUEST_CODE,
                            callbackIntent,
                            flags,
                        )
                    Timber.i(
                        "Committing PackageInstaller self-update session %d (versionName=%s, versionCode=%d)",
                        sessionId,
                        metadata.versionName,
                        metadata.versionCode,
                    )
                    session.commit(pendingIntent.intentSender)
                } catch (e: Exception) {
                    runCatching { session.abandon() }
                    throw e
                } finally {
                    runCatching { session.close() }
                }
            }
        }

    fun cleanupCache(context: Context) {
        runCatching {
            File(context.applicationContext.cacheDir, UPDATE_CACHE_DIR).deleteRecursively()
        }
    }

    private fun prepareUpdateCacheFile(context: Context): File {
        val dir = File(context.applicationContext.cacheDir, UPDATE_CACHE_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val target = File(dir, UPDATE_APK_FILE)
        if (target.exists()) {
            target.delete()
        }
        return target
    }

    private fun verifyZipHeader(file: File) {
        if (!file.exists() || file.length() < 4L) {
            throw IOException("Downloaded file is empty or incomplete")
        }
        val header = ByteArray(4)
        file.inputStream().use { it.read(header) }
        if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
            throw IOException("Downloaded file is not a valid APK archive")
        }
    }

    private fun abandonStaleSessions(installer: PackageInstaller) {
        runCatching {
            for (info in installer.mySessions) {
                runCatching { installer.abandonSession(info.sessionId) }
            }
        }
    }
}

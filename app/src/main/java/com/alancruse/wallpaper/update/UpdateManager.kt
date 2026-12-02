package com.alancruse.wallpaper.update

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alancruse.wallpaper.BuildConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

sealed class UpdateStatus {
    data object Idle : UpdateStatus()
    data object Checking : UpdateStatus()
    data class Downloading(val release: ReleaseInfo) : UpdateStatus()
    data class Ready(val release: ReleaseInfo, val apkFile: File) : UpdateStatus()
    data class Installing(val release: ReleaseInfo) : UpdateStatus()
    data object UpToDate : UpdateStatus()
    data class Failed(val message: String) : UpdateStatus()
}

object UpdateManager {
    const val EXTRA_INSTALL_UPDATE = "com.alancruse.wallpaper.update.EXTRA_INSTALL_UPDATE"
    private const val PREFS_NAME = "wallpaper_update"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_READY_VERSION_CODE = "ready_version_code"
    private const val KEY_READY_VERSION_NAME = "ready_version_name"
    private const val KEY_READY_TAG_NAME = "ready_tag_name"
    private const val KEY_READY_APK_URL = "ready_apk_url"
    private const val KEY_READY_APK_SIZE = "ready_apk_size"
    private const val KEY_READY_APK_PATH = "ready_apk_path"
    private const val CHECK_COOLDOWN_MS = 30 * 60_000L

    private val mutex = Mutex()

    @Volatile
    var isAppInForeground: Boolean = false

    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Idle)
        private set

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readyVersionName(context: Context): String? =
        prefs(context).getString(KEY_READY_VERSION_NAME, null)

    private fun saveReady(context: Context, release: ReleaseInfo, apkFile: File) {
        prefs(context).edit()
            .putInt(KEY_READY_VERSION_CODE, release.versionCode)
            .putString(KEY_READY_VERSION_NAME, release.versionName)
            .putString(KEY_READY_TAG_NAME, release.tagName)
            .putString(KEY_READY_APK_URL, release.apkUrl)
            .putLong(KEY_READY_APK_SIZE, release.apkSize)
            .putString(KEY_READY_APK_PATH, apkFile.absolutePath)
            .apply()
        status = UpdateStatus.Ready(release, apkFile)
    }

    fun clearReady(context: Context) {
        prefs(context).edit()
            .remove(KEY_READY_VERSION_CODE)
            .remove(KEY_READY_VERSION_NAME)
            .remove(KEY_READY_TAG_NAME)
            .remove(KEY_READY_APK_URL)
            .remove(KEY_READY_APK_SIZE)
            .remove(KEY_READY_APK_PATH)
            .apply()
        status = UpdateStatus.Idle
    }

    private fun loadReady(context: Context): Pair<ReleaseInfo, File>? {
        val p = prefs(context)
        val vc = p.getInt(KEY_READY_VERSION_CODE, -1)
        val vn = p.getString(KEY_READY_VERSION_NAME, null) ?: return null
        val path = p.getString(KEY_READY_APK_PATH, null) ?: return null
        if (vc <= BuildConfig.VERSION_CODE) {
            clearReady(context)
            return null
        }
        val file = File(path)
        val size = p.getLong(KEY_READY_APK_SIZE, -1L)
        if (!file.isFile || file.length() <= 0L || (size > 0L && file.length() != size)) {
            clearReady(context)
            return null
        }
        val release = ReleaseInfo(
            versionCode = vc,
            versionName = vn,
            tagName = p.getString(KEY_READY_TAG_NAME, "v$vn") ?: "v$vn",
            apkUrl = p.getString(KEY_READY_APK_URL, "") ?: "",
            apkSize = size,
            releaseNotes = "",
        )
        return release to file
    }

    fun restoreReadyState(context: Context) {
        val ready = loadReady(context)
        if (ready != null) {
            status = UpdateStatus.Ready(ready.first, ready.second)
        } else if (status is UpdateStatus.Ready || status is UpdateStatus.Installing) {
            status = UpdateStatus.Idle
        }
    }

    fun installReadyIfAvailable(context: Context): Boolean {
        val ready = (status as? UpdateStatus.Ready)?.let { it.release to it.apkFile }
            ?: loadReady(context)
            ?: return false
        val (release, file) = ready
        status = UpdateStatus.Installing(release)
        val committed = UpdateInstaller.install(context.applicationContext, file, release.versionCode, fromBackground = false)
        if (!committed) {
            status = UpdateStatus.Ready(release, file)
        }
        return committed
    }

    suspend fun checkOnStart(context: Context) {
        val appCtx = context.applicationContext
        restoreReadyState(appCtx)
        val p = prefs(appCtx)
        val now = System.currentTimeMillis()
        if (now - p.getLong(KEY_LAST_CHECK_MS, 0L) < CHECK_COOLDOWN_MS) return

        mutex.withLock {
            val latestCheck = p.getLong(KEY_LAST_CHECK_MS, 0L)
            if (System.currentTimeMillis() - latestCheck < CHECK_COOLDOWN_MS) return
            p.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

            val release = UpdateChecker.check() ?: return
            downloadAndCommitForeground(appCtx, release)
        }
    }

    suspend fun manualCheckAndInstall(context: Context) {
        val appCtx = context.applicationContext
        mutex.withLock {
            status = UpdateStatus.Checking
            prefs(appCtx).edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
            when (val res = UpdateChecker.checkResult()) {
                is UpdateCheckResult.UpToDate -> {
                    clearReady(appCtx)
                    status = UpdateStatus.UpToDate
                }
                is UpdateCheckResult.Error -> status = UpdateStatus.Failed(res.message)
                is UpdateCheckResult.UpdateAvailable -> downloadAndCommitForeground(appCtx, res.release)
            }
        }
    }

    private suspend fun downloadAndCommitForeground(appCtx: Context, release: ReleaseInfo) {
        val existing = loadReady(appCtx)
        val file = if (existing != null && existing.first.versionCode == release.versionCode) {
            existing.second
        } else {
            status = UpdateStatus.Downloading(release)
            UpdateInstaller.downloadApk(appCtx, release)
        }
        if (file == null) {
            status = UpdateStatus.Failed("Download failed")
            return
        }
        saveReady(appCtx, release, file)
        status = UpdateStatus.Installing(release)
        val committed = UpdateInstaller.install(appCtx, file, release.versionCode, fromBackground = false)
        if (!committed) {
            status = UpdateStatus.Ready(release, file)
        }
    }

    suspend fun backgroundCheckAndPrepare(context: Context) {
        val appCtx = context.applicationContext
        mutex.withLock {
            prefs(appCtx).edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
            val release = UpdateChecker.check() ?: return
            val existing = loadReady(appCtx)
            val file = if (existing != null && existing.first.versionCode == release.versionCode) {
                existing.second
            } else {
                status = UpdateStatus.Downloading(release)
                UpdateInstaller.downloadApk(appCtx, release)
            }
            if (file == null) {
                restoreReadyState(appCtx)
                return
            }
            saveReady(appCtx, release, file)
            val canSilentInstall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                appCtx.packageManager.canRequestPackageInstalls()
            if (canSilentInstall) {
                val committed = UpdateInstaller.install(appCtx, file, release.versionCode, fromBackground = true)
                if (!committed) {
                    UpdateNotifier.showUpdateReady(appCtx, release.versionName)
                }
            } else {
                UpdateNotifier.showUpdateReady(appCtx, release.versionName)
            }
        }
    }
}

package com.alancruse.wallpaper.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object UpdateInstaller {
    private const val TAG = "UpdateInstaller"
    private const val UPDATES_DIR = "updates"
    const val EXTRA_FROM_BACKGROUND = "com.alancruse.wallpaper.update.EXTRA_FROM_BACKGROUND"
    const val EXTRA_VERSION_CODE = "com.alancruse.wallpaper.update.EXTRA_VERSION_CODE"

    suspend fun downloadApk(context: Context, release: ReleaseInfo): File? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
        val target = File(dir, "WallPaper-${release.versionCode}.apk")
        if (target.isFile && target.length() > 0L && (release.apkSize <= 0L || target.length() == release.apkSize)) {
            dir.listFiles()?.filter { it.absolutePath != target.absolutePath }?.forEach { it.delete() }
            return@withContext target
        }

        // Remove stale APKs / partial downloads before downloading the new release.
        dir.listFiles()?.forEach { it.deleteRecursively() }
        val part = File(dir, "WallPaper-${release.versionCode}.apk.part")

        var conn: HttpURLConnection? = null
        try {
            conn = openWithRedirects(release.apkUrl)
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "APK download failed with HTTP $code")
                return@withContext null
            }
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            val bytes = part.length()
            if (bytes <= 0L || (release.apkSize > 0L && bytes != release.apkSize)) {
                Log.w(TAG, "Downloaded APK size mismatch: got=$bytes expected=${release.apkSize}")
                part.delete()
                return@withContext null
            }
            if (!part.renameTo(target)) {
                Log.w(TAG, "Failed to rename downloaded APK to ${target.name}")
                part.delete()
                return@withContext null
            }
            target
        } catch (e: Exception) {
            Log.w(TAG, "APK download failed", e)
            part.delete()
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun openWithRedirects(initialUrl: String, maxRedirects: Int = 5): HttpURLConnection {
        var current = initialUrl
        repeat(maxRedirects + 1) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WallPaper-Updater")
                connectTimeout = 15_000
                readTimeout = 60_000
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Redirect missing Location header")
                current = URL(URL(current), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects downloading APK")
    }

    fun install(context: Context, apkFile: File, versionCode: Int, fromBackground: Boolean = false): Boolean {
        if (!apkFile.isFile || apkFile.length() <= 0L) return false
        val packageInstaller = context.packageManager.packageInstaller
        var session: PackageInstaller.Session? = null
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)
            apkFile.inputStream().use { input ->
                session.openWrite("base.apk", 0L, apkFile.length()).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    session.fsync(output)
                }
            }
            val callbackIntent = Intent(context, UpdateResultReceiver::class.java).apply {
                putExtra(EXTRA_FROM_BACKGROUND, fromBackground)
                putExtra(EXTRA_VERSION_CODE, versionCode)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
            true
        } catch (e: Exception) {
            Log.w(TAG, "PackageInstaller commit failed", e)
            try {
                session?.abandon()
            } catch (_: Exception) {
            }
            false
        }
    }
}

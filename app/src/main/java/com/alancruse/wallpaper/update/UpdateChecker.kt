package com.alancruse.wallpaper.update

import android.util.Log
import com.alancruse.wallpaper.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val tagName: String,
    val apkUrl: String,
    val apkSize: Long,
    val releaseNotes: String,
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private val BODY_VERSION_CODE_REGEX = Regex("""(?im)^\s*versionCode\s*:\s*(\d+)\b""")
    private val TAG_TRAILING_NUMBER_REGEX = Regex("""(\d+)\s*$""")

    /**
     * Parses `versionCode: <n>` from the release body, falling back to the trailing number
     * in [tagName] (for example, `v3.5.104` -> `104`).
     */
    fun parseVersionCode(body: String?, tagName: String?): Int? {
        if (!body.isNullOrBlank()) {
            val match = BODY_VERSION_CODE_REGEX.find(body)
            val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (parsed != null) return parsed
        }
        if (!tagName.isNullOrBlank()) {
            val match = TAG_TRAILING_NUMBER_REGEX.find(tagName.trim())
            val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    /** Parses a GitHub Releases `/releases/latest` JSON payload into [ReleaseInfo]. */
    fun parseLatestRelease(jsonText: String): ReleaseInfo? {
        val obj = JSONObject(jsonText)
        if (obj.optBoolean("draft", false)) return null

        val tagName = obj.optString("tag_name", "").trim()
        val body = obj.optString("body", "")
        val versionCode = parseVersionCode(body, tagName) ?: return null
        val versionName = tagName.removePrefix("v").removePrefix("V").ifBlank { versionCode.toString() }

        val assets = obj.optJSONArray("assets") ?: return null
        var apkUrl = ""
        var apkSize = -1L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                apkUrl = url
                apkSize = asset.optLong("size", -1L)
                break
            }
        }
        if (apkUrl.isBlank()) return null

        return ReleaseInfo(
            versionCode = versionCode,
            versionName = versionName,
            tagName = tagName,
            apkUrl = apkUrl,
            apkSize = apkSize,
            releaseNotes = body,
        )
    }

    suspend fun checkResult(currentVersionCode: Int = BuildConfig.VERSION_CODE): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WallPaper-Updater")
                    connectTimeout = 10_000
                    readTimeout = 15_000
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    Log.w(TAG, "GitHub release check failed with HTTP $code")
                    return@withContext UpdateCheckResult.Error(
                        if (code == 404) "No releases published" else "HTTP $code"
                    )
                }
                val payload = conn.inputStream.bufferedReader().use { it.readText() }
                val release = parseLatestRelease(payload)
                    ?: return@withContext UpdateCheckResult.Error("No APK found in latest release")
                if (release.versionCode > currentVersionCode) {
                    UpdateCheckResult.UpdateAvailable(release)
                } else {
                    UpdateCheckResult.UpToDate
                }
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                UpdateCheckResult.Error("Check failed")
            } finally {
                conn?.disconnect()
            }
        }

    suspend fun check(currentVersionCode: Int = BuildConfig.VERSION_CODE): ReleaseInfo? =
        (checkResult(currentVersionCode) as? UpdateCheckResult.UpdateAvailable)?.release
}

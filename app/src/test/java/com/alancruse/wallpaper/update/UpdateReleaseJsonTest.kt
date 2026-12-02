package com.alancruse.wallpaper.update

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateReleaseJsonTest {

    @Test
    fun parsesLatestReleaseJsonAndPicksFirstApkAsset() {
        val json = """
            {
              "tag_name": "v3.5.108",
              "draft": false,
              "body": "Shipped self-updater\n\nversionCode: 108",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://example.com/checksums.txt"
                },
                {
                  "name": "WallPaper-3.5.108.apk",
                  "size": 12345678,
                  "browser_download_url": "https://example.com/WallPaper-3.5.108.apk"
                }
              ]
            }
        """.trimIndent()

        val release = UpdateChecker.parseLatestRelease(json)
        assertNotNull(release)
        assertEquals(108, release!!.versionCode)
        assertEquals("3.5.108", release.versionName)
        assertEquals("v3.5.108", release.tagName)
        assertEquals("https://example.com/WallPaper-3.5.108.apk", release.apkUrl)
        assertEquals(12345678L, release.apkSize)
    }

    @Test
    fun fallsBackToTagVersionAndIgnoresMissingApkOrDraft() {
        val tagFallbackJson = """
            {
              "tag_name": "v3.5.112",
              "draft": false,
              "body": "Commit message only",
              "assets": [
                {
                  "name": "app.APK",
                  "size": 999,
                  "browser_download_url": "https://example.com/app.APK"
                }
              ]
            }
        """.trimIndent()
        val parsed = UpdateChecker.parseLatestRelease(tagFallbackJson)
        assertNotNull(parsed)
        assertEquals(112, parsed!!.versionCode)

        val noApkJson = """
            {
              "tag_name": "v3.5.113",
              "draft": false,
              "body": "versionCode: 113",
              "assets": []
            }
        """.trimIndent()
        assertNull(UpdateChecker.parseLatestRelease(noApkJson))

        val draftJson = """
            {
              "tag_name": "v3.5.114",
              "draft": true,
              "body": "versionCode: 114",
              "assets": [
                {
                  "name": "WallPaper-3.5.114.apk",
                  "size": 100,
                  "browser_download_url": "https://example.com/WallPaper-3.5.114.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(UpdateChecker.parseLatestRelease(draftJson))
    }
}

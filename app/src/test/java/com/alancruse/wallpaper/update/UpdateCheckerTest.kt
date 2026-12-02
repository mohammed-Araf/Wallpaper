package com.alancruse.wallpaper.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun parsesVersionCodeFromReleaseBody() {
        val body = """
            Fix liquid glass tint on canvas toolbar

            versionCode: 142
        """.trimIndent()
        assertEquals(142, UpdateChecker.parseVersionCode(body, "v3.5.999"))
    }

    @Test
    fun parsesVersionCodeCaseInsensitiveWithCrlfAndWhitespace() {
        val body = "Some release notes\r\n  VERSIONCODE :  205  \r\nMore notes"
        assertEquals(205, UpdateChecker.parseVersionCode(body, "v3.5.1"))
    }

    @Test
    fun fallsBackToTrailingNumberInTagWhenBodyMissingVersionCode() {
        assertEquals(104, UpdateChecker.parseVersionCode("Bug fixes and polish", "v3.5.104"))
        assertEquals(17, UpdateChecker.parseVersionCode(null, "release-17"))
        assertEquals(8, UpdateChecker.parseVersionCode("", "8"))
    }

    @Test
    fun returnsNullWhenNeitherBodyNorTagHasVersionCode() {
        assertNull(UpdateChecker.parseVersionCode("No numbers here", "latest"))
        assertNull(UpdateChecker.parseVersionCode(null, null))
    }
}

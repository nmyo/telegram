package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    private val tag = "nerogram-v2.0.45"
    private val url = "https://github.com/nmyo/telegram/releases/download/$tag/$tag.apk"
    private fun release(link: String) = JSONObject().put("tag_name", tag).put("assets",
        JSONArray().put(JSONObject().put("browser_download_url", link)))

    @Test fun readsOnlyTheOfficialProjectVersion() {
        assertEquals("1.8.73", parseTdVersion("cmake_minimum_required(VERSION 3.10)\nproject(TDLib VERSION 1.8.73 LANGUAGES CXX C)"))
        assertTrue(runCatching { parseTdVersion("project(Other VERSION 1.8.73 LANGUAGES C)") }.isFailure)
    }

    @Test fun checksumIsBoundToTheExactAsset() {
        val hash = "af".repeat(32)
        assertEquals(hash, expectedDigest("$hash  $tag.apk\n", "$tag.apk"))
        assertThrows(IllegalArgumentException::class.java) { expectedDigest("$hash  other.apk", "$tag.apk") }
        assertThrows(IllegalArgumentException::class.java) { expectedDigest("abc  $tag.apk", "$tag.apk") }
    }

    @Test fun comparesNumericComponents() {
        val update = parseRelease(release(url))
        assertEquals(url, update.download)
        assertTrue(update.newerThan("2.0.9"))
        assertTrue(update.newerThan("1.99.99"))
        assertFalse(update.newerThan("2.0.45"))
        assertFalse(update.newerThan("2.1.0"))
    }

    @Test fun ignoresUntrustedOrUnfinishedAssets() {
        for (invalid in listOf(release(url + ".sha256"), release(url.replace("github.com", "example.org")),
            release(url).put("draft", true), release(url).put("prerelease", true))) {
            assertTrue(runCatching { parseRelease(invalid) }.isFailure)
        }
    }
}

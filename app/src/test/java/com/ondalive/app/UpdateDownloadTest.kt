package com.ondalive.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URL
import java.util.concurrent.CancellationException

class UpdateDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val json = """{"versionCode":29,"versionName":"1.5.13","sizeBytes":3,"sha256":"$hash","notes":"Try this"}"""
    private val release = parseRelease(json)

    @Test
    fun acceptsPublisherManifestAndRejectsBadMetadata() {
        assertEquals(OndaRelease(29, "1.5.13", 3, hash, "Try this"), release)
        for (invalid in listOf(
            json.replace(hash, "unknown"), json.replace("1.5.13", "unknown"),
            json.replace(":29,", ":0,"), json.replace(":3,", ":134217729,"), json.replace(":3,", ":-1,"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { parseRelease(invalid) }
        }
    }

    @Test
    fun allowsOnlyHttpsGithubAssetLocations() {
        assertTrue(isUpdateUrl(URL("https://github.com/lp-rm/onda/releases/latest/download/Onda.apk")))
        assertTrue(isUpdateUrl(URL("https://release-assets.githubusercontent.com/a?signature=example")))
        for (url in listOf("http://github.com", "https://github.com.example.org", "https://example.org@github.com",
            "https://github.com:9090", "file:///tmp/app.apk")) assertFalse(isUpdateUrl(URL(url)))
    }

    @Test
    fun reusesVerifiedCacheButReplacesDamagedFiles() {
        val dir = folder.root
        var downloads = 0
        fun fetch() = verifiedDownload(dir, release, {}) {
            downloads++
            it("abc".byteInputStream())
        }
        val file = fetch()
        assertEquals("abc", fetch().readText())
        assertEquals(1, downloads)
        file.writeText("bad")
        assertEquals("abc", fetch().readText())
        assertEquals(2, downloads)
    }

    @Test
    fun neverOffersPartialOversizedOrTamperedDownloads() {
        for (content in listOf("ab", "abcd", "xyz")) {
            assertTrue(runCatching {
                verifiedDownload(folder.root, release, {}) { it(content.byteInputStream()) }
            }.isFailure)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun cancellationDuringDownloadLeavesNoInstaller() {
        var calls = 0
        assertThrows(CancellationException::class.java) {
            verifiedDownload(folder.root, release, { if (++calls > 2) throw CancellationException() }) {
                it("abc".byteInputStream())
            }
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}

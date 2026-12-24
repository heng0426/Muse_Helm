package com.musehelm.app

import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.UpdateException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateManifestTest {

    private val validSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun parsesValidManifestAndNormalizesFields() {
        val parsed = AndroidUpdateManifest.fromFields(
            versionCode = 3L,
            versionName = " 1.2.0 ",
            fileName = " ",
            sha256 = validSha.uppercase(),
            sizeBytes = 12_345_678L,
            minSdk = 28,
            changelog = listOf(" 新增局域网升级 ", "  "),
            publishedAt = " 2026-12-18 ",
        )

        assertEquals(3L, parsed.versionCode)
        assertEquals("1.2.0", parsed.versionName)
        assertEquals("Muse_Helm-android.apk", parsed.fileName)
        assertEquals(validSha, parsed.sha256)
        assertEquals(12_345_678L, parsed.sizeBytes)
        assertEquals(listOf("新增局域网升级"), parsed.changelog)
        assertEquals("2026-12-18", parsed.publishedAt)
    }

    @Test(expected = UpdateException::class)
    fun rejectsMalformedSha256() {
        AndroidUpdateManifest.fromFields(
            versionCode = 3L,
            versionName = "1.2.0",
            fileName = "Muse_Helm-android.apk",
            sha256 = "too-short",
            sizeBytes = 1000L,
        )
    }

    @Test(expected = UpdateException::class)
    fun rejectsNonPositiveVersionCode() {
        AndroidUpdateManifest.fromFields(
            versionCode = 0L,
            versionName = "1.2.0",
            fileName = "Muse_Helm-android.apk",
            sha256 = validSha,
            sizeBytes = 1000L,
        )
    }

    @Test
    fun parseOrNullHandlesNullInput() {
        assertNull(AndroidUpdateManifest.parseOrNull(null))
    }
}

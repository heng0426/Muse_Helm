package com.musehelm.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateResolutionLogicTest {

    private val shaA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val shaB = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

    private fun sampleManifest(
        code: Long,
        name: String,
        source: UpdateSource,
        sha: String = shaA,
        minSdk: Int = 28,
        urls: List<DownloadCandidate> = emptyList(),
    ) = AndroidUpdateManifest(
        versionCode = code,
        versionName = name,
        fileName = "Muse_Helm-android.apk",
        sha256 = sha,
        sizeBytes = 3_800_000L,
        minSdk = minSdk,
        changelog = listOf("更新 $name"),
        publishedAt = "2026-12-25",
        source = source,
        downloadUrls = urls,
    )

    @Test
    fun prefersPcOnTieAndAttachesCloudFallbackWhenShaMatches() {
        val cloudUrls = listOf(DownloadCandidate("https://api.github.com/assets/1", true))
        val pc = sampleManifest(22, "2.8.0", UpdateSource.PC_LAN, sha = shaA)
        val cloud = sampleManifest(22, "2.8.0", UpdateSource.CLOUD_GITHUB, sha = shaA, urls = cloudUrls)

        val picked = UpdateResolutionLogic.pickBestUpdate(
            currentVersionCode = 21,
            currentSdkInt = 30,
            pcManifest = pc,
            cloudManifest = cloud,
        )
        assertNotNull(picked)
        assertEquals(UpdateSource.PC_LAN, picked!!.source)
        assertEquals(cloudUrls, picked.fallbackCloudUrls)
    }

    @Test
    fun picksCloudWhenAheadOfPcAndPicksPcWhenLocalBuildIsAhead() {
        val cloudUrls = listOf(DownloadCandidate("https://github.com/heng0426/Muse_Helm/releases/download/v2.9.0/Muse_Helm-android.apk"))
        val pcOld = sampleManifest(22, "2.8.0", UpdateSource.PC_LAN, sha = shaA)
        val cloudNewer = sampleManifest(23, "2.9.0", UpdateSource.CLOUD_GITHUB, sha = shaB, urls = cloudUrls)

        val pickedCloud = UpdateResolutionLogic.pickBestUpdate(21, 30, pcOld, cloudNewer)
        assertEquals(UpdateSource.CLOUD_GITHUB, pickedCloud?.source)
        assertEquals(23L, pickedCloud?.versionCode)

        val pcLocalDev = sampleManifest(24, "2.10.0", UpdateSource.PC_LAN, sha = shaA)
        val pickedPc = UpdateResolutionLogic.pickBestUpdate(21, 30, pcLocalDev, cloudNewer)
        assertEquals(UpdateSource.PC_LAN, pickedPc?.source)
        assertEquals(24L, pickedPc?.versionCode)
        assertTrue(pickedPc!!.fallbackCloudUrls.isEmpty())
    }

    @Test
    fun filtersOutOlderVersionsAndUnsupportedMinSdk() {
        val cloudUrls = listOf(DownloadCandidate("https://example.com/app.apk"))
        val same = sampleManifest(21, "2.7.0", UpdateSource.CLOUD_GITHUB, urls = cloudUrls)
        val tooNewSdk = sampleManifest(25, "3.0.0", UpdateSource.CLOUD_GITHUB, minSdk = 33, urls = cloudUrls)

        assertNull(UpdateResolutionLogic.pickBestUpdate(21, 30, null, same))
        assertNull(UpdateResolutionLogic.pickBestUpdate(21, 30, null, tooNewSdk))
    }

    @Test
    fun ordersCloudDownloadCandidatesAndRejectsInsecureUrls() {
        val candidates = UpdateResolutionLogic.buildCloudDownloadCandidates(
            mirrors = listOf(
                "https://mirror.example.com/Muse_Helm-android.apk",
                "http://insecure.example.com/app.apk",
            ),
            apiAssetUrl = "https://api.github.com/repos/heng0426/Muse_Helm/releases/assets/99",
            apiAssetSize = 3_800_000L,
            expectedSize = 3_800_000L,
            directUrl = "https://github.com/heng0426/Muse_Helm/releases/download/v2.8.0/Muse_Helm-android.apk",
        )
        assertEquals(3, candidates.size)
        assertEquals("https://mirror.example.com/Muse_Helm-android.apk", candidates[0].url)
        assertFalse(candidates[0].acceptOctetStream)
        assertEquals("https://api.github.com/repos/heng0426/Muse_Helm/releases/assets/99", candidates[1].url)
        assertTrue(candidates[1].acceptOctetStream)
        assertEquals(
            "https://github.com/heng0426/Muse_Helm/releases/download/v2.8.0/Muse_Helm-android.apk",
            candidates[2].url,
        )

        // Mismatched API asset size must be skipped so stale release assets are never downloaded
        val skippedApi = UpdateResolutionLogic.buildCloudDownloadCandidates(
            mirrors = emptyList(),
            apiAssetUrl = "https://api.github.com/repos/heng0426/Muse_Helm/releases/assets/99",
            apiAssetSize = 1_000_000L,
            expectedSize = 3_800_000L,
            directUrl = "https://github.com/heng0426/Muse_Helm/releases/download/v2.8.0/Muse_Helm-android.apk",
        )
        assertEquals(1, skippedApi.size)
        assertFalse(skippedApi[0].acceptOctetStream)
    }

    @Test
    fun throttlesAutoCloudChecksTo24HoursAndRespectsToggle() {
        val day = UpdateResolutionLogic.AUTO_CLOUD_CHECK_INTERVAL_MS
        assertFalse(UpdateResolutionLogic.shouldRunAutoCloudCheck(false, 0L, 10_000L))
        assertTrue(UpdateResolutionLogic.shouldRunAutoCloudCheck(true, 0L, 10_000L))
        assertFalse(UpdateResolutionLogic.shouldRunAutoCloudCheck(true, 10_000L, 10_000L + day - 1L))
        assertTrue(UpdateResolutionLogic.shouldRunAutoCloudCheck(true, 10_000L, 10_000L + day))
    }
}

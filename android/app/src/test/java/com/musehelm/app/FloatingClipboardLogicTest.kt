package com.musehelm.app

import com.musehelm.app.clipboard.ClipboardSyncActivity
import com.musehelm.app.clipboard.ClipboardSyncDirection
import com.musehelm.app.floating.AccessibilityCopyHeuristics
import com.musehelm.app.floating.ClipboardEchoGuard
import com.musehelm.app.floating.FloatingBallSnapMath
import com.musehelm.app.floating.FloatingCapsuleFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingClipboardLogicTest {
    @Test
    fun snapAfterDrag_sticksToNearestEdgeAndClampsFraction() {
        val right = FloatingBallSnapMath.snapAfterDrag(
            centerX = 820f,
            topY = 1200,
            screenW = 1080,
            screenH = 2400,
            ballW = 140,
            ballH = 140,
            topInset = 100,
            bottomInset = 80,
            edgeMarginPx = 16,
        )
        assertTrue(right.edgeRight)
        assertEquals(1080 - 140 - 16, right.xPx)
        assertEquals(1200, right.yPx)

        val leftTopClamp = FloatingBallSnapMath.snapAfterDrag(
            centerX = 100f,
            topY = -50,
            screenW = 1080,
            screenH = 2400,
            ballW = 140,
            ballH = 140,
            topInset = 100,
            bottomInset = 80,
            edgeMarginPx = 16,
        )
        assertFalse(leftTopClamp.edgeRight)
        assertEquals(16, leftTopClamp.xPx)
        assertEquals(100, leftTopClamp.yPx)
        assertEquals(FloatingBallSnapMath.MIN_Y_FRACTION, leftTopClamp.yFraction, 0.0001f)
    }

    @Test
    fun computeDockedPosition_adaptsAcrossOrientationRotationWithoutOverflow() {
        val portrait = FloatingBallSnapMath.computeDockedPosition(
            edgeRight = true,
            yFraction = 0.7f,
            screenW = 1080,
            screenH = 2400,
            ballW = 140,
            ballH = 140,
            topInset = 90,
            bottomInset = 60,
            edgeMarginPx = 16,
        )
        val landscape = FloatingBallSnapMath.computeDockedPosition(
            edgeRight = portrait.edgeRight,
            yFraction = portrait.yFraction,
            screenW = 2400,
            screenH = 1080,
            ballW = 140,
            ballH = 140,
            topInset = 40,
            bottomInset = 40,
            edgeMarginPx = 16,
        )
        assertTrue(landscape.edgeRight)
        assertEquals(2400 - 140 - 16, landscape.xPx)
        assertTrue(landscape.yPx >= 40)
        assertTrue(landscape.yPx <= 1080 - 40 - 140)
    }

    @Test
    fun closeZoneHitDetection_respectsRadiusBoundary() {
        assertTrue(FloatingBallSnapMath.isInsideCloseZone(540f, 2200f, 540f, 2240f, 120f))
        assertFalse(FloatingBallSnapMath.isInsideCloseZone(540f, 2000f, 540f, 2240f, 120f))
        assertFalse(FloatingBallSnapMath.isInsideCloseZone(540f, 2200f, 540f, 2200f, 0f))
    }

    @Test
    fun accessibilityHeuristics_detectsValidCopyCutAndToasts() {
        val clickCopyZh = AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
            eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
            packageName = "com.tencent.mm",
            ownPackageName = "com.musehelm.app",
            isPassword = false,
            texts = listOf("复制"),
            contentDescription = null,
            lastTriggerAtMs = 0L,
            nowMs = 1000L,
        )
        assertTrue(clickCopyZh)

        val clickCopyEn = AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
            eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
            packageName = "com.android.chrome",
            ownPackageName = "com.musehelm.app",
            isPassword = false,
            texts = emptyList(),
            contentDescription = "Copy link",
            lastTriggerAtMs = 1000L,
            nowMs = 2000L,
        )
        assertTrue(clickCopyEn)

        val toastCopied = AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
            eventType = AccessibilityCopyHeuristics.EVENT_TYPE_NOTIFICATION_STATE_CHANGED,
            packageName = "com.example.app",
            ownPackageName = "com.musehelm.app",
            isPassword = false,
            texts = listOf("已复制到剪贴板"),
            contentDescription = null,
            lastTriggerAtMs = 0L,
            nowMs = 3000L,
        )
        assertTrue(toastCopied)
    }

    @Test
    fun accessibilityHeuristics_blocksPasswordOwnAppCooldownFalsePositivesAndLongText() {
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.example.bank",
                ownPackageName = "com.musehelm.app",
                isPassword = true,
                texts = listOf("复制"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 1000L,
            ),
        )
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.musehelm.app",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("复制"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 1000L,
            ),
        )
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.example.app",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("复制"),
                contentDescription = null,
                lastTriggerAtMs = 1000L,
                nowMs = 1500L,
            ),
        )
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.example.app",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("shortcut"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 2000L,
            ),
        )
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.example.app",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("这是一段很长的正文段落包含复制两个字但不应触发误判捕获取消按钮"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 2000L,
            ),
        )
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.example.app",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("取消复制"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 2000L,
            ),
        )
    }

    @Test
    fun capsuleFormatter_truncatesAndFormatsOutgoingAndIncoming() {
        val outgoing = FloatingCapsuleFormatter.formatSyncCapsule(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.OUTGOING,
                isImage = false,
                peerLabel = "电脑",
                preview = "这是一段非常非常长需要被截断的第一行\n第二行",
            ),
        )
        assertTrue(outgoing.startsWith("↗ 已推："))
        assertTrue(outgoing.endsWith("…"))

        val incoming = FloatingCapsuleFormatter.formatSyncCapsule(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.INCOMING,
                isImage = true,
                peerLabel = "WorkPC",
                preview = "图片",
            ),
        )
        assertEquals("↙ WorkPC: 图片", incoming)

        val err = FloatingCapsuleFormatter.formatSyncCapsule(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.OUTGOING,
                isImage = false,
                peerLabel = "电脑",
                preview = "手机剪贴板为空",
                isError = true,
            ),
        )
        assertEquals("! 手机剪贴板为空", err)

        val unchanged = FloatingCapsuleFormatter.formatSyncCapsule(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.UNCHANGED,
                isImage = false,
                peerLabel = "电脑",
                preview = "已是电脑最新内容",
            ),
        )
        assertEquals("✓ 已是电脑最新内容", unchanged)

        val unchangedEmpty = FloatingCapsuleFormatter.formatSyncCapsule(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.UNCHANGED,
                isImage = true,
                peerLabel = "电脑",
                preview = "",
            ),
        )
        assertEquals("✓ 已是最新内容", unchangedEmpty)
    }

    @Test
    fun clipboardEchoGuard_skipsSamePcEchoWithoutBlockingNewOrOtherPcContent() {
        assertTrue(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "abc",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-1",
                isRecentlyApplied = true,
                latestSnapshotSha256 = null,
                latestSnapshotSourceKey = null,
                selfClientKey = "phone-1",
            ),
        )
        assertTrue(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "abc",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-1",
                isRecentlyApplied = false,
                latestSnapshotSha256 = "abc",
                latestSnapshotSourceKey = "__pc__",
                selfClientKey = "phone-1",
            ),
        )
        assertFalse(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "abc",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-2",
                isRecentlyApplied = true,
                latestSnapshotSha256 = "abc",
                latestSnapshotSourceKey = "__pc__",
                selfClientKey = "phone-1",
            ),
        )
        assertFalse(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "new-hash",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-1",
                isRecentlyApplied = true,
                latestSnapshotSha256 = "abc",
                latestSnapshotSourceKey = "__pc__",
                selfClientKey = "phone-1",
            ),
        )
        assertFalse(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "abc",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-1",
                isRecentlyApplied = false,
                latestSnapshotSha256 = "newer-hash",
                latestSnapshotSourceKey = "__pc__",
                selfClientKey = "phone-1",
            ),
        )
        assertFalse(
            ClipboardEchoGuard.shouldSkipManualEcho(
                contentSha256 = "abc",
                lastAppliedSha256 = "abc",
                lastAppliedServerId = "pc-1",
                currentServerId = "pc-1",
                isRecentlyApplied = false,
                latestSnapshotSha256 = "abc",
                latestSnapshotSourceKey = "phone-1",
                selfClientKey = "phone-1",
            ),
        )
    }

    @Test
    fun accessibilityHeuristics_suppressesOnlyNotificationEventsInsideApplyWindow() {
        assertFalse(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_NOTIFICATION_STATE_CHANGED,
                packageName = "com.android.systemui",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("已复制到剪贴板"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 1000L,
                suppressNotificationEvents = true,
            ),
        )
        assertTrue(
            AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
                eventType = AccessibilityCopyHeuristics.EVENT_TYPE_VIEW_CLICKED,
                packageName = "com.tencent.mm",
                ownPackageName = "com.musehelm.app",
                isPassword = false,
                texts = listOf("复制"),
                contentDescription = null,
                lastTriggerAtMs = 0L,
                nowMs = 1000L,
                suppressNotificationEvents = true,
            ),
        )
    }
}

package com.musehelm.app.floating

import com.musehelm.app.clipboard.ClipboardSyncActivity
import com.musehelm.app.clipboard.ClipboardSyncDirection
import kotlin.math.hypot
import kotlin.math.roundToInt

data class FloatingBallPlacement(
    val edgeRight: Boolean,
    val xPx: Int,
    val yPx: Int,
    val yFraction: Float,
)

object FloatingBallSnapMath {
    const val MIN_Y_FRACTION = 0.05f
    const val MAX_Y_FRACTION = 0.92f

    fun computeDockedPosition(
        edgeRight: Boolean,
        yFraction: Float,
        screenW: Int,
        screenH: Int,
        ballW: Int,
        ballH: Int,
        topInset: Int,
        bottomInset: Int,
        edgeMarginPx: Int,
    ): FloatingBallPlacement {
        val safeW = screenW.coerceAtLeast(ballW)
        val safeH = screenH.coerceAtLeast(ballH)
        val minY = topInset.coerceAtLeast(0)
        val maxY = (safeH - bottomInset.coerceAtLeast(0) - ballH).coerceAtLeast(minY)
        val spanY = (maxY - minY).coerceAtLeast(0)
        val clampedFraction = yFraction.coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
        val yPx = (minY + spanY * clampedFraction).roundToInt().coerceIn(minY, maxY)
        val xPx = if (edgeRight) {
            (safeW - ballW - edgeMarginPx).coerceAtLeast(0)
        } else {
            edgeMarginPx.coerceAtMost((safeW - ballW).coerceAtLeast(0))
        }
        return FloatingBallPlacement(
            edgeRight = edgeRight,
            xPx = xPx,
            yPx = yPx,
            yFraction = clampedFraction,
        )
    }

    fun snapAfterDrag(
        centerX: Float,
        topY: Int,
        screenW: Int,
        screenH: Int,
        ballW: Int,
        ballH: Int,
        topInset: Int,
        bottomInset: Int,
        edgeMarginPx: Int,
    ): FloatingBallPlacement {
        val safeW = screenW.coerceAtLeast(ballW)
        val safeH = screenH.coerceAtLeast(ballH)
        val minY = topInset.coerceAtLeast(0)
        val maxY = (safeH - bottomInset.coerceAtLeast(0) - ballH).coerceAtLeast(minY)
        val spanY = (maxY - minY).coerceAtLeast(1)
        val clampedY = topY.coerceIn(minY, maxY)
        val rawFraction = (clampedY - minY).toFloat() / spanY.toFloat()
        val clampedFraction = rawFraction.coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
        val edgeRight = centerX >= safeW / 2f
        val xPx = if (edgeRight) {
            (safeW - ballW - edgeMarginPx).coerceAtLeast(0)
        } else {
            edgeMarginPx.coerceAtMost((safeW - ballW).coerceAtLeast(0))
        }
        return FloatingBallPlacement(
            edgeRight = edgeRight,
            xPx = xPx,
            yPx = clampedY,
            yFraction = clampedFraction,
        )
    }

    fun isInsideCloseZone(
        ballCenterX: Float,
        ballCenterY: Float,
        closeCenterX: Float,
        closeCenterY: Float,
        hitRadiusPx: Float,
    ): Boolean {
        if (hitRadiusPx <= 0f) return false
        return hypot(ballCenterX - closeCenterX, ballCenterY - closeCenterY) <= hitRadiusPx
    }
}

object AccessibilityCopyHeuristics {
    // Mirrors android.view.accessibility.AccessibilityEvent constants for pure JVM testing.
    const val EVENT_TYPE_VIEW_CLICKED = 1
    const val EVENT_TYPE_NOTIFICATION_STATE_CHANGED = 64

    const val DEFAULT_COOLDOWN_MS = 800L
    private const val MAX_CLICK_LABEL_LEN = 24
    private const val MAX_TOAST_LEN = 64

    private val clickExcludeKeywords = listOf("取消", "禁止", "关闭", "无法", "cancel", "disable", "cannot")
    private val clickKeywords = listOf("复制", "拷贝", "剪切", "copy", "cut")
    private val toastKeywords = listOf("已复制", "复制成功", "拷贝成功", "已剪切", "copied", "cut to clipboard")

    fun shouldTriggerClipboardCapture(
        eventType: Int,
        packageName: String?,
        ownPackageName: String,
        isPassword: Boolean,
        texts: List<String>,
        contentDescription: String?,
        lastTriggerAtMs: Long,
        nowMs: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        suppressNotificationEvents: Boolean = false,
    ): Boolean {
        if (isPassword) return false
        if (suppressNotificationEvents && eventType == EVENT_TYPE_NOTIFICATION_STATE_CHANGED) {
            return false
        }
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == ownPackageName) return false
        if (lastTriggerAtMs > 0L && nowMs - lastTriggerAtMs < cooldownMs) return false

        val candidates = buildList {
            for (t in texts) {
                val trimmed = t.trim()
                if (trimmed.isNotEmpty()) add(trimmed)
            }
            val desc = contentDescription?.trim().orEmpty()
            if (desc.isNotEmpty()) add(desc)
        }
        if (candidates.isEmpty()) return false

        return when (eventType) {
            EVENT_TYPE_VIEW_CLICKED -> candidates.any { raw ->
                if (raw.length > MAX_CLICK_LABEL_LEN) return@any false
                val lower = raw.lowercase()
                if (clickExcludeKeywords.any { lower.contains(it) }) return@any false
                clickKeywords.any { kw -> matchesWordOrCjk(lower, kw) }
            }
            EVENT_TYPE_NOTIFICATION_STATE_CHANGED -> candidates.any { raw ->
                if (raw.length > MAX_TOAST_LEN) return@any false
                val lower = raw.lowercase()
                toastKeywords.any { kw -> lower.contains(kw) }
            }
            else -> false
        }
    }

    private fun matchesWordOrCjk(text: String, keyword: String): Boolean {
        val idx = text.indexOf(keyword)
        if (idx < 0) return false
        if (keyword.any { it.code > 127 }) return true
        // Avoid matching substrings like "shortcut", "execute", or "copyright".
        val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
        val end = idx + keyword.length
        val afterOk = end == text.length || !text[end].isLetterOrDigit()
        return beforeOk && afterOk
    }
}

object ClipboardEchoGuard {
    const val APPLY_TOAST_SUPPRESSION_WINDOW_MS = 800L

    fun shouldSkipManualEcho(
        contentSha256: String,
        lastAppliedSha256: String,
        lastAppliedServerId: String,
        currentServerId: String,
        isRecentlyApplied: Boolean,
        latestSnapshotSha256: String?,
        latestSnapshotSourceKey: String?,
        selfClientKey: String,
    ): Boolean {
        if (contentSha256.isBlank() || contentSha256 != lastAppliedSha256) return false
        if (lastAppliedServerId.isNotBlank() &&
            currentServerId.isNotBlank() &&
            lastAppliedServerId != currentServerId
        ) {
            return false
        }
        val latestMatchesRemote = !latestSnapshotSha256.isNullOrBlank() &&
            latestSnapshotSha256 == contentSha256 &&
            latestSnapshotSourceKey != selfClientKey
        return isRecentlyApplied || latestMatchesRemote
    }
}

object FloatingCapsuleFormatter {
    private const val MAX_PREVIEW_CHARS = 20

    fun formatSyncCapsule(activity: ClipboardSyncActivity): String {
        val arrow = if (activity.direction == ClipboardSyncDirection.OUTGOING) "↗" else "↙"
        if (activity.isError) {
            val detail = truncateSingleLine(activity.preview, MAX_PREVIEW_CHARS)
            return if (detail.isBlank()) "! 同步失败" else "! $detail"
        }
        if (activity.direction == ClipboardSyncDirection.UNCHANGED) {
            val detail = truncateSingleLine(activity.preview, MAX_PREVIEW_CHARS)
            return if (detail.isBlank()) "✓ 已是最新内容" else "✓ $detail"
        }
        if (activity.direction == ClipboardSyncDirection.OUTGOING) {
            return if (activity.isImage) {
                "$arrow 已推图片至 ${activity.peerLabel}"
            } else {
                val snippet = truncateSingleLine(activity.preview, 14)
                if (snippet.isBlank()) "$arrow 已推至 ${activity.peerLabel}" else "$arrow 已推：$snippet"
            }
        }
        val snippet = if (activity.isImage) "图片" else truncateSingleLine(activity.preview, MAX_PREVIEW_CHARS)
        return if (snippet.isBlank()) "$arrow ${activity.peerLabel}" else "$arrow ${activity.peerLabel}: $snippet"
    }

    fun truncateSingleLine(raw: String, maxChars: Int = MAX_PREVIEW_CHARS): String {
        if (maxChars <= 0) return ""
        val single = raw
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (single.length <= maxChars) return single
        return single.take(maxChars).trimEnd() + "…"
    }
}

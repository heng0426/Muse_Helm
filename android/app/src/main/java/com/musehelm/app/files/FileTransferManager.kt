package com.musehelm.app.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.*
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.network.ServerEndpoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class FileTransferFeedback(
    val message: String,
    val isError: Boolean = false,
)

data class PreparedUploadSource(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val openStream: () -> InputStream?,
    val preOpenedStream: InputStream? = null,
)

@Immutable
data class FileTransferRow(
    val id: String,
    val batchId: String,
    val direction: String,       // "pc_to_phone" | "phone_to_pc"
    val mode: String,            // "copy_offer" | "drag_push" | "phone_upload"
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val hasThumbnail: Boolean,
    val sourceDeviceName: String,
    val createdAt: Long,
    val status: String,          // "pending" | "queued" | "downloading" | "uploading" | "completed" | "rejected" | "expired" | "failed"
    val bytesTransferred: Long = 0L,
    val speedBps: Long = 0L,
    val localUriString: String? = null,
    val error: String? = null,
    val isOnPhone: Boolean = false,
)

@Immutable
data class PendingConfirmBatch(
    val batchId: String,
    val items: List<FileTransferItem>,
    val batchSizeBytes: Long,
    val transportLabel: String,
    val reason: String,
)

private data class LocalTransferEntry(
    val id: String,
    val batchId: String,
    val direction: String,
    val mode: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val sourceDeviceName: String,
    val createdAt: Long,
    val status: String,
    val bytesTransferred: Long = 0L,
    val localUriString: String? = null,
    val etag: String? = null,
    val error: String? = null,
    val hasThumbnail: Boolean = false,
)

class FileTransferManager(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefs: PrefsStore,
    private val client: MuseHelmClient,
    private val haptics: HapticEngine,
) {
    private val notifier = FileTransferNotifier(appContext)
    private val localFile = File(appContext.filesDir, "file_transfer_local.json")

    private val baseHttpClient = OkHttpClient.Builder()
        .connectTimeout(4000, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val lanHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .build()

    private fun clientFor(ep: ServerEndpoint): OkHttpClient =
        if (ep.transport == TransportMode.LAN) lanHttpClient else baseHttpClient

    private val localEntriesLock = Any()
    private val localEntries = LinkedHashMap<String, LocalTransferEntry>()
    private val liveProgress = ConcurrentHashMap<String, Pair<Long, Long>>() // id -> (bytes, speedBps)
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val thumbCache = LruCache<String, Bitmap>(16)

    private val _rows = MutableStateFlow<List<FileTransferRow>>(emptyList())
    val rows = _rows.asStateFlow()

    private val _pendingCount = MutableStateFlow(0)
    val pendingCount = _pendingCount.asStateFlow()

    private val _pendingConfirmBatch = MutableStateFlow<PendingConfirmBatch?>(null)
    val pendingConfirmBatch = _pendingConfirmBatch.asStateFlow()

    private val _feedback = MutableSharedFlow<FileTransferFeedback>(extraBufferCapacity = 12)
    val feedback = _feedback.asSharedFlow()

    init {
        loadLocalEntries()
        scope.launch {
            client.snapshot.collect { snap ->
                syncFromServerItems(snap.fileTransfer.items)
            }
        }
        scope.launch {
            client.fileOfferEvents.collect { evt ->
                handleIncomingOffer(evt)
            }
        }
    }

    private fun loadLocalEntries() {
        runCatching {
            if (!localFile.isFile) return
            val arr = JSONArray(localFile.readText(Charsets.UTF_8))
            synchronized(localEntriesLock) {
                localEntries.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    val rawStatus = o.optString("status", "pending")
                    val normalizedStatus = when (rawStatus) {
                        "downloading", "uploading" -> "failed"
                        else -> rawStatus
                    }
                    localEntries[id] = LocalTransferEntry(
                        id = id,
                        batchId = o.optString("batchId"),
                        direction = o.optString("direction", "pc_to_phone"),
                        mode = o.optString("mode", "copy_offer"),
                        fileName = o.optString("fileName", "file"),
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        mimeType = o.optString("mimeType", "application/octet-stream"),
                        sourceDeviceName = o.optString("sourceDeviceName"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        status = normalizedStatus,
                        bytesTransferred = o.optLong("bytesTransferred", 0L),
                        localUriString = o.optString("localUriString").ifBlank { null },
                        etag = o.optString("etag").ifBlank { null },
                        error = if (normalizedStatus == "failed" && rawStatus == "downloading") "上次传输已中断，可点击继续接收" else o.optString("error").ifBlank { null },
                        hasThumbnail = o.optBoolean("hasThumbnail", false),
                    )
                }
            }
        }
        rebuildRows()
    }

    private fun persistLocalEntries() {
        val snapshotList = synchronized(localEntriesLock) {
            localEntries.values.sortedByDescending { it.createdAt }.take(40)
        }
        runCatching {
            val arr = JSONArray()
            for (e in snapshotList) {
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("batchId", e.batchId)
                        put("direction", e.direction)
                        put("mode", e.mode)
                        put("fileName", e.fileName)
                        put("sizeBytes", e.sizeBytes)
                        put("mimeType", e.mimeType)
                        put("sourceDeviceName", e.sourceDeviceName)
                        put("createdAt", e.createdAt)
                        put("status", e.status)
                        put("bytesTransferred", e.bytesTransferred)
                        if (e.localUriString != null) put("localUriString", e.localUriString)
                        if (e.etag != null) put("etag", e.etag)
                        if (e.error != null) put("error", e.error)
                        put("hasThumbnail", e.hasThumbnail)
                    },
                )
            }
            val tmp = File(localFile.parentFile, "${localFile.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (localFile.exists()) localFile.delete()
            tmp.renameTo(localFile)
        }
    }

    private fun syncFromServerItems(serverItems: List<FileTransferItem>) {
        var changed = false
        synchronized(localEntriesLock) {
            for (item in serverItems) {
                val existing = localEntries[item.id]
                if (existing == null) {
                    if (item.direction == "pc_to_phone") {
                        localEntries[item.id] = LocalTransferEntry(
                            id = item.id,
                            batchId = item.batchId,
                            direction = item.direction,
                            mode = item.mode,
                            fileName = item.fileName,
                            sizeBytes = item.sizeBytes,
                            mimeType = item.mimeType,
                            sourceDeviceName = item.sourceDeviceName,
                            createdAt = item.createdAt,
                            status = item.status,
                            error = item.error,
                            hasThumbnail = item.hasThumbnail,
                        )
                        changed = true
                    }
                } else {
                    // Never clobber local completed/rejected/downloading decision on broadcast offers
                    val keepLocal = existing.status == "completed" ||
                        existing.status == "rejected" ||
                        existing.status == "downloading"
                    if (!keepLocal && (item.status == "expired" || existing.status != item.status)) {
                        localEntries[item.id] = existing.copy(
                            status = if (item.status == "expired") "expired" else existing.status,
                            error = if (item.status == "expired") item.error ?: "待收记录已失效" else existing.error,
                        )
                        changed = true
                    }
                }
            }
        }
        if (changed) persistLocalEntries()
        rebuildRows()
    }

    private fun rebuildRows() {
        val serverItems = client.snapshot.value.fileTransfer.items
        val serverById = serverItems.associateBy { it.id }
        val localSnap = synchronized(localEntriesLock) { localEntries.values.toList() }
        val merged = LinkedHashMap<String, FileTransferRow>()

        for (le in localSnap) {
            val prog = liveProgress[le.id]
            val serverItem = serverById[le.id]
            val effectiveStatus = if (le.status == "pending" && serverItem?.status == "expired") {
                "expired"
            } else {
                le.status
            }
            merged[le.id] = FileTransferRow(
                id = le.id,
                batchId = le.batchId,
                direction = le.direction,
                mode = le.mode,
                fileName = le.fileName,
                sizeBytes = le.sizeBytes,
                mimeType = le.mimeType,
                hasThumbnail = le.hasThumbnail,
                sourceDeviceName = le.sourceDeviceName,
                createdAt = le.createdAt,
                status = effectiveStatus,
                bytesTransferred = prog?.first ?: le.bytesTransferred,
                speedBps = prog?.second ?: 0L,
                localUriString = le.localUriString,
                error = le.error ?: serverItem?.error,
                isOnPhone = le.direction == "pc_to_phone" && effectiveStatus == "completed" && le.localUriString != null,
            )
        }

        for (si in serverItems) {
            if (!merged.containsKey(si.id)) {
                merged[si.id] = FileTransferRow(
                    id = si.id,
                    batchId = si.batchId,
                    direction = si.direction,
                    mode = si.mode,
                    fileName = si.fileName,
                    sizeBytes = si.sizeBytes,
                    mimeType = si.mimeType,
                    hasThumbnail = si.hasThumbnail,
                    sourceDeviceName = si.sourceDeviceName,
                    createdAt = si.createdAt,
                    status = si.status,
                    error = si.error,
                    isOnPhone = false,
                )
            }
        }

        val sorted = merged.values.sortedByDescending { it.createdAt }
        _rows.value = sorted
        _pendingCount.value = sorted.count { it.direction == "pc_to_phone" && it.status == "pending" }
    }

    private fun handleIncomingOffer(evt: FileOfferEvent) {
        val ftCfg = client.snapshot.value.fileTransfer.config
        if (!ftCfg.enabled) return

        val newPending = mutableListOf<FileTransferItem>()
        synchronized(localEntriesLock) {
            for (item in evt.items) {
                val existing = localEntries[item.id]
                if (existing != null && (existing.status == "completed" || existing.status == "rejected" || existing.status == "downloading")) {
                    continue
                }
                localEntries[item.id] = LocalTransferEntry(
                    id = item.id,
                    batchId = item.batchId,
                    direction = item.direction,
                    mode = item.mode,
                    fileName = item.fileName,
                    sizeBytes = item.sizeBytes,
                    mimeType = item.mimeType,
                    sourceDeviceName = item.sourceDeviceName,
                    createdAt = item.createdAt,
                    status = "pending",
                    hasThumbnail = item.hasThumbnail,
                )
                newPending.add(item)
            }
        }
        if (newPending.isEmpty()) return
        persistLocalEntries()
        rebuildRows()

        val summaryTitle = if (newPending.size == 1) newPending[0].fileName else "${newPending.size} 个文件"
        val sizeText = formatBytes(evt.batchSizeBytes)

        if (evt.mode == "copy_offer") {
            notifier.showCopyOffer(
                batchId = evt.batchId,
                title = "电脑复制了文件（不自动发送）",
                body = "$summaryTitle · $sizeText",
            )
            return
        }

        if (shouldAutoReceive(transport = client.transportMode.value, batchSizeBytes = evt.batchSizeBytes, autoReceiveMaxMb = ftCfg.autoReceiveMaxMb)) {
            haptics.buttonClick()
            _feedback.tryEmit(FileTransferFeedback("正在自动接收：$summaryTitle"))
            acceptBatch(evt.batchId)
        } else {
            val transport = client.transportMode.value
            val sizeThresholdBytes = ftCfg.autoReceiveMaxMb.coerceIn(1, 4096).toLong() * 1024L * 1024L
            val fastLocalLink = transport == TransportMode.LAN || transport == TransportMode.USB
            val withinThreshold = evt.batchSizeBytes <= sizeThresholdBytes
            val transportLabel = when (transport) {
                TransportMode.LAN -> "局域网"
                TransportMode.USB -> "USB"
                TransportMode.TAILSCALE -> "Tailscale"
                TransportMode.REMOTE_WSS -> "远程反代"
                TransportMode.DISCONNECTED -> "未知链路"
            }
            val reason = when {
                !fastLocalLink && !withinThreshold -> "当前走$transportLabel 且总大小 $sizeText 超过自动接收阈值（${ftCfg.autoReceiveMaxMb} MB）"
                !fastLocalLink -> "当前走$transportLabel，需确认后再接收"
                else -> "总大小 $sizeText 超过自动接收阈值（${ftCfg.autoReceiveMaxMb} MB）"
            }
            haptics.notifyAlert()
            _pendingConfirmBatch.value = PendingConfirmBatch(
                batchId = evt.batchId,
                items = newPending,
                batchSizeBytes = evt.batchSizeBytes,
                transportLabel = transportLabel,
                reason = reason,
            )
            notifier.showPushConfirm(
                batchId = evt.batchId,
                title = "收到电脑文件：$summaryTitle",
                body = "$reason · 点击接收",
            )
        }
    }

    fun dismissConfirmBatch() {
        _pendingConfirmBatch.value = null
    }

    fun acceptBatch(batchId: String) {
        if (_pendingConfirmBatch.value?.batchId == batchId) {
            _pendingConfirmBatch.value = null
        }
        notifier.dismissOffer()
        val ids = synchronized(localEntriesLock) {
            localEntries.values
                .filter { it.batchId == batchId && it.direction == "pc_to_phone" && it.status in listOf("pending", "failed", "queued") }
                .map { it.id }
        }
        for (id in ids) {
            startDownload(id)
        }
    }

    fun rejectBatch(batchId: String) {
        if (_pendingConfirmBatch.value?.batchId == batchId) {
            _pendingConfirmBatch.value = null
        }
        notifier.dismissOffer()
        val ids = synchronized(localEntriesLock) {
            localEntries.values
                .filter { it.batchId == batchId && it.direction == "pc_to_phone" && it.status in listOf("pending", "queued") }
                .map { it.id }
        }
        for (id in ids) {
            rejectItem(id)
        }
    }

    fun rejectItem(itemId: String) {
        synchronized(localEntriesLock) {
            val e = localEntries[itemId] ?: return
            localEntries[itemId] = e.copy(status = "rejected", error = null)
        }
        persistLocalEntries()
        rebuildRows()
        if (!hasRemainingPendingOffers()) notifier.dismissOffer()
        scope.launch(Dispatchers.IO) {
            postAck(itemId, "rejected", null)
        }
    }

    private fun hasRemainingPendingOffers(): Boolean = synchronized(localEntriesLock) {
        localEntries.values.any { it.direction == "pc_to_phone" && it.status == "pending" }
    }

    fun startDownload(itemId: String) {
        if (activeJobs[itemId]?.isActive == true) return
        val entry = synchronized(localEntriesLock) { localEntries[itemId] } ?: return
        synchronized(localEntriesLock) {
            localEntries[itemId] = entry.copy(status = "downloading", error = null)
        }
        persistLocalEntries()
        rebuildRows()
        if (!hasRemainingPendingOffers()) notifier.dismissOffer()

        val job = scope.launch(Dispatchers.IO) {
            downloadItemInternal(itemId)
        }
        activeJobs[itemId] = job
        job.invokeOnCompletion {
            activeJobs.remove(itemId)
            if (activeJobs.isEmpty()) notifier.dismissProgress()
        }
    }

    fun cancelTransfer(itemId: String) {
        activeCalls.remove(itemId)?.cancel()
        activeJobs.remove(itemId)?.cancel()
        liveProgress.remove(itemId)
        synchronized(localEntriesLock) {
            val e = localEntries[itemId] ?: return
            if (e.status == "downloading" || e.status == "uploading") {
                localEntries[itemId] = e.copy(
                    status = "failed",
                    error = if (e.direction == "pc_to_phone") "已暂停，可点击继续接收" else "已取消上传",
                )
            }
        }
        persistLocalEntries()
        rebuildRows()
        if (activeJobs.isEmpty()) notifier.dismissProgress()
    }

    fun deleteLocalRecord(itemId: String) {
        cancelTransfer(itemId)
        synchronized(localEntriesLock) {
            localEntries.remove(itemId)
        }
        persistLocalEntries()
        rebuildRows()
        if (client.connectionState.value == ConnectionState.CONNECTED) {
            client.deleteFileTransferItem(itemId)
        }
    }

    fun clearAllRecords() {
        val ids = activeJobs.keys.toList()
        ids.forEach { cancelTransfer(it) }
        synchronized(localEntriesLock) {
            localEntries.clear()
        }
        persistLocalEntries()
        rebuildRows()
        notifier.dismissOffer()
        if (client.connectionState.value == ConnectionState.CONNECTED) {
            client.clearFileTransferHistory()
        }
    }

    private suspend fun downloadItemInternal(itemId: String) {
        val endpoints = client.orderedEndpointsForHttp(prefs.host, prefs.port, prefs.remoteUrl)
        val token = prefs.token
        if (endpoints.isEmpty() || token.isBlank()) {
            markLocalFailed(itemId, "尚未连接或配对电脑")
            return
        }

        val initial = synchronized(localEntriesLock) { localEntries[itemId] } ?: return
        var targetUri: Uri? = initial.localUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        var resumeFrom = 0L
        var storedEtag = initial.etag

        if (targetUri != null && !storedEtag.isNullOrBlank()) {
            val actualSize = queryUriSize(targetUri)
            if (actualSize in 1 until initial.sizeBytes) {
                resumeFrom = actualSize
            } else if (actualSize >= initial.sizeBytes && initial.sizeBytes > 0L) {
                finalizeMediaStorePending(targetUri)
                markCompleted(itemId, targetUri, initial.fileName, initial.mimeType, initial.sizeBytes)
                return
            } else {
                deleteQuietly(targetUri)
                targetUri = null
                storedEtag = null
            }
        }

        var lastError: String? = null
        var retriedFresh = false

        for (ep in endpoints) {
            try {
                var currentResume = resumeFrom
                while (true) {
                    val reqBuilder = Request.Builder()
                        .url(ep.httpUrl("/api/files/item/$itemId"))
                        .header("Authorization", "Bearer $token")
                    if (currentResume > 0L) {
                        reqBuilder.header("Range", "bytes=$currentResume-")
                    }
                    val call = clientFor(ep).newCall(reqBuilder.build())
                    activeCalls[itemId] = call
                    val resp = try {
                        call.execute()
                    } finally {
                        activeCalls.remove(itemId)
                    }

                    resp.use { r ->
                        if (r.code == 401) {
                            markLocalFailed(itemId, "设备授权已失效，请重新配对")
                            return
                        }
                        if (r.code == 403) {
                            markLocalFailed(itemId, r.body?.string()?.ifBlank { "电脑端已关闭文件传输" } ?: "已关闭文件传输")
                            return
                        }
                        if (r.code == 410) {
                            val msg = r.body?.string()?.ifBlank { "原文件已被移动、修改或删除" } ?: "原文件已失效"
                            if (targetUri != null) deleteQuietly(targetUri)
                            synchronized(localEntriesLock) {
                                localEntries[itemId]?.let {
                                    localEntries[itemId] = it.copy(status = "expired", localUriString = null, etag = null, error = msg)
                                }
                            }
                            persistLocalEntries()
                            rebuildRows()
                            _feedback.tryEmit(FileTransferFeedback(msg, isError = true))
                            return
                        }
                        if (r.code == 416 && !retriedFresh) {
                            retriedFresh = true
                            if (targetUri != null) deleteQuietly(targetUri)
                            targetUri = null
                            storedEtag = null
                            currentResume = 0L
                            continue
                        }
                        if (!r.isSuccessful) {
                            throw IOException(r.body?.string()?.ifBlank { "HTTP ${r.code}" } ?: "HTTP ${r.code}")
                        }

                        val respEtag = r.header("ETag")
                        val isPartial = r.code == 206 && currentResume > 0L && (storedEtag == null || storedEtag == respEtag)
                        val totalBytes = r.header("X-Muse-Size")?.toLongOrNull() ?: initial.sizeBytes

                        if (!isPartial) {
                            // Server sent full body or ETag changed -> start cleanly from 0
                            if (targetUri != null && currentResume > 0L) {
                                deleteQuietly(targetUri)
                                targetUri = null
                            }
                            currentResume = 0L
                        }

                        val destUri = targetUri ?: createDownloadTarget(initial.fileName, initial.mimeType)
                            ?: throw IOException("无法在手机下载目录创建文件")
                        targetUri = destUri

                        synchronized(localEntriesLock) {
                            localEntries[itemId]?.let {
                                localEntries[itemId] = it.copy(
                                    localUriString = destUri.toString(),
                                    etag = respEtag,
                                    bytesTransferred = currentResume,
                                    sizeBytes = if (totalBytes > 0L) totalBytes else it.sizeBytes,
                                )
                            }
                        }
                        persistLocalEntries()

                        val outStream = try {
                            val mode = if (isPartial) "wa" else "wt"
                            appContext.contentResolver.openOutputStream(destUri, mode)
                        } catch (t: Throwable) {
                            if (isPartial && !retriedFresh) {
                                retriedFresh = true
                                deleteQuietly(destUri)
                                targetUri = null
                                storedEtag = null
                                currentResume = 0L
                                continue
                            }
                            throw t
                        } ?: throw IOException("无法打开目标文件输出流")

                        val input = r.body?.byteStream() ?: throw IOException("响应体为空")
                        var written = currentResume
                        val buf = ByteArray(64 * 1024)
                        var lastUiAt = 0L
                        var speedWindowBytes = 0L
                        var speedWindowStart = System.currentTimeMillis()
                        var speedBps = 0L

                        outStream.use { os ->
                            input.use { ins ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    os.write(buf, 0, n)
                                    written += n
                                    speedWindowBytes += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiAt >= 120L) {
                                        val elapsed = (now - speedWindowStart).coerceAtLeast(1L)
                                        if (elapsed >= 350L) {
                                            speedBps = (speedWindowBytes * 1000L) / elapsed
                                            speedWindowBytes = 0L
                                            speedWindowStart = now
                                        }
                                        liveProgress[itemId] = written to speedBps
                                        synchronized(localEntriesLock) {
                                            localEntries[itemId]?.let {
                                                localEntries[itemId] = it.copy(bytesTransferred = written)
                                            }
                                        }
                                        rebuildRows()
                                        val pct = if (totalBytes > 0L) ((written * 100L) / totalBytes).toInt() else -1
                                        val text = "${formatBytes(written)} / ${formatBytes(totalBytes)}" +
                                            if (speedBps > 0L) " · ${formatBytes(speedBps)}/s" else ""
                                        notifier.showProgress(itemId, "正在接收 ${initial.fileName}", text, pct, isUpload = false)
                                        lastUiAt = now
                                    }
                                }
                                os.flush()
                            }
                        }

                        if (totalBytes > 0L && written != totalBytes) {
                            synchronized(localEntriesLock) {
                                localEntries[itemId]?.let {
                                    localEntries[itemId] = it.copy(bytesTransferred = written)
                                }
                            }
                            persistLocalEntries()
                            throw IOException("传输未完成（已接收 ${formatBytes(written)} / ${formatBytes(totalBytes)}）")
                        }

                        finalizeMediaStorePending(destUri)
                        liveProgress.remove(itemId)
                        markCompleted(itemId, destUri, initial.fileName, initial.mimeType, written)
                        return
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t.message ?: "下载失败"
                // Save latest partial progress before trying next endpoint or failing
                synchronized(localEntriesLock) {
                    val cur = localEntries[itemId]
                    if (cur != null) {
                        val u = targetUri
                        val sz = if (u != null) queryUriSize(u) else cur.bytesTransferred
                        resumeFrom = sz
                        localEntries[itemId] = cur.copy(
                            bytesTransferred = sz,
                            localUriString = u?.toString() ?: cur.localUriString,
                        )
                    }
                }
                persistLocalEntries()
            }
        }

        liveProgress.remove(itemId)
        markLocalFailed(itemId, lastError ?: "下载失败")
        postAck(itemId, "failed", lastError)
    }

    private suspend fun markCompleted(
        itemId: String,
        uri: Uri,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
    ) {
        synchronized(localEntriesLock) {
            localEntries[itemId]?.let {
                localEntries[itemId] = it.copy(
                    status = "completed",
                    bytesTransferred = sizeBytes,
                    localUriString = uri.toString(),
                    error = null,
                )
            }
        }
        persistLocalEntries()
        rebuildRows()
        haptics.buttonClick()
        notifier.showCompleted(
            itemId = itemId,
            title = "已接收 $fileName",
            body = "已保存至 Download/Muse_Helm（${formatBytes(sizeBytes)}）",
            contentUri = uri,
            mimeType = mimeType,
        )
        _feedback.tryEmit(FileTransferFeedback("已接收：$fileName"))
        postAck(itemId, "completed", null)
    }

    private fun markLocalFailed(itemId: String, msg: String) {
        synchronized(localEntriesLock) {
            localEntries[itemId]?.let {
                localEntries[itemId] = it.copy(status = "failed", error = msg)
            }
        }
        persistLocalEntries()
        rebuildRows()
        _feedback.tryEmit(FileTransferFeedback(msg, isError = true))
    }

    private suspend fun postAck(itemId: String, status: String, error: String?) {
        val endpoints = client.orderedEndpointsForHttp(prefs.host, prefs.port, prefs.remoteUrl)
        val token = prefs.token
        if (endpoints.isEmpty() || token.isBlank()) return
        val body = JSONObject().apply {
            put("status", status)
            if (!error.isNullOrBlank()) put("error", error)
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        for (ep in endpoints) {
            val ok = runCatching {
                val req = Request.Builder()
                    .url(ep.httpUrl("/api/files/item/$itemId/ack"))
                    .header("Authorization", "Bearer $token")
                    .post(body)
                    .build()
                clientFor(ep).newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) return
        }
    }

    // ---------------- Phone -> PC Streaming Upload ----------------

    fun uploadUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val sources = uris.map { uri ->
            val (name, size) = queryDisplayNameAndSize(uri)
            val mime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()
                ?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
            PreparedUploadSource(
                displayName = name,
                mimeType = mime,
                sizeBytes = size,
                openStream = { appContext.contentResolver.openInputStream(uri) },
            )
        }
        uploadPreparedSources(sources)
    }

    fun uploadPreparedSources(sources: List<PreparedUploadSource>) {
        if (sources.isEmpty()) return
        if (!prefs.hasCredentials()) {
            sources.forEach { runCatching { it.preOpenedStream?.close() } }
            _feedback.tryEmit(FileTransferFeedback("尚未配对电脑，请先连接 Muse Helm", isError = true))
            return
        }
        val batchId = UUID.randomUUID().toString()
        val batchCount = sources.size
        sources.forEachIndexed { idx, src ->
            val tempId = "up-${UUID.randomUUID()}"
            val entry = LocalTransferEntry(
                id = tempId,
                batchId = batchId,
                direction = "phone_to_pc",
                mode = "phone_upload",
                fileName = src.displayName,
                sizeBytes = src.sizeBytes.coerceAtLeast(0L),
                mimeType = src.mimeType,
                sourceDeviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                createdAt = System.currentTimeMillis(),
                status = "uploading",
            )
            synchronized(localEntriesLock) { localEntries[tempId] = entry }
            persistLocalEntries()
            rebuildRows()

            val job = scope.launch(Dispatchers.IO) {
                uploadSingleInternal(tempId, batchId, batchCount, idx, src)
            }
            activeJobs[tempId] = job
            job.invokeOnCompletion {
                activeJobs.remove(tempId)
                if (activeJobs.isEmpty()) notifier.dismissProgress()
            }
        }
    }

    private suspend fun uploadSingleInternal(
        tempId: String,
        batchId: String,
        batchCount: Int,
        batchIndex: Int,
        src: PreparedUploadSource,
    ) {
        val endpoints = client.orderedEndpointsForHttp(prefs.host, prefs.port, prefs.remoteUrl)
        val token = prefs.token
        if (endpoints.isEmpty() || token.isBlank()) {
            runCatching { src.preOpenedStream?.close() }
            markLocalFailed(tempId, "未配置电脑地址")
            return
        }

        val encodedName = URLEncoder.encode(src.displayName, "UTF-8").replace("+", "%20")
        var lastError: String? = null
        var usedPreOpened = false

        try {
            for (ep in endpoints) {
                val streamProvider: () -> InputStream? = {
                    if (!usedPreOpened && src.preOpenedStream != null) {
                        usedPreOpened = true
                        src.preOpenedStream
                    } else {
                        src.openStream()
                    }
                }
                val reqBody = object : RequestBody() {
                    override fun contentType() = src.mimeType.toMediaType()
                    override fun contentLength(): Long = if (src.sizeBytes > 0L) src.sizeBytes else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val ins = streamProvider() ?: throw IOException("无法读取所选文件")
                        ins.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            var lastUiAt = 0L
                            var winBytes = 0L
                            var winStart = System.currentTimeMillis()
                            var speedBps = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                sink.write(buf, 0, n)
                                sent += n
                                winBytes += n
                                val now = System.currentTimeMillis()
                                if (now - lastUiAt >= 120L) {
                                    val elapsed = (now - winStart).coerceAtLeast(1L)
                                    if (elapsed >= 350L) {
                                        speedBps = (winBytes * 1000L) / elapsed
                                        winBytes = 0L
                                        winStart = now
                                    }
                                    liveProgress[tempId] = sent to speedBps
                                    rebuildRows()
                                    val pct = if (src.sizeBytes > 0L) ((sent * 100L) / src.sizeBytes).toInt() else -1
                                    val text = formatBytes(sent) + if (speedBps > 0L) " · ${formatBytes(speedBps)}/s" else ""
                                    notifier.showProgress(tempId, "正在发送 ${src.displayName}", text, pct, isUpload = true)
                                    lastUiAt = now
                                }
                            }
                            sink.flush()
                        }
                    }
                }

                try {
                    val req = Request.Builder()
                        .url(ep.httpUrl("/api/files/upload"))
                        .header("Authorization", "Bearer $token")
                        .header("X-Muse-File-Name", encodedName)
                        .header("X-Muse-Batch-Id", batchId)
                        .header("X-Muse-Batch-Count", batchCount.toString())
                        .header("X-Muse-Batch-Index", batchIndex.toString())
                        .header("X-Muse-Mime", src.mimeType)
                        .apply {
                            if (src.sizeBytes > 0L) header("X-Muse-File-Size", src.sizeBytes.toString())
                        }
                        .post(reqBody)
                        .build()

                    val call = clientFor(ep).newCall(req)
                    activeCalls[tempId] = call
                    val resp = try {
                        call.execute()
                    } finally {
                        activeCalls.remove(tempId)
                    }

                    resp.use { r ->
                        val bodyText = r.body?.string().orEmpty()
                        if (r.code == 401) {
                            markLocalFailed(tempId, "设备授权已失效，请重新配对")
                            return
                        }
                        if (r.code == 403) {
                            markLocalFailed(tempId, bodyText.ifBlank { "电脑端已关闭文件传输" })
                            return
                        }
                        if (!r.isSuccessful) {
                            throw IOException(bodyText.ifBlank { "HTTP ${r.code}" })
                        }
                        liveProgress.remove(tempId)
                        synchronized(localEntriesLock) {
                            // Remove temporary local upload item once PC broadcasts canonical completed item
                            localEntries.remove(tempId)
                        }
                        persistLocalEntries()
                        rebuildRows()
                        haptics.buttonClick()
                        notifier.showCompleted(tempId, "已发送至电脑", src.displayName)
                        _feedback.tryEmit(FileTransferFeedback("已发送到电脑：${src.displayName}"))
                        return
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastError = t.message ?: "上传失败"
                }
            }
        } finally {
            if (!usedPreOpened) runCatching { src.preOpenedStream?.close() }
        }

        liveProgress.remove(tempId)
        markLocalFailed(tempId, lastError ?: "上传失败")
    }

    // ---------------- Thumbnails & Post-Receive Actions ----------------

    suspend fun fetchThumbnailBitmap(itemId: String): ImageBitmap? = withContext(Dispatchers.IO) {
        thumbCache.get(itemId)?.let { return@withContext it.asImageBitmap() }
        val endpoints = client.orderedEndpointsForHttp(prefs.host, prefs.port, prefs.remoteUrl)
        val token = prefs.token
        if (endpoints.isEmpty() || token.isBlank()) return@withContext null

        for (ep in endpoints) {
            val bmp = runCatching {
                val req = Request.Builder()
                    .url(ep.httpUrl("/api/files/item/$itemId/thumb"))
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                clientFor(ep).newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.bytes()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }
            }.getOrNull()
            if (bmp != null) {
                thumbCache.put(itemId, bmp)
                return@withContext bmp.asImageBitmap()
            }
        }
        null
    }

    fun openFile(row: FileTransferRow) {
        val uri = row.localUriString?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, row.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(Intent.createChooser(intent, "打开文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            _feedback.tryEmit(FileTransferFeedback("没有找到可打开该文件的应用", isError = true))
        }
    }

    fun shareFile(row: FileTransferRow) {
        val uri = row.localUriString?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = row.mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(Intent.createChooser(intent, "分享文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            _feedback.tryEmit(FileTransferFeedback("分享失败：${it.message}", isError = true))
        }
    }

    fun saveToGallery(row: FileTransferRow) {
        val srcUri = row.localUriString?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _feedback.tryEmit(FileTransferFeedback("当前系统版本请直接从文件管理器查看", isError = false))
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                val isVideo = row.mimeType.startsWith("video/")
                val collection = if (isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val relDir = if (isVideo) "${Environment.DIRECTORY_MOVIES}/Muse_Helm" else "${Environment.DIRECTORY_PICTURES}/Muse_Helm"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, row.fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, row.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val dstUri = appContext.contentResolver.insert(collection, values)
                    ?: throw IOException("创建相册条目失败")
                try {
                    appContext.contentResolver.openInputStream(srcUri)?.use { ins ->
                        appContext.contentResolver.openOutputStream(dstUri)?.use { os ->
                            ins.copyTo(os, 64 * 1024)
                        } ?: throw IOException("打开相册输出流失败")
                    } ?: throw IOException("读取已接收文件失败")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    appContext.contentResolver.update(dstUri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { appContext.contentResolver.delete(dstUri, null, null) }
                    throw t
                }
            }.onSuccess {
                haptics.buttonClick()
                _feedback.tryEmit(FileTransferFeedback("已存入相册 Muse_Helm"))
            }.onFailure {
                _feedback.tryEmit(FileTransferFeedback("存入相册失败：${it.message}", isError = true))
            }
        }
    }

    // ---------------- MediaStore / File Helpers ----------------

    private fun createDownloadTarget(fileName: String, mimeType: String): Uri? {
        val safeName = sanitizeLocalName(fileName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uniqueName = uniqueMediaStoreDownloadName(safeName)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, uniqueName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Muse_Helm")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            appContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } else {
            val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
            val dir = File(base, "Muse_Helm").apply { mkdirs() }
            val dst = uniqueJavaFile(dir, safeName)
            Uri.fromFile(dst)
        }
    }

    private fun uniqueMediaStoreDownloadName(fileName: String): String {
        val existing = mutableSetOf<String>()
        runCatching {
            val projection = arrayOf(MediaStore.Downloads.DISPLAY_NAME)
            val selection = "${MediaStore.Downloads.RELATIVE_PATH} = ?"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/Muse_Helm/")
            appContext.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                while (cursor.moveToNext() && idx >= 0) {
                    cursor.getString(idx)?.let { existing.add(it.lowercase(Locale.ROOT)) }
                }
            }
        }
        if (!existing.contains(fileName.lowercase(Locale.ROOT))) return fileName
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        for (n in 1..9999) {
            val candidate = "$stem ($n)$ext"
            if (!existing.contains(candidate.lowercase(Locale.ROOT))) return candidate
        }
        return "$stem-${System.currentTimeMillis()}$ext"
    }

    private fun uniqueJavaFile(dir: File, fileName: String): File {
        val first = File(dir, fileName)
        if (!first.exists()) return first
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        for (n in 1..9999) {
            val candidate = File(dir, "$stem ($n)$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "$stem-${System.currentTimeMillis()}$ext")
    }

    private fun finalizeMediaStorePending(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            runCatching { appContext.contentResolver.update(uri, values, null, null) }
        }
    }

    private fun deleteQuietly(uri: Uri) {
        runCatching {
            if (uri.scheme == "content") {
                appContext.contentResolver.delete(uri, null, null)
            } else if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            }
        }
    }

    private fun queryUriSize(uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).length() } ?: 0L
        }
        return runCatching {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
        }.getOrDefault(0L)
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return sanitizeLocalName(name) to size
    }

    private fun sanitizeLocalName(raw: String): String {
        val tail = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = tail.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1F]"), "_").trimEnd('.', ' ')
        return cleaned.ifBlank { "file_${System.currentTimeMillis()}" }
    }

    companion object {
        fun shouldAutoReceive(
            transport: TransportMode,
            batchSizeBytes: Long,
            autoReceiveMaxMb: Int,
        ): Boolean {
            val fastLocalLink = transport == TransportMode.LAN || transport == TransportMode.USB
            val thresholdBytes = autoReceiveMaxMb.coerceIn(1, 4096).toLong() * 1024L * 1024L
            return fastLocalLink && batchSizeBytes in 0L..thresholdBytes
        }

        fun formatBytes(bytes: Long): String = when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}

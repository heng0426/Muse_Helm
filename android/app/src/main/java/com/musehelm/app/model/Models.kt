package com.musehelm.app.model

import androidx.compose.runtime.Immutable
import com.musehelm.app.update.AndroidUpdateManifest
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

const val PROTOCOL_VERSION = 2
const val PORTRAIT_GRID_COLS = 4
const val PORTRAIT_GRID_ROWS = 10
const val LANDSCAPE_GRID_COLS = 12
const val LANDSCAPE_GRID_ROWS = 6
const val DEFAULT_TEMPLATE_KEY = "__default__"

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    AUTH_EXPIRED,
}

enum class TransportMode {
    DISCONNECTED,
    USB,
    LAN,
    TAILSCALE,
    REMOTE_WSS,
}

enum class VoiceUiState {
    IDLE,
    LISTENING_PTT,
    LISTENING_LOCKED,
    RECOGNIZING,
    ERROR,
}

enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM,
}

@Immutable
data class DiscoveredHost(
    val serverId: String = "",
    val name: String,
    val host: String,
    val port: Int,
    val lanIps: List<String> = emptyList(),
    val tailscaleIp: String? = null,
    val remoteUrl: String = "",
    val viaUsb: Boolean = false,
)

@Immutable
data class SavedServerProfile(
    val serverId: String,
    val serverName: String,
    val token: String,
    val port: Int = 28910,
    val lanHosts: List<String> = emptyList(),
    val tailscaleIp: String = "",
    val remoteUrl: String = "",
    val lastConnectedAt: Long = 0L,
    val authExpired: Boolean = false,
) {
    val primaryLanHost: String
        get() = lanHosts.firstOrNull().orEmpty()

    val hasValidToken: Boolean
        get() = token.isNotBlank() && !authExpired

    fun toJson(): JSONObject = JSONObject().apply {
        put("serverId", serverId)
        put("serverName", serverName)
        put("token", token)
        put("port", port)
        put("lanHosts", JSONArray(lanHosts))
        put("tailscaleIp", tailscaleIp)
        put("remoteUrl", remoteUrl)
        put("lastConnectedAt", lastConnectedAt)
        put("authExpired", authExpired)
    }

    companion object {
        fun fromJson(obj: JSONObject?): SavedServerProfile? {
            if (obj == null) return null
            val serverId = obj.optString("serverId").trim()
            if (serverId.isBlank()) return null
            val lanArr = obj.optJSONArray("lanHosts")
            val lanList = buildList {
                if (lanArr != null) {
                    for (i in 0 until lanArr.length()) {
                        val ip = lanArr.optString(i).trim()
                        if (ip.isNotBlank() && !contains(ip)) add(ip)
                    }
                }
            }
            return SavedServerProfile(
                serverId = serverId,
                serverName = obj.optString("serverName").trim().ifBlank { "Windows PC" },
                token = obj.optString("token").trim(),
                port = obj.optInt("port", 28910).coerceIn(1, 65535),
                lanHosts = lanList,
                tailscaleIp = obj.optString("tailscaleIp").trim(),
                remoteUrl = obj.optString("remoteUrl").trim(),
                lastConnectedAt = obj.optLong("lastConnectedAt", 0L),
                authExpired = obj.optBoolean("authExpired", false),
            )
        }

        fun listToJson(list: List<SavedServerProfile>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(raw: String?): List<SavedServerProfile> {
            if (raw.isNullOrBlank()) return emptyList()
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }
    }
}

data class PairCredentials(
    val deviceId: String,
    val deviceToken: String,
    val serverId: String,
    val serverName: String,
    val port: Int,
    val lanIps: List<String> = emptyList(),
    val tailscaleIp: String = "",
    val remoteUrl: String = "",
)

@Immutable
data class PendingPairConfirmation(
    val requestId: String,
    val pollSecret: String,
    val endpointBaseUrl: String,
    val host: String,
    val port: Int,
    val serverId: String,
    val serverName: String,
    val verifyCode: String,
    val expiresAtMs: Long,
)

data class PairQrPayload(
    val ips: List<String>,
    val port: Int,
    val code: String,
    val serverName: String,
    val remoteUrl: String = "",
) {
    companion object {
        private fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            return rawQuery.split("&")
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) null
                    else {
                        val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                        val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                        k to v
                    }
                }
                .toMap()
        }

        fun parse(raw: String): PairQrPayload? {
            val trimmed = raw.trim()
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val params = parseQueryParams(uri.rawQuery)
            if (trimmed.startsWith("musehelm://pair")) {
                val ips = params["ips"]
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                val port = params["port"]?.toIntOrNull() ?: 28910
                val code = params["code"]?.trim()?.uppercase() ?: return null
                val name = params["name"]?.ifBlank { "Windows PC" } ?: "Windows PC"
                val remote = params["remote"]?.trim().orEmpty()
                if (ips.isEmpty() && remote.isBlank()) return null
                if (code.isEmpty()) return null
                return PairQrPayload(ips, port, code, name, remote)
            }
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                val host = uri.host ?: return null
                val defaultPort = if (trimmed.startsWith("https://")) 443 else 28910
                val port = if (uri.port > 0) uri.port else defaultPort
                val code = params["code"]?.trim()?.uppercase() ?: return null
                val base = if (trimmed.startsWith("https://")) "https://$host" + if (uri.port > 0 && uri.port != 443) ":${uri.port}" else "" else ""
                return PairQrPayload(listOf(if (base.isNotEmpty()) base else host), port, code, host, base)
            }
            return null
        }
    }
}

@Immutable
data class DeviceScreenInfo(
    val widthDp: Float,
    val heightDp: Float,
    val aspectRatio: Float,
    val orientation: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("widthDp", widthDp.toDouble())
        put("heightDp", heightDp.toDouble())
        put("aspectRatio", aspectRatio.toDouble())
        put("orientation", orientation)
    }
}

@Immutable
data class MacroStep(
    val kind: String,
    val value: String,
)

@Immutable
data class CustomButton(
    val id: String,
    val label: String,
    val subtitle: String = "",
    val icon: String = "zap",
    val color: String = "neutral",
    val actionType: String = "hotkey",
    val target: String = "",
    val args: String = "",
    val autoEnter: Boolean = false,
    val steps: List<MacroStep> = emptyList(),
)

@Immutable
data class MacroGroup(
    val id: String,
    val name: String,
    val icon: String = "sparkles",
    val buttons: List<CustomButton> = emptyList(),
)

enum class WidgetType(val wireName: String) {
    MACRO_GRID("macro_grid"),
    SINGLE_MACRO("single_macro"),
    VOICE_PAD("voice_pad"),
    TRACKPAD("trackpad"),
    CURSOR_BAR("cursor_bar"),
    MEDIA_PLAYER("media_player"),
    MASTER_VOLUME("master_volume"),
    APP_MIXER("app_mixer"),
    WINDOW_SWITCHER("window_switcher"),
    SYSTEM_HUD("system_hud"),
    PAGE_JUMP("page_jump");

    companion object {
        fun fromWire(raw: String): WidgetType? = entries.firstOrNull { it.wireName == raw }
    }
}

@Immutable
data class WidgetInstance(
    val id: String,
    val type: WidgetType,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val configJson: String = "{}",
) {
    fun configObj(): JSONObject = runCatching { JSONObject(configJson) }.getOrElse { JSONObject() }

    fun cfgString(key: String, default: String = ""): String = configObj().optString(key, default)

    fun cfgBool(key: String, default: Boolean = false): Boolean {
        val obj = configObj()
        return if (obj.has(key) && !obj.isNull(key)) obj.optBoolean(key, default) else default
    }

    fun cfgIntOrNull(key: String): Int? {
        val obj = configObj()
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.opt(key)
        return when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        }
    }

    fun cfgStringList(key: String): List<String> {
        val arr = configObj().optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.isNotBlank()) add(s)
            }
        }
    }

    fun withPatchedConfig(mutator: JSONObject.() -> Unit): WidgetInstance {
        val next = configObj().apply(mutator)
        return copy(configJson = next.toString())
    }
}

@Immutable
data class PageCanvas(
    val cols: Int,
    val rows: Int,
    val widgets: List<WidgetInstance>,
)

@Immutable
data class WorkspacePage(
    val id: String,
    val name: String,
    val icon: String = "layout",
    val matchProcesses: List<String> = emptyList(),
    val lockAutoLeave: Boolean = false,
    val immersive: Boolean = false,
    val portrait: PageCanvas,
    val landscape: PageCanvas,
) {
    fun canvasFor(isLandscape: Boolean): PageCanvas = if (isLandscape) landscape else portrait
}

@Immutable
data class DeviceLayoutSummary(
    val deviceKey: String,
    val deviceName: String,
    val pageCount: Int,
    val updatedAt: String,
    val online: Boolean,
)

@Immutable
data class LocalPhoneLayoutBundle(
    val schemaVersion: Int = 2,
    val deviceKey: String,
    val deviceName: String,
    val customized: Boolean,
    val lastSyncedServerId: String,
    val lastSyncedServerName: String,
    val layoutRevision: Long,
    val updatedAt: String,
    val autoSwitchPages: Boolean,
    val activePageId: String,
    val pages: List<WorkspacePage>,
    val macroGroups: List<MacroGroup>,
)

@Immutable
data class VoiceHistoryEntry(
    val id: Long,
    val text: String,
    val timestampMs: Long,
    val injected: Boolean,
)

@Immutable
data class AppAudioSession(
    val id: String,
    val pid: Int,
    val processName: String,
    val displayName: String,
    val volume: Float,
    val muted: Boolean,
    val active: Boolean,
)

@Immutable
data class VolumeState(
    val master: Float = 0.5f,
    val muted: Boolean = false,
    val sessions: List<AppAudioSession> = emptyList(),
)

@Immutable
data class MediaSource(
    val id: String,
    val kind: String,
    val appName: String,
    val badge: String,
    val title: String,
    val artist: String,
    val status: String,
    val positionSec: Double?,
    val durationSec: Double?,
    val canSeek: Boolean,
    val canSkip: Boolean,
    val volume: Float?,
    val muted: Boolean?,
    val pid: Int?,
    val siteAdapter: String?,
)

@Immutable
data class MediaState(
    val activeSourceId: String? = null,
    val locked: Boolean = false,
    val extensionConnected: Boolean = false,
    val sources: List<MediaSource> = emptyList(),
)

@Immutable
data class HudStats(
    val foregroundApp: String = "",
    val foregroundTitle: String = "",
    val cpuPercent: Float = 0f,
    val memoryPercent: Float = 0f,
    val elevatedWarning: Boolean = false,
)

@Immutable
data class SwitchableWindow(
    val hwnd: Long,
    val pid: Int,
    val processName: String,
    val windowTitle: String,
    val isForeground: Boolean = false,
    val isMinimized: Boolean = false,
)

@Immutable
data class VoiceSummary(
    val engine: String = "sensevoice_local",
    val localModelReady: Boolean = false,
    val cloudConfigured: Boolean = false,
    val glossaryCount: Int = 0,
)

@Immutable
data class NotifyBanner(
    val id: String,
    val title: String,
    val body: String,
    val level: String,
    val vibrate: Boolean,
    val wakeScreen: Boolean,
    val timestamp: Long,
)

@Immutable
data class VoiceResultBanner(
    val sessionId: Int,
    val rawText: String,
    val finalText: String,
    val injected: Boolean,
    val draftMode: Boolean,
    val elapsedMs: Long,
)

@Immutable
data class LayoutSyncEvent(
    val serverId: String,
    val serverName: String,
    val hasDeviceLayout: Boolean,
    val layoutRevision: Long,
    val reason: String,
    val followPreviewPageId: String?,
    val snapshot: ConsoleSnapshot,
)

@Immutable
data class ClipboardConfig(
    val enabled: Boolean = true,
    val autoPushPc: Boolean = true,
    val autoApplyRemote: Boolean = true,
    val syncImages: Boolean = true,
    val maxImageMb: Int = 10,
    val maxHistory: Int = 30,
)

@Immutable
data class ClipboardPeerInfo(
    val deviceKey: String,
    val name: String,
    val platform: String = "android", // "pc" | "android" | "web"
    val online: Boolean = false,
    val pushTo: Boolean = false,
    val acceptFrom: Boolean = false,
    val peerAcceptsMe: Boolean = false,
    val peerPushesToMe: Boolean = false,
)

@Immutable
data class ClipboardEntry(
    val id: String,
    val kind: String, // "text" | "image"
    val sha256: String,
    val sourceDeviceKey: String,
    val sourceDeviceName: String,
    val deliveredTo: List<String> = emptyList(),
    val createdAt: Long,
    val byteSize: Int,
    val text: String? = null,
    val preview: String = "",
    val mimeType: String = "text/plain; charset=utf-8",
    val width: Int? = null,
    val height: Int? = null,
    val hasBlob: Boolean = false,
)

@Immutable
data class ClipboardSyncState(
    val config: ClipboardConfig = ClipboardConfig(),
    val entries: List<ClipboardEntry> = emptyList(),
    val peers: List<ClipboardPeerInfo> = emptyList(),
)

@Immutable
data class NetworkHintEvent(
    val serverId: String = "",
    val serverName: String = "",
    val port: Int = 28910,
    val lanIps: List<String> = emptyList(),
    val tailscaleIp: String? = null,
    val remoteUrl: String = "",
    val usbReady: Boolean = false,
)

@Immutable
data class ClipboardItemEvent(
    val entry: ClipboardEntry,
    val apply: Boolean,
)

@Immutable
data class FileTransferConfig(
    val enabled: Boolean = true,
    val autoOfferClipboardFiles: Boolean = true,
    val autoReceiveMaxMb: Int = 100,
    val downloadDir: String = "",
    val maxHistory: Int = 20,
)

@Immutable
data class FileTransferItem(
    val id: String,
    val batchId: String,
    val direction: String, // "pc_to_phone" | "phone_to_pc"
    val mode: String,      // "copy_offer" | "drag_push" | "phone_upload"
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val sha256: String? = null,
    val hasThumbnail: Boolean = false,
    val targetDeviceKeys: List<String> = emptyList(),
    val sourceDeviceKey: String = "",
    val sourceDeviceName: String = "",
    val createdAt: Long = 0L,
    val expiresAt: Long = 0L,
    val status: String = "pending",
    val batchSizeBytes: Long = 0L,
    val batchCount: Int = 1,
    val batchIndex: Int = 0,
    val error: String? = null,
)

@Immutable
data class FileTransferState(
    val config: FileTransferConfig = FileTransferConfig(),
    val items: List<FileTransferItem> = emptyList(),
    val sendToInstalled: Boolean = false,
    val effectiveDownloadDir: String = "",
)

@Immutable
data class FileOfferEvent(
    val batchId: String,
    val mode: String, // "copy_offer" | "drag_push"
    val items: List<FileTransferItem>,
    val batchSizeBytes: Long,
)

@Immutable
data class ConsoleSnapshot(
    val serverId: String = "",
    val serverName: String = "",
    val deviceKey: String = "",
    val hasDeviceLayout: Boolean = false,
    val layoutRevision: Long = 0L,
    val pages: List<WorkspacePage> = emptyList(),
    val macroGroups: List<MacroGroup> = emptyList(),
    val activePageId: String = "",
    val autoSwitchPages: Boolean = true,
    val availableDeviceLayouts: List<DeviceLayoutSummary> = emptyList(),
    val lanIps: List<String> = emptyList(),
    val tailscaleIp: String? = null,
    val volume: VolumeState = VolumeState(),
    val media: MediaState = MediaState(),
    val hud: HudStats = HudStats(),
    val voice: VoiceSummary = VoiceSummary(),
    val clipboard: ClipboardSyncState = ClipboardSyncState(),
    val fileTransfer: FileTransferState = FileTransferState(),
    val androidUpdate: AndroidUpdateManifest? = null,
)

object ProtocolParsers {
    fun parseButton(b: JSONObject): CustomButton {
        val stepsArr = b.optJSONArray("steps")
        val steps = buildList {
            if (stepsArr != null) {
                for (k in 0 until stepsArr.length()) {
                    val s = stepsArr.optJSONObject(k) ?: continue
                    add(MacroStep(s.optString("kind"), s.optString("value")))
                }
            }
        }
        return CustomButton(
            id = b.optString("id"),
            label = b.optString("label"),
            subtitle = b.optString("subtitle"),
            icon = b.optString("icon", "zap"),
            color = b.optString("color", "neutral"),
            actionType = b.optString("actionType", "hotkey"),
            target = b.optString("target"),
            args = b.optString("args"),
            autoEnter = b.optBoolean("autoEnter", false),
            steps = steps,
        )
    }

    fun parseMacroGroups(arr: JSONArray?): List<MacroGroup> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val btnsArr = obj.optJSONArray("buttons")
                val btns = buildList {
                    if (btnsArr != null) {
                        for (j in 0 until btnsArr.length()) {
                            val b = btnsArr.optJSONObject(j) ?: continue
                            add(parseButton(b))
                        }
                    }
                }
                add(
                    MacroGroup(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        icon = obj.optString("icon", "sparkles"),
                        buttons = btns,
                    ),
                )
            }
        }
    }

    fun parseWidget(obj: JSONObject): WidgetInstance? {
        val type = WidgetType.fromWire(obj.optString("type")) ?: return null
        val cfgObj = obj.optJSONObject("config") ?: JSONObject()
        return WidgetInstance(
            id = obj.optString("id"),
            type = type,
            x = obj.optInt("x", 0),
            y = obj.optInt("y", 0),
            w = obj.optInt("w", 1),
            h = obj.optInt("h", 1),
            configJson = cfgObj.toString(),
        )
    }

    fun parseCanvas(obj: JSONObject?, defaultCols: Int, defaultRows: Int): PageCanvas {
        if (obj == null) return PageCanvas(defaultCols, defaultRows, emptyList())
        val cols = obj.optInt("cols", defaultCols).coerceIn(1, 24)
        val rows = obj.optInt("rows", defaultRows).coerceIn(1, 24)
        val arr = obj.optJSONArray("widgets")
        val widgets = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val wObj = arr.optJSONObject(i) ?: continue
                    parseWidget(wObj)?.let { add(it) }
                }
            }
        }
        return PageCanvas(cols = cols, rows = rows, widgets = widgets)
    }

    fun parsePages(arr: JSONArray?): List<WorkspacePage> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val procsArr = obj.optJSONArray("matchProcesses")
                val procs = buildList {
                    if (procsArr != null) {
                        for (k in 0 until procsArr.length()) {
                            val s = procsArr.optString(k)
                            if (s.isNotBlank()) add(s)
                        }
                    }
                }
                add(
                    WorkspacePage(
                        id = obj.optString("id"),
                        name = obj.optString("name", "未命名"),
                        icon = obj.optString("icon", "layout"),
                        matchProcesses = procs,
                        lockAutoLeave = obj.optBoolean("lockAutoLeave", false),
                        immersive = obj.optBoolean("immersive", false),
                        portrait = parseCanvas(
                            obj.optJSONObject("portrait"),
                            PORTRAIT_GRID_COLS,
                            PORTRAIT_GRID_ROWS,
                        ),
                        landscape = parseCanvas(
                            obj.optJSONObject("landscape"),
                            LANDSCAPE_GRID_COLS,
                            LANDSCAPE_GRID_ROWS,
                        ),
                    ),
                )
            }
        }
    }

    fun parseDeviceLayoutSummaries(arr: JSONArray?): List<DeviceLayoutSummary> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("deviceKey")
                if (key.isBlank()) continue
                add(
                    DeviceLayoutSummary(
                        deviceKey = key,
                        deviceName = obj.optString("deviceName", key),
                        pageCount = obj.optInt("pageCount", 0),
                        updatedAt = obj.optString("updatedAt"),
                        online = obj.optBoolean("online", false),
                    ),
                )
            }
        }
    }

    fun parseVolume(obj: JSONObject?): VolumeState {
        if (obj == null) return VolumeState()
        val arr = obj.optJSONArray("sessions")
        val sessions = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    add(
                        AppAudioSession(
                            id = s.optString("id"),
                            pid = s.optInt("pid"),
                            processName = s.optString("processName"),
                            displayName = s.optString("displayName"),
                            volume = s.optDouble("volume", 1.0).toFloat(),
                            muted = s.optBoolean("muted", false),
                            active = s.optBoolean("active", false),
                        ),
                    )
                }
            }
        }
        return VolumeState(
            master = obj.optDouble("master", 0.5).toFloat(),
            muted = obj.optBoolean("muted", false),
            sessions = sessions,
        )
    }

    fun parseMedia(obj: JSONObject?): MediaState {
        if (obj == null) return MediaState()
        val arr = obj.optJSONArray("sources")
        val sources = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    add(
                        MediaSource(
                            id = s.optString("id"),
                            kind = s.optString("kind"),
                            appName = s.optString("appName"),
                            badge = s.optString("badge"),
                            title = s.optString("title"),
                            artist = s.optString("artist"),
                            status = s.optString("status", "paused"),
                            positionSec = if (s.isNull("positionSec")) null else s.optDouble("positionSec"),
                            durationSec = if (s.isNull("durationSec")) null else s.optDouble("durationSec"),
                            canSeek = s.optBoolean("canSeek", false),
                            canSkip = s.optBoolean("canSkip", false),
                            volume = if (s.isNull("volume")) null else s.optDouble("volume").toFloat(),
                            muted = if (s.isNull("muted")) null else s.optBoolean("muted"),
                            pid = if (s.isNull("pid")) null else s.optInt("pid"),
                            siteAdapter = s.optString("siteAdapter").ifBlank { null },
                        ),
                    )
                }
            }
        }
        return MediaState(
            activeSourceId = obj.optString("activeSourceId").ifBlank { null },
            locked = obj.optBoolean("locked", false),
            extensionConnected = obj.optBoolean("extensionConnected", false),
            sources = sources,
        )
    }

    fun parseHud(obj: JSONObject?): HudStats {
        if (obj == null) return HudStats()
        return HudStats(
            foregroundApp = obj.optString("foregroundApp"),
            foregroundTitle = obj.optString("foregroundTitle"),
            cpuPercent = obj.optDouble("cpuPercent", 0.0).toFloat(),
            memoryPercent = obj.optDouble("memoryPercent", 0.0).toFloat(),
            elevatedWarning = obj.optBoolean("elevatedWarning", false),
        )
    }

    fun parseVoice(obj: JSONObject?): VoiceSummary {
        if (obj == null) return VoiceSummary()
        return VoiceSummary(
            engine = obj.optString("engine", "sensevoice_local"),
            localModelReady = obj.optBoolean("localModelReady", false),
            cloudConfigured = obj.optBoolean("cloudConfigured", false),
            glossaryCount = obj.optInt("glossaryCount", 0),
        )
    }

    fun parseSwitchableWindows(arr: JSONArray?): List<SwitchableWindow> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val w = arr.optJSONObject(i) ?: continue
                val hwnd = w.optLong("hwnd", 0L)
                if (hwnd == 0L) continue
                add(
                    SwitchableWindow(
                        hwnd = hwnd,
                        pid = w.optInt("pid", 0),
                        processName = w.optString("processName"),
                        windowTitle = w.optString("windowTitle"),
                        isForeground = w.optBoolean("isForeground", false),
                        isMinimized = w.optBoolean("isMinimized", false),
                    ),
                )
            }
        }
    }

    fun parseClipboardConfig(obj: JSONObject?): ClipboardConfig {
        if (obj == null) return ClipboardConfig()
        return ClipboardConfig(
            enabled = obj.optBoolean("enabled", true),
            autoPushPc = obj.optBoolean("autoPushPc", true),
            autoApplyRemote = obj.optBoolean("autoApplyRemote", true),
            syncImages = obj.optBoolean("syncImages", true),
            maxImageMb = obj.optInt("maxImageMb", 10).coerceIn(1, 25),
            maxHistory = obj.optInt("maxHistory", 30).coerceIn(5, 100),
        )
    }

    fun parseClipboardPeerInfo(obj: JSONObject?): ClipboardPeerInfo? {
        if (obj == null) return null
        val key = obj.optString("deviceKey")
        if (key.isBlank()) return null
        return ClipboardPeerInfo(
            deviceKey = key,
            name = obj.optString("name", key),
            platform = obj.optString("platform", "android"),
            online = obj.optBoolean("online", false),
            pushTo = obj.optBoolean("pushTo", false),
            acceptFrom = obj.optBoolean("acceptFrom", false),
            peerAcceptsMe = obj.optBoolean("peerAcceptsMe", false),
            peerPushesToMe = obj.optBoolean("peerPushesToMe", false),
        )
    }

    fun parseClipboardEntry(obj: JSONObject?): ClipboardEntry? {
        if (obj == null) return null
        val id = obj.optString("id")
        if (id.isBlank()) return null
        val deliveredArr = obj.optJSONArray("deliveredTo")
        val deliveredTo = buildList {
            if (deliveredArr != null) {
                for (i in 0 until deliveredArr.length()) {
                    val s = deliveredArr.optString(i)
                    if (s.isNotBlank()) add(s)
                }
            }
        }
        return ClipboardEntry(
            id = id,
            kind = obj.optString("kind", "text"),
            sha256 = obj.optString("sha256"),
            sourceDeviceKey = obj.optString("sourceDeviceKey"),
            sourceDeviceName = obj.optString("sourceDeviceName"),
            deliveredTo = deliveredTo,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            byteSize = obj.optInt("byteSize", 0),
            text = if (obj.isNull("text")) null else obj.optString("text"),
            preview = obj.optString("preview"),
            mimeType = obj.optString("mimeType", "text/plain; charset=utf-8"),
            width = if (obj.isNull("width")) null else obj.optInt("width"),
            height = if (obj.isNull("height")) null else obj.optInt("height"),
            hasBlob = obj.optBoolean("hasBlob", false),
        )
    }

    fun parseClipboardState(obj: JSONObject?): ClipboardSyncState {
        if (obj == null) return ClipboardSyncState()
        val arr = obj.optJSONArray("entries")
        val entries = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    parseClipboardEntry(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }
        val peersArr = obj.optJSONArray("peers")
        val peers = buildList {
            if (peersArr != null) {
                for (i in 0 until peersArr.length()) {
                    parseClipboardPeerInfo(peersArr.optJSONObject(i))?.let { add(it) }
                }
            }
        }
        return ClipboardSyncState(
            config = parseClipboardConfig(obj.optJSONObject("config")),
            entries = entries,
            peers = peers,
        )
    }

    fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotBlank()) add(s)
            }
        }
    }

    fun parseNetworkHint(obj: JSONObject?): NetworkHintEvent? {
        if (obj == null) return null
        return NetworkHintEvent(
            serverId = obj.optString("serverId"),
            serverName = obj.optString("serverName"),
            port = obj.optInt("port", 28910),
            lanIps = parseStringList(obj.optJSONArray("lanIps")),
            tailscaleIp = if (obj.isNull("tailscaleIp")) null else obj.optString("tailscaleIp").ifBlank { null },
            remoteUrl = obj.optString("remoteUrl"),
            usbReady = obj.optBoolean("usbReady", false),
        )
    }

    fun parseFileTransferConfig(obj: JSONObject?): FileTransferConfig {
        if (obj == null) return FileTransferConfig()
        return FileTransferConfig(
            enabled = obj.optBoolean("enabled", true),
            autoOfferClipboardFiles = obj.optBoolean("autoOfferClipboardFiles", true),
            autoReceiveMaxMb = obj.optInt("autoReceiveMaxMb", 100).coerceIn(1, 4096),
            downloadDir = obj.optString("downloadDir"),
            maxHistory = obj.optInt("maxHistory", 20).coerceIn(5, 100),
        )
    }

    fun parseFileTransferItem(obj: JSONObject?): FileTransferItem? {
        if (obj == null) return null
        val id = obj.optString("id")
        if (id.isBlank()) return null
        val targetsArr = obj.optJSONArray("targetDeviceKeys")
        val targets = buildList {
            if (targetsArr != null) {
                for (i in 0 until targetsArr.length()) {
                    val s = targetsArr.optString(i)
                    if (s.isNotBlank()) add(s)
                }
            }
        }
        return FileTransferItem(
            id = id,
            batchId = obj.optString("batchId"),
            direction = obj.optString("direction", "pc_to_phone"),
            mode = obj.optString("mode", "copy_offer"),
            fileName = obj.optString("fileName", "file"),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            mimeType = obj.optString("mimeType", "application/octet-stream"),
            sha256 = if (obj.isNull("sha256")) null else obj.optString("sha256").ifBlank { null },
            hasThumbnail = obj.optBoolean("hasThumbnail", false),
            targetDeviceKeys = targets,
            sourceDeviceKey = obj.optString("sourceDeviceKey"),
            sourceDeviceName = obj.optString("sourceDeviceName"),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            expiresAt = obj.optLong("expiresAt", 0L),
            status = obj.optString("status", "pending"),
            batchSizeBytes = obj.optLong("batchSizeBytes", 0L),
            batchCount = obj.optInt("batchCount", 1).coerceAtLeast(1),
            batchIndex = obj.optInt("batchIndex", 0),
            error = if (obj.isNull("error")) null else obj.optString("error").ifBlank { null },
        )
    }

    fun parseFileTransferState(obj: JSONObject?): FileTransferState {
        if (obj == null) return FileTransferState()
        val arr = obj.optJSONArray("items")
        val items = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    parseFileTransferItem(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }
        return FileTransferState(
            config = parseFileTransferConfig(obj.optJSONObject("config")),
            items = items,
            sendToInstalled = obj.optBoolean("sendToInstalled", false),
            effectiveDownloadDir = obj.optString("effectiveDownloadDir"),
        )
    }

    fun parseFileOfferEvent(obj: JSONObject?): FileOfferEvent? {
        if (obj == null) return null
        val arr = obj.optJSONArray("items") ?: return null
        val items = buildList {
            for (i in 0 until arr.length()) {
                parseFileTransferItem(arr.optJSONObject(i))?.let { add(it) }
            }
        }
        if (items.isEmpty()) return null
        return FileOfferEvent(
            batchId = obj.optString("batchId"),
            mode = obj.optString("mode", "copy_offer"),
            items = items,
            batchSizeBytes = obj.optLong("batchSizeBytes", items.sumOf { it.sizeBytes }),
        )
    }

    fun parseSnapshot(obj: JSONObject): ConsoleSnapshot {
        val pages = parsePages(obj.optJSONArray("pages"))
        val rawActive = obj.optString("activePageId")
        val resolvedActive = if (pages.any { it.id == rawActive }) rawActive else pages.firstOrNull()?.id.orEmpty()
        return ConsoleSnapshot(
            serverId = obj.optString("serverId"),
            serverName = obj.optString("serverName"),
            deviceKey = obj.optString("deviceKey"),
            hasDeviceLayout = obj.optBoolean("hasDeviceLayout", false),
            layoutRevision = obj.optLong("layoutRevision", 0L),
            pages = pages,
            macroGroups = parseMacroGroups(obj.optJSONArray("macroGroups")),
            activePageId = resolvedActive,
            autoSwitchPages = obj.optBoolean("autoSwitchPages", true),
            availableDeviceLayouts = parseDeviceLayoutSummaries(obj.optJSONArray("availableDeviceLayouts")),
            lanIps = parseStringList(obj.optJSONArray("lanIps")),
            tailscaleIp = if (obj.isNull("tailscaleIp")) null else obj.optString("tailscaleIp").ifBlank { null },
            volume = parseVolume(obj.optJSONObject("volume")),
            media = parseMedia(obj.optJSONObject("media")),
            hud = parseHud(obj.optJSONObject("hud")),
            voice = parseVoice(obj.optJSONObject("voice")),
            clipboard = parseClipboardState(obj.optJSONObject("clipboard")),
            fileTransfer = parseFileTransferState(obj.optJSONObject("fileTransfer")),
            androidUpdate = AndroidUpdateManifest.parseOrNull(obj.optJSONObject("androidUpdate")),
        )
    }

    fun parseLocalBundle(obj: JSONObject): LocalPhoneLayoutBundle? {
        val pages = parsePages(obj.optJSONArray("pages"))
        if (pages.isEmpty()) return null
        return LocalPhoneLayoutBundle(
            schemaVersion = obj.optInt("schemaVersion", 2),
            deviceKey = obj.optString("deviceKey"),
            deviceName = obj.optString("deviceName"),
            customized = obj.optBoolean("customized", false),
            lastSyncedServerId = obj.optString("lastSyncedServerId"),
            lastSyncedServerName = obj.optString("lastSyncedServerName"),
            layoutRevision = obj.optLong("layoutRevision", 0L),
            updatedAt = obj.optString("updatedAt"),
            autoSwitchPages = obj.optBoolean("autoSwitchPages", true),
            activePageId = obj.optString("activePageId").ifBlank { pages.first().id },
            pages = pages,
            macroGroups = parseMacroGroups(obj.optJSONArray("macroGroups")),
        )
    }
}

object ProtocolSerializers {
    fun buttonToJson(b: CustomButton): JSONObject = JSONObject().apply {
        put("id", b.id)
        put("label", b.label)
        put("subtitle", b.subtitle)
        put("icon", b.icon)
        put("color", b.color)
        put("actionType", b.actionType)
        put("target", b.target)
        put("args", b.args)
        put("autoEnter", b.autoEnter)
        put(
            "steps",
            JSONArray().apply {
                b.steps.forEach { st ->
                    put(JSONObject().put("kind", st.kind).put("value", st.value))
                }
            },
        )
    }

    fun macroGroupsToJson(groups: List<MacroGroup>): JSONArray = JSONArray().apply {
        groups.forEach { g ->
            put(
                JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("icon", g.icon)
                    put("buttons", JSONArray().apply { g.buttons.forEach { put(buttonToJson(it)) } })
                },
            )
        }
    }

    fun widgetToJson(w: WidgetInstance): JSONObject = JSONObject().apply {
        put("id", w.id)
        put("type", w.type.wireName)
        put("x", w.x)
        put("y", w.y)
        put("w", w.w)
        put("h", w.h)
        put("config", w.configObj())
    }

    fun widgetsToJson(widgets: List<WidgetInstance>): JSONArray = JSONArray().apply {
        widgets.forEach { put(widgetToJson(it)) }
    }

    fun canvasToJson(c: PageCanvas): JSONObject = JSONObject().apply {
        put("cols", c.cols)
        put("rows", c.rows)
        put("widgets", widgetsToJson(c.widgets))
    }

    fun pageToJson(p: WorkspacePage): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("icon", p.icon)
        put("matchProcesses", JSONArray(p.matchProcesses))
        put("lockAutoLeave", p.lockAutoLeave)
        put("immersive", p.immersive)
        put("portrait", canvasToJson(p.portrait))
        put("landscape", canvasToJson(p.landscape))
    }

    fun pagesToJson(pages: List<WorkspacePage>): JSONArray = JSONArray().apply {
        pages.forEach { put(pageToJson(it)) }
    }

    fun localBundleToJson(b: LocalPhoneLayoutBundle): JSONObject = JSONObject().apply {
        put("schemaVersion", b.schemaVersion)
        put("deviceKey", b.deviceKey)
        put("deviceName", b.deviceName)
        put("customized", b.customized)
        put("lastSyncedServerId", b.lastSyncedServerId)
        put("lastSyncedServerName", b.lastSyncedServerName)
        put("layoutRevision", b.layoutRevision)
        put("updatedAt", b.updatedAt)
        put("autoSwitchPages", b.autoSwitchPages)
        put("activePageId", b.activePageId)
        put("pages", pagesToJson(b.pages))
        put("macroGroups", macroGroupsToJson(b.macroGroups))
    }
}

package com.musehelm.app.model

import androidx.compose.runtime.Immutable
import com.musehelm.app.update.AndroidUpdateManifest
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    AUTH_EXPIRED,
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
    val name: String,
    val host: String,
    val port: Int,
    val tailscaleIp: String? = null,
    val viaUsb: Boolean = false,
)

data class PairQrPayload(
    val ips: List<String>,
    val port: Int,
    val code: String,
    val serverName: String,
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
                if (ips.isEmpty() || code.isEmpty()) return null
                return PairQrPayload(ips, port, code, name)
            }
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                val host = uri.host ?: return null
                val port = if (uri.port > 0) uri.port else 28910
                val code = params["code"]?.trim()?.uppercase() ?: return null
                return PairQrPayload(listOf(host), port, code, host)
            }
            return null
        }
    }
}

@Immutable
data class CustomButton(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: String,
    val color: String,
    val actionType: String,
    val target: String,
)

@Immutable
data class SceneProfile(
    val id: String,
    val name: String,
    val icon: String,
    val buttons: List<CustomButton>,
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
    val activeProfileId: String = "",
    val autoSwitchProfiles: Boolean = true,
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
data class ConsoleSnapshot(
    val serverName: String = "",
    val profiles: List<SceneProfile> = emptyList(),
    val activeProfileId: String = "",
    val autoSwitchProfiles: Boolean = true,
    val volume: VolumeState = VolumeState(),
    val media: MediaState = MediaState(),
    val hud: HudStats = HudStats(),
    val voice: VoiceSummary = VoiceSummary(),
    val androidUpdate: AndroidUpdateManifest? = null,
)

object ProtocolParsers {
    fun parseProfiles(arr: JSONArray?): List<SceneProfile> {
        if (arr == null) return emptyList()
        val list = mutableListOf<SceneProfile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val btnsArr = obj.optJSONArray("buttons")
            val btns = mutableListOf<CustomButton>()
            if (btnsArr != null) {
                for (j in 0 until btnsArr.length()) {
                    val b = btnsArr.optJSONObject(j) ?: continue
                    btns.add(
                        CustomButton(
                            id = b.optString("id"),
                            label = b.optString("label"),
                            subtitle = b.optString("subtitle"),
                            icon = b.optString("icon", "zap"),
                            color = b.optString("color", "neutral"),
                            actionType = b.optString("actionType", "hotkey"),
                            target = b.optString("target"),
                        ),
                    )
                }
            }
            list.add(
                SceneProfile(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    icon = obj.optString("icon", "sparkles"),
                    buttons = btns,
                ),
            )
        }
        return list
    }

    fun parseVolume(obj: JSONObject?): VolumeState {
        if (obj == null) return VolumeState()
        val arr = obj.optJSONArray("sessions")
        val sessions = mutableListOf<AppAudioSession>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                sessions.add(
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
        return VolumeState(
            master = obj.optDouble("master", 0.5).toFloat(),
            muted = obj.optBoolean("muted", false),
            sessions = sessions,
        )
    }

    fun parseMedia(obj: JSONObject?): MediaState {
        if (obj == null) return MediaState()
        val arr = obj.optJSONArray("sources")
        val sources = mutableListOf<MediaSource>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                sources.add(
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
            activeProfileId = obj.optString("activeProfileId"),
            autoSwitchProfiles = obj.optBoolean("autoSwitchProfiles", true),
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
        val list = mutableListOf<SwitchableWindow>()
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            val hwnd = w.optLong("hwnd", 0L)
            if (hwnd == 0L) continue
            list.add(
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
        return list
    }

    fun parseSnapshot(obj: JSONObject): ConsoleSnapshot {
        return ConsoleSnapshot(
            serverName = obj.optString("serverName"),
            profiles = parseProfiles(obj.optJSONArray("profiles")),
            activeProfileId = obj.optString("activeProfileId"),
            autoSwitchProfiles = obj.optBoolean("autoSwitchProfiles", true),
            volume = parseVolume(obj.optJSONObject("volume")),
            media = parseMedia(obj.optJSONObject("media")),
            hud = parseHud(obj.optJSONObject("hud")),
            voice = parseVoice(obj.optJSONObject("voice")),
            androidUpdate = AndroidUpdateManifest.parseOrNull(obj.optJSONObject("androidUpdate")),
        )
    }
}

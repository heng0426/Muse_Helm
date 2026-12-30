package com.musehelm.app.data

import android.content.Context
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.SavedServerProfile
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.network.EndpointResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Pure, strictly serverId-isolated state transitions for multi-PC saved profiles.
 * Prevents LAN IPs, Tailscale IPs, remote URLs, or auth-expired flags from bleeding across PCs.
 */
object ServerProfileStoreLogic {
    private const val LEGACY_PREFIX = "legacy-"

    fun isLegacyId(serverId: String): Boolean = serverId.startsWith(LEGACY_PREFIX)

    fun makeLegacyId(host: String, port: Int): String =
        "$LEGACY_PREFIX${host.trim().lowercase()}:$port"

    fun sanitizeLanHosts(candidates: Collection<String>): List<String> =
        candidates
            .map { it.trim() }
            .filter { EndpointResolver.isLanHost(it) }
            .distinct()
            .take(6)

    fun upsert(
        current: List<SavedServerProfile>,
        incoming: SavedServerProfile,
    ): List<SavedServerProfile> {
        val cleanId = incoming.serverId.trim()
        if (cleanId.isBlank()) return current

        val existing = current.firstOrNull { it.serverId == cleanId }
        val cleanLan = sanitizeLanHosts(incoming.lanHosts).ifEmpty {
            existing?.lanHosts.orEmpty()
        }
        val cleanRemote = EndpointResolver.normalizeRemoteUrl(incoming.remoteUrl, defaultPort = incoming.port)
        val merged = incoming.copy(
            serverId = cleanId,
            serverName = incoming.serverName.trim().ifBlank { existing?.serverName ?: "Windows PC" },
            token = incoming.token.trim(),
            port = incoming.port.coerceIn(1, 65535),
            lanHosts = cleanLan,
            tailscaleIp = incoming.tailscaleIp.trim(),
            remoteUrl = cleanRemote,
            lastConnectedAt = if (incoming.lastConnectedAt > 0L) {
                incoming.lastConnectedAt
            } else {
                existing?.lastConnectedAt ?: System.currentTimeMillis()
            },
        )

        val next = current.filterNot { item ->
            item.serverId == cleanId ||
                (!isLegacyId(cleanId) && isLegacyId(item.serverId) && item.port == merged.port &&
                    (item.lanHosts.any { it in merged.lanHosts } ||
                        (item.remoteUrl.isNotBlank() && item.remoteUrl.equals(merged.remoteUrl, ignoreCase = true))))
        } + merged

        return next.sortedByDescending { it.lastConnectedAt }
    }

    fun applyNetworkHint(
        current: List<SavedServerProfile>,
        activeServerId: String,
        observedServerId: String,
        observedServerName: String,
        observedLanIps: List<String>,
        observedTailscaleIp: String?,
        observedRemoteUrl: String? = null,
    ): Pair<List<SavedServerProfile>, String> {
        val cleanObsId = observedServerId.trim()
        if (cleanObsId.isBlank()) return current to activeServerId

        val exactMatch = current.firstOrNull { it.serverId == cleanObsId }
        val legacyUpgradeTarget = if (exactMatch == null && isLegacyId(activeServerId)) {
            current.firstOrNull { it.serverId == activeServerId }
        } else {
            null
        }
        val target = exactMatch ?: legacyUpgradeTarget ?: return current to activeServerId

        val cleanLan = sanitizeLanHosts(observedLanIps)
        val nextLan = if (cleanLan.isNotEmpty()) cleanLan else target.lanHosts
        val nextTs = observedTailscaleIp?.trim().orEmpty()
        val nextRemote = if (observedRemoteUrl != null) {
            val normalized = EndpointResolver.normalizeRemoteUrl(observedRemoteUrl, defaultPort = target.port)
            if (normalized.isNotBlank()) normalized else target.remoteUrl
        } else {
            target.remoteUrl
        }
        val updated = target.copy(
            serverId = cleanObsId,
            serverName = observedServerName.trim().ifBlank { target.serverName },
            lanHosts = nextLan,
            tailscaleIp = nextTs,
            remoteUrl = nextRemote,
        )

        val nextList = current
            .filterNot { it.serverId == target.serverId || it.serverId == cleanObsId }
            .plus(updated)
            .sortedByDescending { it.lastConnectedAt }
        val nextActive = if (activeServerId == target.serverId) cleanObsId else activeServerId
        return nextList to nextActive
    }

    fun mergeDiscoveredHosts(
        current: List<SavedServerProfile>,
        discovered: List<DiscoveredHost>,
    ): List<SavedServerProfile> {
        if (current.isEmpty() || discovered.isEmpty()) return current
        val byId = discovered.filter { it.serverId.isNotBlank() }.associateBy { it.serverId }
        if (byId.isEmpty()) return current

        var changed = false
        val updated = current.map { profile ->
            val found = byId[profile.serverId] ?: return@map profile
            val discoveredLan = sanitizeLanHosts(
                buildList {
                    if (!found.viaUsb) add(found.host)
                    addAll(found.lanIps)
                },
            )
            val nextLan = if (discoveredLan.isNotEmpty()) discoveredLan else profile.lanHosts
            val nextTs = found.tailscaleIp?.trim()?.ifBlank { null } ?: profile.tailscaleIp
            val nextRemote = EndpointResolver.normalizeRemoteUrl(found.remoteUrl, defaultPort = found.port)
                .ifBlank { profile.remoteUrl }
            val nextName = found.name.replace(" (USB 极速隧道)", "").trim().ifBlank { profile.serverName }
            val next = profile.copy(
                serverName = nextName,
                port = found.port.coerceIn(1, 65535),
                lanHosts = nextLan,
                tailscaleIp = nextTs,
                remoteUrl = nextRemote,
            )
            if (next != profile) changed = true
            next
        }
        return if (changed) updated else current
    }

    fun markAuthExpired(
        current: List<SavedServerProfile>,
        targetServerId: String,
    ): List<SavedServerProfile> {
        val cleanId = targetServerId.trim()
        if (cleanId.isBlank()) return current
        return current.map { profile ->
            if (profile.serverId == cleanId) {
                profile.copy(token = "", authExpired = true)
            } else {
                profile
            }
        }
    }

    fun updateRemoteUrl(
        current: List<SavedServerProfile>,
        targetServerId: String,
        cleanRemoteUrl: String,
    ): List<SavedServerProfile> {
        val cleanId = targetServerId.trim()
        if (cleanId.isBlank()) return current
        return current.map { profile ->
            if (profile.serverId == cleanId) {
                profile.copy(remoteUrl = cleanRemoteUrl.trim())
            } else {
                profile
            }
        }
    }

    fun remove(
        current: List<SavedServerProfile>,
        activeServerId: String,
        targetServerId: String,
    ): Pair<List<SavedServerProfile>, String> {
        val remaining = current.filterNot { it.serverId == targetServerId }
        val nextActive = if (activeServerId == targetServerId) {
            remaining.firstOrNull()?.serverId.orEmpty()
        } else {
            activeServerId
        }
        return remaining to nextActive
    }
}

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("muse_helm_prefs", Context.MODE_PRIVATE)
    private val serversLock = Any()

    private val _savedServersFlow = MutableStateFlow(loadSavedServersLocked())
    val savedServersFlow: StateFlow<List<SavedServerProfile>> = _savedServersFlow.asStateFlow()

    private val _activeServerIdFlow = MutableStateFlow(loadActiveServerIdLocked(_savedServersFlow.value))
    val activeServerIdFlow: StateFlow<String> = _activeServerIdFlow.asStateFlow()

    private fun loadSavedServersLocked(): List<SavedServerProfile> =
        SavedServerProfile.listFromJson(prefs.getString(KEY_SAVED_SERVERS, null))
            .sortedByDescending { it.lastConnectedAt }

    private fun loadActiveServerIdLocked(servers: List<SavedServerProfile>): String {
        val stored = prefs.getString(KEY_ACTIVE_SERVER_ID, "")?.trim().orEmpty()
        return when {
            stored.isNotBlank() && servers.any { it.serverId == stored } -> stored
            else -> servers.firstOrNull()?.serverId.orEmpty()
        }
    }

    private fun commitServersLocked(list: List<SavedServerProfile>, activeId: String) {
        val resolvedActive = if (activeId.isNotBlank() && list.any { it.serverId == activeId }) {
            activeId
        } else {
            list.firstOrNull()?.serverId.orEmpty()
        }
        prefs.edit()
            .putString(KEY_SAVED_SERVERS, SavedServerProfile.listToJson(list))
            .putString(KEY_ACTIVE_SERVER_ID, resolvedActive)
            .apply()
        _savedServersFlow.value = list
        _activeServerIdFlow.value = resolvedActive
    }

    val clientKey: String
        get() {
            val existing = prefs.getString("client_key", null)
            if (!existing.isNullOrBlank()) return existing
            val created = "and-${UUID.randomUUID()}"
            prefs.edit().putString("client_key", created).apply()
            return created
        }

    val savedServers: List<SavedServerProfile>
        get() = _savedServersFlow.value

    val activeServerId: String
        get() = _activeServerIdFlow.value

    val activeServer: SavedServerProfile?
        get() {
            val list = _savedServersFlow.value
            val id = _activeServerIdFlow.value
            return list.firstOrNull { it.serverId == id } ?: list.firstOrNull()
        }

    fun findServerById(serverId: String): SavedServerProfile? {
        val clean = serverId.trim()
        if (clean.isBlank()) return null
        return _savedServersFlow.value.firstOrNull { it.serverId == clean }
    }

    fun upsertServer(
        profile: SavedServerProfile,
        makeActive: Boolean = true,
    ): SavedServerProfile {
        synchronized(serversLock) {
            val nextList = ServerProfileStoreLogic.upsert(_savedServersFlow.value, profile)
            val targetId = if (makeActive) profile.serverId.trim() else _activeServerIdFlow.value
            commitServersLocked(nextList, targetId)
            return nextList.first { it.serverId == profile.serverId.trim() }
        }
    }

    fun switchActiveServer(serverId: String): SavedServerProfile? {
        synchronized(serversLock) {
            val cur = _savedServersFlow.value
            val target = cur.firstOrNull { it.serverId == serverId } ?: return null
            val touched = target.copy(lastConnectedAt = System.currentTimeMillis())
            val nextList = ServerProfileStoreLogic.upsert(cur, touched)
            commitServersLocked(nextList, touched.serverId)
            return touched
        }
    }

    fun removeServer(serverId: String): SavedServerProfile? {
        synchronized(serversLock) {
            val (nextList, nextActive) = ServerProfileStoreLogic.remove(
                _savedServersFlow.value,
                _activeServerIdFlow.value,
                serverId,
            )
            commitServersLocked(nextList, nextActive)
            return nextList.firstOrNull { it.serverId == nextActive }
        }
    }

    fun updateServerNetworkHint(
        serverId: String,
        serverName: String,
        lanIps: List<String>,
        tailscaleIp: String?,
        remoteUrl: String? = null,
    ) {
        synchronized(serversLock) {
            val (nextList, nextActive) = ServerProfileStoreLogic.applyNetworkHint(
                current = _savedServersFlow.value,
                activeServerId = _activeServerIdFlow.value,
                observedServerId = serverId,
                observedServerName = serverName,
                observedLanIps = lanIps,
                observedTailscaleIp = tailscaleIp,
                observedRemoteUrl = remoteUrl,
            )
            if (nextList != _savedServersFlow.value || nextActive != _activeServerIdFlow.value) {
                commitServersLocked(nextList, nextActive)
            }
        }
    }

    fun syncDiscoveredHosts(discovered: List<DiscoveredHost>) {
        synchronized(serversLock) {
            val cur = _savedServersFlow.value
            val next = ServerProfileStoreLogic.mergeDiscoveredHosts(cur, discovered)
            if (next != cur) {
                commitServersLocked(next, _activeServerIdFlow.value)
            }
        }
    }

    fun updateActiveRemoteUrl(cleanRemoteUrl: String) {
        synchronized(serversLock) {
            val id = _activeServerIdFlow.value
            if (id.isBlank()) return
            val nextList = ServerProfileStoreLogic.updateRemoteUrl(_savedServersFlow.value, id, cleanRemoteUrl)
            commitServersLocked(nextList, id)
        }
    }

    fun updateServerRemoteUrl(serverId: String, cleanRemoteUrl: String) {
        synchronized(serversLock) {
            val nextList = ServerProfileStoreLogic.updateRemoteUrl(_savedServersFlow.value, serverId, cleanRemoteUrl)
            commitServersLocked(nextList, _activeServerIdFlow.value)
        }
    }

    fun markServerAuthExpired(serverId: String) {
        synchronized(serversLock) {
            val targetId = serverId.trim().ifBlank { _activeServerIdFlow.value }
            if (targetId.isBlank()) return
            val nextList = ServerProfileStoreLogic.markAuthExpired(_savedServersFlow.value, targetId)
            commitServersLocked(nextList, _activeServerIdFlow.value)
        }
    }

    // Active-server convenience accessors shared by network, clipboard, files, and OTA updater
    val host: String
        get() = activeServer?.primaryLanHost.orEmpty()

    val port: Int
        get() = activeServer?.port ?: 28910

    val remoteUrl: String
        get() = activeServer?.remoteUrl.orEmpty()

    val token: String
        get() = activeServer?.takeIf { !it.authExpired }?.token.orEmpty()

    val serverName: String
        get() = activeServer?.serverName.orEmpty()

    val serverId: String
        get() = activeServer?.serverId.orEmpty()

    val serverTailscaleIp: String
        get() = activeServer?.tailscaleIp.orEmpty()

    fun allLanHosts(): List<String> = activeServer?.lanHosts.orEmpty()

    fun hasCredentials(): Boolean = activeServer?.hasValidToken == true

    var themeMode: ThemeMode
        get() = when (prefs.getString("theme_mode", "LIGHT")) {
            "DARK" -> ThemeMode.DARK
            "SYSTEM" -> ThemeMode.SYSTEM
            else -> ThemeMode.LIGHT
        }
        set(v) = prefs.edit().putString("theme_mode", v.name).apply()

    var autoEnter: Boolean
        get() = prefs.getBoolean("auto_enter", true)
        set(v) = prefs.edit().putBoolean("auto_enter", v).apply()

    var draftMode: Boolean
        get() = prefs.getBoolean("draft_mode", false)
        set(v) = prefs.edit().putBoolean("draft_mode", v).apply()

    var standbyMinutes: Int
        get() = prefs.getInt("standby_minutes", 5)
        set(v) = prefs.edit().putInt("standby_minutes", v).apply()

    var trackpadStepPx: Float
        get() = prefs.getFloat("trackpad_step_px", 34f)
        set(v) = prefs.edit().putFloat("trackpad_step_px", v.coerceIn(18f, 72f)).apply()

    var mouseSpeed: Float
        get() = prefs.getFloat("mouse_speed", 1.55f)
        set(v) = prefs.edit().putFloat("mouse_speed", v.coerceIn(0.6f, 3.2f)).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(v) = prefs.edit().putBoolean("keep_screen_on", v).apply()

    var landscapeCutoutAvoidance: Boolean
        get() = prefs.getBoolean("landscape_cutout_avoidance", true)
        set(v) = prefs.edit().putBoolean("landscape_cutout_avoidance", v).apply()

    var landscapeHideStatusBar: Boolean
        get() = prefs.getBoolean("landscape_hide_status_bar", false)
        set(v) = prefs.edit().putBoolean("landscape_hide_status_bar", v).apply()

    var clipboardSyncEnabled: Boolean
        get() = prefs.getBoolean("clipboard_sync_enabled", true)
        set(v) = prefs.edit().putBoolean("clipboard_sync_enabled", v).apply()

    var clipboardAutoReceive: Boolean
        get() = prefs.getBoolean("clipboard_auto_receive", true)
        set(v) = prefs.edit().putBoolean("clipboard_auto_receive", v).apply()

    var clipboardAutoPushForeground: Boolean
        get() = prefs.getBoolean("clipboard_auto_push_fg", true)
        set(v) = prefs.edit().putBoolean("clipboard_auto_push_fg", v).apply()

    var clipboardSyncImages: Boolean
        get() = prefs.getBoolean("clipboard_sync_images", true)
        set(v) = prefs.edit().putBoolean("clipboard_sync_images", v).apply()

    var floatingBallEdgeRight: Boolean
        get() = prefs.getBoolean("floating_ball_edge_right", true)
        set(v) = prefs.edit().putBoolean("floating_ball_edge_right", v).apply()

    var floatingBallYFraction: Float
        get() = prefs.getFloat("floating_ball_y_fraction", 0.42f).coerceIn(0.05f, 0.92f)
        set(v) = prefs.edit().putFloat("floating_ball_y_fraction", v.coerceIn(0.05f, 0.92f)).apply()

    var floatingClipboardAutoCapture: Boolean
        get() = prefs.getBoolean("floating_clipboard_auto_capture", false)
        set(v) = prefs.edit().putBoolean("floating_clipboard_auto_capture", v).apply()

    var floatingBallHaptics: Boolean
        get() = prefs.getBoolean("floating_ball_haptics", true)
        set(v) = prefs.edit().putBoolean("floating_ball_haptics", v).apply()

    var floatingBallRipple: Boolean
        get() = prefs.getBoolean("floating_ball_ripple", true)
        set(v) = prefs.edit().putBoolean("floating_ball_ripple", v).apply()

    var floatingBallCapsule: Boolean
        get() = prefs.getBoolean("floating_ball_capsule", true)
        set(v) = prefs.edit().putBoolean("floating_ball_capsule", v).apply()

    var keepAliveAutoStartConfirmed: Boolean
        get() = prefs.getBoolean("keep_alive_autostart_confirmed", false)
        set(v) = prefs.edit().putBoolean("keep_alive_autostart_confirmed", v).apply()

    var keepAliveGuideDismissed: Boolean
        get() = prefs.getBoolean("keep_alive_guide_dismissed", false)
        set(v) = prefs.edit().putBoolean("keep_alive_guide_dismissed", v).apply()

    val pendingInstallVersionCode: Long
        get() = prefs.getLong("pending_install_version_code", -1L)

    /** Synchronous commit so self-update process termination never loses install handoff state. */
    fun setPendingInstallVersionCodeSync(versionCode: Long) {
        prefs.edit().putLong("pending_install_version_code", versionCode).commit()
    }

    fun clearPendingInstallVersionCodeSync() {
        prefs.edit().remove("pending_install_version_code").commit()
    }

    var skippedUpdateVersionCode: Long
        get() = prefs.getLong("skipped_update_version_code", -1L)
        set(v) = prefs.edit().putLong("skipped_update_version_code", v).apply()

    fun clearSkippedUpdateVersionCode() {
        prefs.edit().remove("skipped_update_version_code").apply()
    }

    var autoCheckCloudUpdate: Boolean
        get() = prefs.getBoolean("auto_check_cloud_update", true)
        set(v) = prefs.edit().putBoolean("auto_check_cloud_update", v).apply()

    var lastCloudUpdateCheckAt: Long
        get() = prefs.getLong("last_cloud_update_check_at", 0L)
        set(v) = prefs.edit().putLong("last_cloud_update_check_at", v).apply()

    companion object {
        private const val KEY_SAVED_SERVERS = "saved_servers_v2"
        private const val KEY_ACTIVE_SERVER_ID = "active_server_id"
    }
}

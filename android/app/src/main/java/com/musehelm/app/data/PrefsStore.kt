package com.musehelm.app.data

import android.content.Context
import com.musehelm.app.model.ThemeMode
import java.util.UUID

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("muse_helm_prefs", Context.MODE_PRIVATE)

    val clientKey: String
        get() {
            val existing = prefs.getString("client_key", null)
            if (!existing.isNullOrBlank()) return existing
            val created = "and-${UUID.randomUUID()}"
            prefs.edit().putString("client_key", created).apply()
            return created
        }

    var host: String
        get() = prefs.getString("host", "") ?: ""
        set(v) = prefs.edit().putString("host", v.trim()).apply()

    var port: Int
        get() = prefs.getInt("port", 28910)
        set(v) = prefs.edit().putInt("port", v).apply()

    var remoteUrl: String
        get() = prefs.getString("remote_url", "") ?: ""
        set(v) = prefs.edit().putString("remote_url", v.trim()).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    var serverName: String
        get() = prefs.getString("server_name", "") ?: ""
        set(v) = prefs.edit().putString("server_name", v).apply()

    var serverId: String
        get() = prefs.getString("server_id", "") ?: ""
        set(v) = prefs.edit().putString("server_id", v.trim()).apply()

    var serverTailscaleIp: String
        get() = prefs.getString("server_tailscale_ip", "") ?: ""
        set(v) = prefs.edit().putString("server_tailscale_ip", v.trim()).apply()

    var lanHosts: List<String>
        get() {
            val raw = prefs.getString("lan_hosts", "") ?: ""
            return raw.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
        }
        set(v) {
            val clean = v.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            prefs.edit().putString("lan_hosts", clean.joinToString(",")).apply()
        }

    fun recordLanHosts(candidates: Collection<String>) {
        val valid = candidates
            .map { it.trim() }
            .filter { com.musehelm.app.network.EndpointResolver.isLanHost(it) }
            .distinct()
        if (valid.isEmpty()) return
        val merged = (valid + lanHosts).distinct().take(8)
        lanHosts = merged
        if (!com.musehelm.app.network.EndpointResolver.isLanHost(host)) {
            host = valid.first()
        }
    }

    fun allLanHosts(): List<String> {
        return (listOf(host) + lanHosts)
            .map { it.trim() }
            .filter { com.musehelm.app.network.EndpointResolver.isLanHost(it) }
            .distinct()
    }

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

    var keepAliveAutoStartConfirmed: Boolean
        get() = prefs.getBoolean("keep_alive_autostart_confirmed", false)
        set(v) = prefs.edit().putBoolean("keep_alive_autostart_confirmed", v).apply()

    var keepAliveGuideDismissed: Boolean
        get() = prefs.getBoolean("keep_alive_guide_dismissed", false)
        set(v) = prefs.edit().putBoolean("keep_alive_guide_dismissed", v).apply()

    fun hasCredentials(): Boolean = token.isNotBlank()

    fun clearToken() {
        prefs.edit().remove("token").apply()
    }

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
}

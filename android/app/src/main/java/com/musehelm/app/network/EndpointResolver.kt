package com.musehelm.app.network

import com.musehelm.app.model.TransportMode
import java.net.URI

data class ServerEndpoint(
    val httpBaseUrl: String,
    val wsBaseUrl: String,
    val transport: TransportMode,
    val label: String,
) {
    fun httpUrl(path: String): String {
        val clean = if (path.startsWith("/")) path else "/$path"
        return "$httpBaseUrl$clean"
    }

    fun wsUrl(path: String): String {
        val clean = if (path.startsWith("/")) path else "/$path"
        return "$wsBaseUrl$clean"
    }
}

object EndpointResolver {
    fun isLoopbackHost(host: String): Boolean {
        val clean = host.trim().trim('[', ']').lowercase()
        return clean == "127.0.0.1" || clean == "localhost" || clean == "::1"
    }

    fun isLanHost(raw: String): Boolean {
        val clean = raw.trim().trimEnd('/')
        if (clean.isBlank() || clean.contains("://")) return false
        if (isLoopbackHost(clean) || isTailscaleHost(clean)) return false
        return isIpLiteral(clean)
    }

    fun transportRank(mode: TransportMode): Int = when (mode) {
        TransportMode.USB -> 0
        TransportMode.LAN -> 1
        TransportMode.TAILSCALE -> 2
        TransportMode.REMOTE_WSS -> 3
        TransportMode.DISCONNECTED -> 99
    }

    fun transportDisplayName(mode: TransportMode): String = when (mode) {
        TransportMode.USB -> "USB 直连"
        TransportMode.LAN -> "局域网 Wi-Fi"
        TransportMode.TAILSCALE -> "Tailscale"
        TransportMode.REMOTE_WSS -> "远程反代"
        TransportMode.DISCONNECTED -> "未连接"
    }

    fun isTailscaleHost(host: String): Boolean {
        val clean = host.trim().trim('[', ']').lowercase()
        if (clean.isEmpty()) return false
        if (clean.endsWith(".ts.net")) return true
        val parts = clean.split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        // Tailscale uses CGNAT range 100.64.0.0/10 (100.64.0.0 - 100.127.255.255)
        return nums[0] == 100 && nums[1] in 64..127
    }

    private fun isIpLiteral(host: String): Boolean {
        val clean = host.trim().trim('[', ']')
        if (clean.isEmpty()) return false
        if (clean.contains(':')) {
            return clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }
        }
        val parts = clean.split('.')
        return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    fun normalizeRemoteUrl(raw: String, defaultPort: Int = 28910): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        if (trimmed.any { it.isWhitespace() } || trimmed.contains('?') || trimmed.contains('#')) {
            return ""
        }

        val safePort = defaultPort.coerceIn(1, 65535)
        val hasScheme = trimmed.contains("://")
        val explicitScheme = if (hasScheme) {
            val s = trimmed.substringBefore("://").lowercase()
            if (s != "http" && s != "https") return ""
            s
        } else {
            null
        }

        // Bare IPv6 address without brackets (e.g., fd7a:115c:a1e0::1)
        if (!hasScheme && !trimmed.startsWith("[") && trimmed.count { it == ':' } > 1 && isIpLiteral(trimmed)) {
            return "http://[$trimmed]:$safePort"
        }

        val parseCandidate = if (hasScheme) trimmed else "http://$trimmed"
        val uri = runCatching { URI(parseCandidate) }.getOrNull() ?: return ""
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return ""
        val isLocalOrDirect = isTailscaleHost(host) || isIpLiteral(host) || host.equals("localhost", ignoreCase = true)
        if (!isLocalOrDirect && !host.contains('.')) {
            return ""
        }

        val scheme = explicitScheme ?: if (isLocalOrDirect) "http" else "https"
        val effectivePort = when {
            uri.port > 0 -> uri.port
            scheme == "http" && isLocalOrDirect -> safePort
            else -> -1
        }
        val portPart = when {
            effectivePort <= 0 -> ""
            scheme == "https" && effectivePort == 443 -> ""
            scheme == "http" && effectivePort == 80 -> ""
            else -> ":$effectivePort"
        }
        val pathPart = uri.rawPath?.trimEnd('/').orEmpty()
        return "$scheme://$host$portPart$pathPart"
    }

    fun resolveHostEndpoint(host: String, port: Int): ServerEndpoint? {
        val trimmed = host.trim().trimEnd('/')
        if (trimmed.isBlank()) return null

        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            val normalized = normalizeRemoteUrl(trimmed, defaultPort = port)
            if (normalized.isBlank()) return null
            return fromBaseUrl(normalized, forceRemote = normalized.startsWith("https://"))
        }

        val cleanPort = port.coerceIn(1, 65535)
        val formattedHost = if (trimmed.contains(':') && !trimmed.startsWith("[")) "[$trimmed]" else trimmed
        val httpBase = "http://$formattedHost:$cleanPort"
        val wsBase = "ws://$formattedHost:$cleanPort"
        val transport = when {
            trimmed == "127.0.0.1" || trimmed.equals("localhost", ignoreCase = true) -> TransportMode.USB
            isTailscaleHost(trimmed) -> TransportMode.TAILSCALE
            else -> TransportMode.LAN
        }
        val label = when (transport) {
            TransportMode.USB -> "USB 隧道"
            TransportMode.TAILSCALE -> "Tailscale ($trimmed)"
            else -> "$trimmed:$cleanPort"
        }
        return ServerEndpoint(
            httpBaseUrl = httpBase,
            wsBaseUrl = wsBase,
            transport = transport,
            label = label,
        )
    }

    fun resolveRemoteEndpoint(remoteUrl: String, defaultPort: Int = 28910): ServerEndpoint? {
        val normalized = normalizeRemoteUrl(remoteUrl, defaultPort = defaultPort)
        if (normalized.isBlank()) return null
        return fromBaseUrl(normalized, forceRemote = true)
    }

    private fun fromBaseUrl(normalizedHttpUrl: String, forceRemote: Boolean): ServerEndpoint {
        val isHttps = normalizedHttpUrl.startsWith("https://", ignoreCase = true)
        val wsBase = if (isHttps) {
            "wss://" + normalizedHttpUrl.substring(8)
        } else {
            "ws://" + normalizedHttpUrl.substring(7)
        }
        val uri = runCatching { URI(normalizedHttpUrl) }.getOrNull()
        val hostLabel = uri?.host?.ifBlank { normalizedHttpUrl } ?: normalizedHttpUrl
        val transport = when {
            hostLabel == "127.0.0.1" || hostLabel.equals("localhost", ignoreCase = true) -> TransportMode.USB
            isTailscaleHost(hostLabel) -> TransportMode.TAILSCALE
            forceRemote || isHttps -> TransportMode.REMOTE_WSS
            else -> TransportMode.LAN
        }
        val displayLabel = if (transport == TransportMode.TAILSCALE) "Tailscale ($hostLabel)" else hostLabel
        return ServerEndpoint(
            httpBaseUrl = normalizedHttpUrl,
            wsBaseUrl = wsBase,
            transport = transport,
            label = displayLabel,
        )
    }

    /**
     * Distinguishes "target PC revoked this phone's token" from "reconnect accidentally hit
     * a different Muse Helm PC (e.g. another computer on LAN/Tailscale)".
     * Only treats 401 as real auth expiry when the remote serverId matches (or cannot disprove)
     * the expected target PC.
     */
    fun shouldTreatUnauthorizedAsExpired(
        expectedServerId: String,
        remoteServerId: String,
    ): Boolean {
        val exp = expectedServerId.trim()
        val rem = remoteServerId.trim()
        if (exp.isNotBlank() && !exp.startsWith("legacy-") && rem.isNotBlank() && exp != rem) {
            return false
        }
        return true
    }

    /**
     * Build ordered connection plan strictly respecting:
     *   USB (127.0.0.1:port) > Wi-Fi LAN > Tailscale > Remote WSS.
     * On pure cellular (`preferRemote = true`), unreachable LAN IPs are skipped.
     */
    fun buildPlan(
        host: String = "",
        port: Int,
        remoteUrl: String = "",
        lanHosts: List<String> = emptyList(),
        tailscaleIp: String = "",
        includeUsb: Boolean = true,
        preferRemote: Boolean = false,
    ): List<ServerEndpoint> {
        val cleanPort = port.coerceIn(1, 65535)
        val usb = mutableListOf<ServerEndpoint>()
        val lan = mutableListOf<ServerEndpoint>()
        val tailscale = mutableListOf<ServerEndpoint>()
        val remote = mutableListOf<ServerEndpoint>()
        val seen = mutableSetOf<String>()

        fun addEndpoint(ep: ServerEndpoint?) {
            if (ep == null) return
            val key = ep.httpBaseUrl.lowercase()
            if (!seen.add(key)) return
            when (ep.transport) {
                TransportMode.USB -> usb.add(ep)
                TransportMode.LAN -> lan.add(ep)
                TransportMode.TAILSCALE -> tailscale.add(ep)
                TransportMode.REMOTE_WSS -> remote.add(ep)
                TransportMode.DISCONNECTED -> Unit
            }
        }

        if (includeUsb) {
            addEndpoint(resolveHostEndpoint("127.0.0.1", cleanPort))
        }
        // Keep primary host and remembered LAN candidates in tier-2 order
        lanHosts.forEach { h ->
            val trimmed = h.trim()
            if (trimmed.isNotBlank()) addEndpoint(resolveHostEndpoint(trimmed, cleanPort))
        }
        if (host.isNotBlank()) {
            addEndpoint(resolveHostEndpoint(host, cleanPort))
        }
        if (remoteUrl.isNotBlank()) {
            addEndpoint(resolveRemoteEndpoint(remoteUrl, defaultPort = cleanPort))
        }
        if (tailscaleIp.isNotBlank()) {
            addEndpoint(resolveHostEndpoint(tailscaleIp.trim(), cleanPort))
        }

        return if (preferRemote) {
            usb + tailscale + remote
        } else {
            usb + lan + tailscale + remote
        }
    }
}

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
     * Build ordered connection plan.
     * - On Wi-Fi / unknown networks (`preferRemote = false`): USB/LAN first, then Tailscale / Remote fallback.
     * - On pure cellular (`preferRemote = true`): USB (if configured) first, then Tailscale / Remote, LAN last.
     */
    fun buildPlan(
        host: String,
        port: Int,
        remoteUrl: String,
        preferRemote: Boolean = false,
    ): List<ServerEndpoint> {
        val list = mutableListOf<ServerEndpoint>()
        resolveHostEndpoint(host, port)?.let { list.add(it) }
        resolveRemoteEndpoint(remoteUrl, defaultPort = port)?.let { remote ->
            if (list.none { it.httpBaseUrl.equals(remote.httpBaseUrl, ignoreCase = true) }) {
                list.add(remote)
            }
        }
        if (preferRemote && list.size > 1) {
            val usb = list.filter { it.transport == TransportMode.USB }
            val remote = list.filter { it.transport == TransportMode.TAILSCALE || it.transport == TransportMode.REMOTE_WSS }
            val lan = list.filter { it.transport == TransportMode.LAN }
            if (remote.isNotEmpty()) {
                return usb + remote + lan
            }
        }
        return list
    }
}

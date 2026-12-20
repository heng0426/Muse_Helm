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
    fun normalizeRemoteUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return ""
        val scheme = uri.scheme?.lowercase() ?: return ""
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return ""
        val portPart = when {
            uri.port <= 0 -> ""
            scheme == "https" && uri.port == 443 -> ""
            scheme == "http" && uri.port == 80 -> ""
            else -> ":${uri.port}"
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
            val normalized = normalizeRemoteUrl(trimmed)
            if (normalized.isBlank()) return null
            return fromBaseUrl(normalized, forceRemote = normalized.startsWith("https://"))
        }

        val cleanPort = port.coerceIn(1, 65535)
        val httpBase = "http://$trimmed:$cleanPort"
        val wsBase = "ws://$trimmed:$cleanPort"
        val transport = if (trimmed == "127.0.0.1" || trimmed.equals("localhost", ignoreCase = true)) {
            TransportMode.USB
        } else {
            TransportMode.LAN
        }
        val label = if (transport == TransportMode.USB) "USB 隧道" else "$trimmed:$cleanPort"
        return ServerEndpoint(
            httpBaseUrl = httpBase,
            wsBaseUrl = wsBase,
            transport = transport,
            label = label,
        )
    }

    fun resolveRemoteEndpoint(remoteUrl: String): ServerEndpoint? {
        val normalized = normalizeRemoteUrl(remoteUrl)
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
            forceRemote || isHttps -> TransportMode.REMOTE_WSS
            hostLabel == "127.0.0.1" || hostLabel.equals("localhost", ignoreCase = true) -> TransportMode.USB
            else -> TransportMode.LAN
        }
        return ServerEndpoint(
            httpBaseUrl = normalizedHttpUrl,
            wsBaseUrl = wsBase,
            transport = transport,
            label = hostLabel,
        )
    }

    /**
     * Build ordered connection plan: USB/LAN primary endpoint first, then optional remote CF Tunnel WSS endpoint.
     */
    fun buildPlan(host: String, port: Int, remoteUrl: String): List<ServerEndpoint> {
        val list = mutableListOf<ServerEndpoint>()
        resolveHostEndpoint(host, port)?.let { list.add(it) }
        resolveRemoteEndpoint(remoteUrl)?.let { remote ->
            if (list.none { it.httpBaseUrl.equals(remote.httpBaseUrl, ignoreCase = true) }) {
                list.add(remote)
            }
        }
        return list
    }
}

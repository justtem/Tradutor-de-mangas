package com.mangalivetranslator.app.security

import java.net.URI

/**
 * Validações de fronteira de rede (HTTPS obrigatório, bloqueio anti-SSRF contra hosts locais/privados)
 * e sanitização de mensagens de erro para garantir zero vazamento de chaves de API.
 */
object UrlSafety {
    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val HEX_COLOR_REGEX = Regex("""^#[0-9A-Fa-f]{6}$""")
    private val UUID_REGEX = Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")

    fun isSafeHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return false

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }

        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false

        val host = uri.host?.lowercase()?.trim() ?: return false
        if (host.isEmpty()) return false

        return !isPrivateOrLocalHost(host)
    }

    fun isPrivateOrLocalHost(host: String): Boolean {
        val lower = host.lowercase().trim()
        if (lower == "localhost" ||
            lower.endsWith(".localhost") ||
            lower.endsWith(".local") ||
            lower == "::1" ||
            lower == "[::1]" ||
            lower.startsWith("fe80:") ||
            lower.startsWith("[fe80:") ||
            lower.startsWith("fc") ||
            lower.startsWith("fd")
        ) {
            return true
        }

        val match = IPV4_REGEX.matchEntire(lower) ?: return false
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return true

        val (a, b) = octets
        return a == 0 ||
            a == 10 ||
            a == 127 ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 100 && b in 64..127)
    }

    fun isValidUuid(value: String): Boolean = UUID_REGEX.matches(value.trim())

    fun isValidHexColor(value: String): Boolean = HEX_COLOR_REGEX.matches(value.trim())

    fun sanitizeErrorMessage(raw: String, secretsToRedact: List<String>, maxLength: Int = 180): String {
        var result = raw
        for (secret in secretsToRedact) {
            val trimmed = secret.trim()
            if (trimmed.length >= 6) {
                result = result.replace(trimmed, "[REDACTED]")
            }
        }
        return result.replace(Regex("""\s+"""), " ").trim().take(maxLength)
    }
}

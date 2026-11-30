package com.mangalivetranslator.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlSafetyTest {

    @Test
    fun blocksPrivateLocalAndCleartextUrls() {
        assertFalse(UrlSafety.isSafeHttpsUrl("http://api.mangadex.org/manga"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://localhost:8080/v1"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://127.0.0.1/test"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://192.168.1.10/api"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://10.0.0.5/api"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(UrlSafety.isSafeHttpsUrl("https://user:pass@openrouter.ai/api/v1/chat/completions"))
    }

    @Test
    fun allowsPublicHttpsEndpoints() {
        assertTrue(UrlSafety.isSafeHttpsUrl("https://api.mangadex.org/manga"))
        assertTrue(UrlSafety.isSafeHttpsUrl("https://openrouter.ai/api/v1/chat/completions"))
        assertTrue(UrlSafety.isSafeHttpsUrl("https://api.groq.com/openai/v1/chat/completions"))
    }

    @Test
    fun redactsApiKeyFromErrorMessages() {
        val secret = "AIzaSySuperSecretKey123456"
        val raw = "Quota exceeded for key $secret on project\n  details"
        val clean = UrlSafety.sanitizeErrorMessage(raw, listOf(secret))
        assertFalse(clean.contains(secret))
        assertTrue(clean.contains("[REDACTED]"))
        assertEquals("Quota exceeded for key [REDACTED] on project details", clean)
    }

    @Test
    fun validatesUuids() {
        assertTrue(UrlSafety.isValidUuid("a1c7c817-4e59-43b7-9365-09675a149a6f"))
        assertFalse(UrlSafety.isValidUuid("../etc/passwd"))
    }
}

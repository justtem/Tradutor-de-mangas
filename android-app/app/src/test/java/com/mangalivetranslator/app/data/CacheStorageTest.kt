package com.mangalivetranslator.app.data

import com.mangalivetranslator.app.model.CacheStorageStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheStorageTest {

    @Test
    fun formatsStorageBytesReadable() {
        assertEquals("0 B", CacheStorageStats.formatBytes(0))
        assertEquals("512 B", CacheStorageStats.formatBytes(512))
        assertTrue(CacheStorageStats.formatBytes(2048).endsWith("KB"))
        assertTrue(CacheStorageStats.formatBytes(5 * 1024 * 1024).endsWith("MB"))
        assertTrue(CacheStorageStats.formatBytes(2L * 1024 * 1024 * 1024).endsWith("GB"))
    }

    @Test
    fun roundTripsOptimizedSliceMetaJson() {
        val original = OptimizedSliceMeta(
            fullWidthPx = 800,
            fullHeightPx = 9400,
            offsetsPx = listOf(0, 2150, 4300, 6500, 8600),
        )
        val encoded = MangaDexClient.encodeSliceMetaJson(original)
        val decoded = MangaDexClient.parseSliceMetaJson(encoded)

        assertNotNull(decoded)
        assertEquals(original, decoded)
        assertNull(MangaDexClient.parseSliceMetaJson("not-json"))
    }
}

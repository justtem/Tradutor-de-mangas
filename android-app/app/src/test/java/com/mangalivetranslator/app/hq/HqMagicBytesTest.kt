package com.mangalivetranslator.app.hq

import com.mangalivetranslator.app.hq.archive.HqMagicBytes
import com.mangalivetranslator.app.hq.model.HqComicFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HqMagicBytesTest {
    @Test
    fun detectsComicFormatsFromMagicBytes() {
        val rar5 = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
        val rar4 = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00, 0xCF.toByte())
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
        val txt = "hello world".toByteArray(Charsets.US_ASCII)

        assertEquals(HqComicFormat.RAR5, HqMagicBytes.detectComicFormat(rar5))
        assertEquals(HqComicFormat.RAR4, HqMagicBytes.detectComicFormat(rar4))
        assertEquals(HqComicFormat.ZIP, HqMagicBytes.detectComicFormat(zip))
        assertEquals(HqComicFormat.PDF, HqMagicBytes.detectComicFormat(pdf))
        assertNull(HqMagicBytes.detectComicFormat(txt))
    }

    @Test
    fun detectsImagesAndRejectsNonImages() {
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)
        val webp = "RIFF1234WEBP".toByteArray(Charsets.US_ASCII)
        val script = "<script>alert(1)</script>".toByteArray(Charsets.US_ASCII)

        assertEquals("jpg", HqMagicBytes.detectImageSignature(jpg)?.ext)
        assertEquals("png", HqMagicBytes.detectImageSignature(png)?.ext)
        assertNotNull(HqMagicBytes.detectImageSignature(webp))
        assertNull(HqMagicBytes.detectImageSignature(script))
    }

    @Test
    fun blocksZipSlipAndJunkArchiveEntries() {
        assertTrue(HqMagicBytes.isSafeArchiveImageEntry("001.jpg"))
        assertTrue(HqMagicBytes.isSafeArchiveImageEntry("ch01/001a.png"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("../escape.jpg"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("sub/../../escape.jpg"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("__MACOSX/001.jpg"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("Thumbs.db"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("readme.txt"))
        assertFalse(HqMagicBytes.isSafeArchiveImageEntry("CON.jpg"))
    }
}

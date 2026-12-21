package com.mangalivetranslator.app.hq.archive

import com.mangalivetranslator.app.hq.model.HqComicFormat
import java.io.File
import java.io.InputStream

data class HqImageSignature(
    val ext: String,
    val mime: String,
)

object HqMagicBytes {
    private val RAR5_MAGIC = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
    private val RAR4_MAGIC = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00)
    private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-

    private val SUPPORTED_EXT_RE = Regex("""\.(cbr|cbz|pdf)$""", RegexOption.IGNORE_CASE)
    private val IMAGE_EXT_RE = Regex("""\.(jpe?g|png|webp|gif|avif)$""", RegexOption.IGNORE_CASE)
    private val RESERVED_NAME_RE = Regex("""^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$""", RegexOption.IGNORE_CASE)

    fun isSupportedComicFileName(fileName: String): Boolean {
        if (fileName.isBlank() || fileName.startsWith(".") || fileName.contains('\u0000')) {
            return false
        }
        return SUPPORTED_EXT_RE.containsMatchIn(fileName)
    }

    fun isSafeArchiveImageEntry(entryName: String): Boolean {
        if (entryName.isBlank() || entryName.contains('\u0000')) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.endsWith("/")) return false

        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false

        for (seg in segments) {
            if (seg == ".." || seg == ".") return false
            if (seg.equals("__MACOSX", ignoreCase = true)) return false
            if (RESERVED_NAME_RE.matches(seg)) return false
        }

        val base = segments.last()
        if (base.startsWith(".") || base.startsWith("._")) return false
        if (base.equals("thumbs.db", ignoreCase = true) || base.equals("desktop.ini", ignoreCase = true)) {
            return false
        }
        return IMAGE_EXT_RE.containsMatchIn(base)
    }

    fun detectComicFormat(header: ByteArray, length: Int = header.size): HqComicFormat? {
        if (length < 4) return null
        if (startsWith(header, length, RAR5_MAGIC)) return HqComicFormat.RAR5
        if (startsWith(header, length, RAR4_MAGIC)) return HqComicFormat.RAR4
        if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()) ||
                (header[2] == 0x07.toByte() && header[3] == 0x08.toByte()))
        ) {
            return HqComicFormat.ZIP
        }
        if (startsWith(header, length, PDF_MAGIC)) return HqComicFormat.PDF
        return null
    }

    fun detectComicFormat(input: InputStream): HqComicFormat? {
        val buf = ByteArray(16)
        val read = readUpTo(input, buf)
        return detectComicFormat(buf, read)
    }

    fun detectComicFormat(file: File): HqComicFormat? =
        try {
            file.inputStream().use { detectComicFormat(it) }
        } catch (_: Exception) {
            null
        }

    fun detectImageSignature(buf: ByteArray, length: Int = buf.size): HqImageSignature? {
        if (length < 12) return null

        // JPEG: FF D8 FF
        if (buf[0] == 0xFF.toByte() && buf[1] == 0xD8.toByte() && buf[2] == 0xFF.toByte()) {
            return HqImageSignature("jpg", "image/jpeg")
        }

        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (buf[0] == 0x89.toByte() && buf[1] == 0x50.toByte() && buf[2] == 0x4E.toByte() &&
            buf[3] == 0x47.toByte() && buf[4] == 0x0D.toByte() && buf[5] == 0x0A.toByte() &&
            buf[6] == 0x1A.toByte() && buf[7] == 0x0A.toByte()
        ) {
            return HqImageSignature("png", "image/png")
        }

        // WebP: RIFF....WEBP
        if (buf[0] == 0x52.toByte() && buf[1] == 0x49.toByte() && buf[2] == 0x46.toByte() &&
            buf[3] == 0x46.toByte() && buf[8] == 0x57.toByte() && buf[9] == 0x45.toByte() &&
            buf[10] == 0x42.toByte() && buf[11] == 0x50.toByte()
        ) {
            return HqImageSignature("webp", "image/webp")
        }

        // GIF: GIF87a / GIF89a
        if (buf[0] == 0x47.toByte() && buf[1] == 0x49.toByte() && buf[2] == 0x46.toByte() &&
            buf[3] == 0x38.toByte() && (buf[4] == 0x37.toByte() || buf[4] == 0x39.toByte()) &&
            buf[5] == 0x61.toByte()
        ) {
            return HqImageSignature("gif", "image/gif")
        }

        // AVIF: ....ftypavif / ....ftypavis
        if (buf[4] == 0x66.toByte() && buf[5] == 0x74.toByte() && buf[6] == 0x79.toByte() &&
            buf[7] == 0x70.toByte() && buf[8] == 0x61.toByte() && buf[9] == 0x76.toByte() &&
            buf[10] == 0x69.toByte() && (buf[11] == 0x66.toByte() || buf[11] == 0x73.toByte())
        ) {
            return HqImageSignature("avif", "image/avif")
        }

        return null
    }

    fun detectImageSignature(file: File): HqImageSignature? =
        try {
            file.inputStream().use { stream ->
                val buf = ByteArray(16)
                val read = readUpTo(stream, buf)
                detectImageSignature(buf, read)
            }
        } catch (_: Exception) {
            null
        }

    private fun startsWith(buf: ByteArray, length: Int, prefix: ByteArray): Boolean {
        if (length < prefix.size) return false
        for (i in prefix.indices) {
            if (buf[i] != prefix[i]) return false
        }
        return true
    }

    private fun readUpTo(input: InputStream, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val n = input.read(dst, total, dst.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }
}

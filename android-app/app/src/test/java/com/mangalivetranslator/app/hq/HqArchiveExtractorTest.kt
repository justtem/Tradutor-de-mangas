package com.mangalivetranslator.app.hq

import com.mangalivetranslator.app.hq.archive.HqArchiveExtractor
import com.mangalivetranslator.app.hq.archive.HqMagicBytes
import com.mangalivetranslator.app.hq.model.HqComicFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HqArchiveExtractorTest {
    private val validJpegHeader = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
        0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
    )

    @Test
    fun syntheticZipBlocksZipSlipAndExtractsSanitizedSequentialPages() {
        val tempDir = Files.createTempDirectory("hq-zip-sec-").toFile()
        try {
            val zipFile = File(tempDir, "sample.cbz")
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                // Entrada maliciosa Zip Slip
                zos.putNextEntry(ZipEntry("../evil.jpg"))
                zos.write(validJpegHeader)
                zos.closeEntry()

                // Arquivo falso com extensão .jpg mas conteúdo texto
                zos.putNextEntry(ZipEntry("000_fake.jpg"))
                zos.write("not an image at all".toByteArray())
                zos.closeEntry()

                // Página válida
                zos.putNextEntry(ZipEntry("001.jpg"))
                zos.write(validJpegHeader)
                zos.closeEntry()
            }

            val outDir = File(tempDir, "out")
            val pages = HqArchiveExtractor.extractPagesToDirectory(zipFile, HqComicFormat.ZIP, outDir)
            assertEquals(1, pages.size)
            assertEquals("0001.jpg", pages.first().fileName)
            assertTrue(File(outDir, "0001.jpg").exists())
            assertTrue(!File(tempDir, "evil.jpg").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun extractsRealRar5Rar4AndZipComicsWhenPresentLocally() {
        val customDir = System.getenv("HQ_TEST_COMICS_DIR")
        val comicsDir = if (!customDir.isNullOrBlank()) {
            File(customDir)
        } else {
            File(File(System.getProperty("user.home"), "Downloads"), "Batman absolute")
        }
        if (!comicsDir.exists() || !comicsDir.isDirectory) return

        val samples = listOf(
            Triple(File(comicsDir, "AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr"), HqComicFormat.RAR5, "RAR5"),
            Triple(File(comicsDir, "AbsltBtm #019 (2026)(ZonaFantasma).cbr"), HqComicFormat.RAR4, "RAR4"),
            Triple(File(comicsDir, "Absolute Batman 001 (2024) 001.cbr"), HqComicFormat.ZIP, "ZIP-as-CBR"),
        )

        val tempDir = Files.createTempDirectory("hq-real-rar-").toFile()
        try {
            for ((file, expectedFormat, label) in samples) {
                if (!file.exists()) continue
                val detected = HqMagicBytes.detectComicFormat(file)
                assertEquals("Formato esperado para $label", expectedFormat, detected)

                val cover = HqArchiveExtractor.extractCoverBytes(file, expectedFormat)
                assertNotNull("Capa extraída para $label", cover)
                assertTrue(cover!!.bytes.size > 100)

                val outDir = File(tempDir, expectedFormat.id)
                val pages = HqArchiveExtractor.extractPagesToDirectory(file, expectedFormat, outDir)
                assertTrue("$label deve ter >= 10 páginas, obteve ${pages.size}", pages.size >= 10)
                assertTrue(File(outDir, pages.first().fileName).exists())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

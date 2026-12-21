package com.mangalivetranslator.app.hq.archive

import be.stef.rar.RarArchive
import com.mangalivetranslator.app.hq.model.HqComicFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.ZipFile

data class ExtractedHqPage(
    val index: Int,
    val fileName: String,
    val mime: String,
)

data class ExtractedHqCover(
    val bytes: ByteArray,
    val signature: HqImageSignature,
)

private class BoundedOutputStream(
    private val delegate: OutputStream,
    private val maxBytes: Long,
) : OutputStream() {
    var written: Long = 0L
        private set

    override fun write(b: Int) {
        if (written + 1 > maxBytes) {
            throw IOException("Entrada excede o limite seguro de tamanho descompactado.")
        }
        delegate.write(b)
        written += 1
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (written + len > maxBytes) {
            throw IOException("Entrada excede o limite seguro de tamanho descompactado.")
        }
        delegate.write(b, off, len)
        written += len
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()
}

/**
 * Extrator 100% offline para RAR4/RAR5 (via unrar5j) e ZIP/CBZ (via ZipFile).
 * - Nunca usa nomes de entrada do arquivo compactado para gravar em disco (anti Zip-Slip/Rar-Slip).
 * - Valida magic bytes de imagem em toda página extraída.
 * - Impõe limites de páginas e tamanho descompactado (anti Archive Bomb).
 */
object HqArchiveExtractor {
    const val MAX_PAGES = 1500
    const val MAX_SINGLE_PAGE_BYTES = 50L * 1024L * 1024L // 50 MB
    const val MAX_TOTAL_BYTES = 1200L * 1024L * 1024L // 1.2 GB

    fun extractPagesToDirectory(
        archiveFile: File,
        format: HqComicFormat,
        targetDir: File,
    ): List<ExtractedHqPage> = when (format) {
        HqComicFormat.ZIP -> extractZipPages(archiveFile, targetDir)
        HqComicFormat.RAR4, HqComicFormat.RAR5 -> extractRarPages(archiveFile, targetDir)
        HqComicFormat.PDF -> throw IllegalArgumentException("PDF deve ser renderizado via HqPdfHelper.")
    }

    fun extractCoverBytes(
        archiveFile: File,
        format: HqComicFormat,
    ): ExtractedHqCover? = when (format) {
        HqComicFormat.ZIP -> extractZipCover(archiveFile)
        HqComicFormat.RAR4, HqComicFormat.RAR5 -> extractRarCover(archiveFile)
        HqComicFormat.PDF -> null
    }

    private fun extractZipPages(archiveFile: File, targetDir: File): List<ExtractedHqPage> {
        targetDir.mkdirs()
        val pages = ArrayList<ExtractedHqPage>()
        var totalBytes = 0L

        ZipFile(archiveFile).use { zip ->
            val candidates = zip.entries().asSequence()
                .filter { !it.isDirectory && HqMagicBytes.isSafeArchiveImageEntry(it.name) }
                .sortedWith { a, b -> HqNaturalSort.naturalCompare(a.name, b.name) }
                .toList()

            if (candidates.size > MAX_PAGES) {
                throw IOException("Arquivo excede o limite seguro de $MAX_PAGES páginas.")
            }

            val canonicalDir = targetDir.canonicalPath
            val copyBuf = ByteArray(16 * 1024)

            for (entry in candidates) {
                if (entry.size > MAX_SINGLE_PAGE_BYTES) continue
                val tmpFile = File(targetDir, "tmp_${pages.size}.bin")
                try {
                    var written = 0L
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(tmpFile).use { fos ->
                            while (true) {
                                val read = input.read(copyBuf)
                                if (read <= 0) break
                                written += read
                                if (written > MAX_SINGLE_PAGE_BYTES) {
                                    throw IOException("Página excede limite seguro.")
                                }
                                if (totalBytes + written > MAX_TOTAL_BYTES) {
                                    throw IOException("Arquivo excede o limite seguro de tamanho descompactado.")
                                }
                                fos.write(copyBuf, 0, read)
                            }
                        }
                    }

                    if (written <= 0L) {
                        tmpFile.delete()
                        continue
                    }

                    val sig = HqMagicBytes.detectImageSignature(tmpFile)
                    if (sig == null) {
                        tmpFile.delete()
                        continue
                    }

                    val index = pages.size
                    val safeName = "%04d.%s".format(index + 1, sig.ext)
                    val finalFile = File(targetDir, safeName)
                    if (!finalFile.canonicalPath.startsWith(canonicalDir)) {
                        tmpFile.delete()
                        throw SecurityException("Caminho de destino fora do diretório de cache.")
                    }
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }

                    totalBytes += written
                    pages.add(ExtractedHqPage(index = index, fileName = safeName, mime = sig.mime))
                } catch (e: IOException) {
                    tmpFile.delete()
                    if (totalBytes > MAX_TOTAL_BYTES) throw e
                }
            }
        }
        return pages
    }

    private fun extractZipCover(archiveFile: File): ExtractedHqCover? {
        ZipFile(archiveFile).use { zip ->
            val candidates = zip.entries().asSequence()
                .filter { !it.isDirectory && HqMagicBytes.isSafeArchiveImageEntry(it.name) }
                .sortedWith { a, b -> HqNaturalSort.naturalCompare(a.name, b.name) }
                .take(5)
                .toList()

            val copyBuf = ByteArray(16 * 1024)
            for (entry in candidates) {
                if (entry.size > MAX_SINGLE_PAGE_BYTES) continue
                try {
                    val baos = ByteArrayOutputStream()
                    val bounded = BoundedOutputStream(baos, MAX_SINGLE_PAGE_BYTES)
                    zip.getInputStream(entry).use { input ->
                        while (true) {
                            val n = input.read(copyBuf)
                            if (n <= 0) break
                            bounded.write(copyBuf, 0, n)
                        }
                    }
                    val bytes = baos.toByteArray()
                    val sig = HqMagicBytes.detectImageSignature(bytes)
                    if (sig != null) {
                        return ExtractedHqCover(bytes = bytes, signature = sig)
                    }
                } catch (_: Exception) {
                    // tenta próxima entrada
                }
            }
        }
        return null
    }

    private fun extractRarPages(archiveFile: File, targetDir: File): List<ExtractedHqPage> {
        targetDir.mkdirs()
        val pages = ArrayList<ExtractedHqPage>()
        var totalBytes = 0L
        val canonicalDir = targetDir.canonicalPath

        FileChannel.open(archiveFile.toPath(), StandardOpenOption.READ).use { channel ->
            val archive = RarArchive.open(channel, null)
            val candidates = archive.entries
                .asSequence()
                .filter { !it.isDirectory && !it.isEncrypted && HqMagicBytes.isSafeArchiveImageEntry(it.name) }
                .filter { it.unpackedSize <= MAX_SINGLE_PAGE_BYTES }
                .sortedWith { a, b -> HqNaturalSort.naturalCompare(a.name, b.name) }
                .toList()

            if (candidates.size > MAX_PAGES) {
                throw IOException("Arquivo excede o limite seguro de $MAX_PAGES páginas.")
            }

            for (entry in candidates) {
                val tmpFile = File(targetDir, "tmp_${pages.size}.bin")
                try {
                    val remaining = (MAX_TOTAL_BYTES - totalBytes).coerceAtMost(MAX_SINGLE_PAGE_BYTES)
                    if (remaining <= 0L) {
                        throw IOException("Arquivo excede o limite seguro de tamanho descompactado.")
                    }
                    var written = 0L
                    FileOutputStream(tmpFile).use { fos ->
                        val bounded = BoundedOutputStream(fos, remaining)
                        archive.extract(entry, bounded)
                        written = bounded.written
                    }

                    if (written <= 0L) {
                        tmpFile.delete()
                        continue
                    }

                    val sig = HqMagicBytes.detectImageSignature(tmpFile)
                    if (sig == null) {
                        tmpFile.delete()
                        continue
                    }

                    val index = pages.size
                    val safeName = "%04d.%s".format(index + 1, sig.ext)
                    val finalFile = File(targetDir, safeName)
                    if (!finalFile.canonicalPath.startsWith(canonicalDir)) {
                        tmpFile.delete()
                        throw SecurityException("Caminho de destino fora do diretório de cache.")
                    }
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }

                    totalBytes += written
                    pages.add(ExtractedHqPage(index = index, fileName = safeName, mime = sig.mime))
                } catch (e: Exception) {
                    tmpFile.delete()
                    if (totalBytes >= MAX_TOTAL_BYTES) throw e
                }
            }
        }
        return pages
    }

    private fun extractRarCover(archiveFile: File): ExtractedHqCover? {
        FileChannel.open(archiveFile.toPath(), StandardOpenOption.READ).use { channel ->
            val archive = RarArchive.open(channel, null)
            val candidates = archive.entries
                .asSequence()
                .filter { !it.isDirectory && !it.isEncrypted && HqMagicBytes.isSafeArchiveImageEntry(it.name) }
                .filter { it.unpackedSize <= MAX_SINGLE_PAGE_BYTES }
                .sortedWith { a, b -> HqNaturalSort.naturalCompare(a.name, b.name) }
                .take(4)
                .toList()

            for (entry in candidates) {
                try {
                    val baos = ByteArrayOutputStream()
                    val bounded = BoundedOutputStream(baos, MAX_SINGLE_PAGE_BYTES)
                    archive.extract(entry, bounded)
                    val bytes = baos.toByteArray()
                    val sig = HqMagicBytes.detectImageSignature(bytes)
                    if (sig != null) {
                        return ExtractedHqCover(bytes = bytes, signature = sig)
                    }
                } catch (_: Exception) {
                    // tenta próxima entrada
                }
            }
        }
        return null
    }
}

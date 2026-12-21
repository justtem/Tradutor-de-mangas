package com.mangalivetranslator.app.hq.archive

import android.content.Context
import android.net.Uri
import com.mangalivetranslator.app.hq.model.HqComicFormat
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

data class HqComicInfoHint(
    val series: String?,
    val volume: Int?,
    val year: Int?,
    val publisher: String?,
)

/**
 * Parser leve e seguro (sem entidades externas / anti-XXE) para ComicInfo.xml em .cbz.
 */
object HqComicInfoReader {
    private const val MAX_COMIC_INFO_BYTES = 256 * 1024

    private fun decodeXmlEntities(text: String): String =
        text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .trim()

    private fun extractTag(xml: String, tagName: String): String? {
        val re = Regex("""<$tagName\b[^>]*>([^<]{1,500})</$tagName>""", RegexOption.IGNORE_CASE)
        val value = re.find(xml)?.groupValues?.getOrNull(1) ?: return null
        val decoded = decodeXmlEntities(value)
        return decoded.ifEmpty { null }
    }

    fun parseXml(xml: String): HqComicInfoHint? {
        if (xml.isEmpty() || xml.length > MAX_COMIC_INFO_BYTES) return null
        if (!Regex("""<ComicInfo\b""", RegexOption.IGNORE_CASE).containsMatchIn(xml)) return null

        val series = extractTag(xml, "Series")
        val publisher = extractTag(xml, "Publisher")

        val rawYear = extractTag(xml, "Year")?.toIntOrNull()
        val parsedYear = rawYear?.takeIf { it in 1900..2100 }

        val rawVol = extractTag(xml, "Volume")?.toIntOrNull()
        val volume = rawVol?.takeIf { it in 1..999 }
        val year = parsedYear ?: rawVol?.takeIf { it in 1900..2100 }

        if (series == null && publisher == null && volume == null && year == null) {
            return null
        }
        return HqComicInfoHint(series = series, volume = volume, year = year, publisher = publisher)
    }

    fun readFromZipUri(context: Context, uri: Uri, format: HqComicFormat): HqComicInfoHint? {
        if (format != HqComicFormat.ZIP) return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val base = entry.name.replace('\\', '/').substringAfterLast('/').lowercase(Locale.ROOT)
                        if (!entry.isDirectory && base == "comicinfo.xml") {
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(4096)
                            var total = 0
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_COMIC_INFO_BYTES) return@use null
                                out.write(buf, 0, read)
                            }
                            return@use parseXml(out.toString(Charsets.UTF_8.name()))
                        }
                        entry = zis.nextEntry
                    }
                    null
                }
            }
        }.getOrNull()
    }
}

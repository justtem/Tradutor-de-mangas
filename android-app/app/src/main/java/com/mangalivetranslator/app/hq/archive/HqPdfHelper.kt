package com.mangalivetranslator.app.hq.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Renderização 100% offline de arquivos PDF usando android.graphics.pdf.PdfRenderer (API 21+).
 */
object HqPdfHelper {
    fun getPageCount(context: Context, uriString: String): Int {
        val uri = Uri.parse(uriString)
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                return renderer.pageCount
            }
        }
        return 0
    }

    fun renderPageToFile(
        context: Context,
        uriString: String,
        pageIndex: Int,
        outputFile: File,
        targetWidthPx: Int = 1440,
        quality: Int = 90,
    ): Boolean {
        val uri = Uri.parse(uriString)
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex < 0 || pageIndex >= renderer.pageCount) return false
                renderer.openPage(pageIndex).use { page ->
                    val scale = (targetWidthPx.toFloat() / page.width.coerceAtLeast(1))
                        .coerceIn(0.5f, 3.0f)
                    val outW = (page.width * scale).toInt().coerceAtLeast(1)
                    val outH = (page.height * scale).toInt().coerceAtLeast(1)

                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        outputFile.parentFile?.mkdirs()
                        FileOutputStream(outputFile).use { fos ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
                        }
                        return true
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
        return false
    }
}

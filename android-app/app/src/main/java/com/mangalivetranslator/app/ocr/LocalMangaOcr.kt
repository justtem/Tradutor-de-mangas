package com.mangalivetranslator.app.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mangalivetranslator.app.data.PageImageSlice
import com.mangalivetranslator.app.model.NormalizedBox2D
import com.mangalivetranslator.app.model.OcrBubble
import com.mangalivetranslator.app.model.OcrLanguageMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OCR 100% local usando Google MLKit (Latin + Japanese bundled),
 * sem consumo de API. Agrupa blocos próximos do mesmo balão e amostra
 * a cor real de fundo para alimentar o inpainting.
 */
class LocalMangaOcr {
    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val japaneseRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    /**
     * Roda o MLKit em cada fatia (em alta resolução na largura) e devolve os balões
     * normalizados na escala 0..1000 da página inteira.
     */
    suspend fun recognizePageSlices(
        slices: List<PageImageSlice>,
        chapterLanguageHint: String?,
        mode: OcrLanguageMode,
    ): List<OcrBubble> = withContext(Dispatchers.Default) {
        if (slices.isEmpty()) return@withContext emptyList()
        if (slices.size == 1) {
            return@withContext recognizePage(slices.first().bitmap, chapterLanguageHint, mode)
        }

        val allBubbles = mutableListOf<OcrBubble>()
        var nextId = 1

        for (slice in slices) {
            val sliceBubbles = recognizePage(slice.bitmap, chapterLanguageHint, mode)
            val sliceH = slice.bitmap.height.coerceAtLeast(1)
            val fullH = slice.fullHeightPx.coerceAtLeast(1)

            for (b in sliceBubbles) {
                val absTop = slice.yOffsetPx + (b.box.ymin / 1000f) * sliceH
                val absBottom = slice.yOffsetPx + (b.box.ymax / 1000f) * sliceH
                val globalYmin = ((absTop / fullH) * 1000f).roundToInt().coerceIn(0, 999)
                val globalYmax = ((absBottom / fullH) * 1000f).roundToInt().coerceIn(globalYmin + 1, 1000)

                val globalBox = NormalizedBox2D(
                    ymin = globalYmin,
                    xmin = b.box.xmin,
                    ymax = globalYmax,
                    xmax = b.box.xmax,
                )
                if (globalBox.isValid()) {
                    allBubbles.add(b.copy(id = nextId++, box = globalBox))
                }
            }
        }
        allBubbles
    }

    suspend fun recognizePage(
        bitmap: Bitmap,
        chapterLanguageHint: String?,
        mode: OcrLanguageMode,
    ): List<OcrBubble> = withContext(Dispatchers.Default) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 64 || height < 64) return@withContext emptyList()

        val useJapanese = when (mode) {
            OcrLanguageMode.JAPANESE -> true
            OcrLanguageMode.LATIN -> false
            OcrLanguageMode.AUTO -> chapterLanguageHint.equals("ja", ignoreCase = true)
        }

        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val primaryText = if (useJapanese) {
            japaneseRecognizer.process(inputImage).await()
        } else {
            latinRecognizer.process(inputImage).await()
        }

        val rawBlocks = extractCandidateBlocks(primaryText, width, height).toMutableList()

        // 2º passe em alto contraste (escala de cinza reforçada): recupera textos coloridos claros
        // comuns em Manhwas/Webtoons (ex.: azul pastel/cinza claro sobre balão branco) que o 1º passe pula.
        val boosted = createHighContrastGrayscale(bitmap)
        if (boosted != null) {
            try {
                val boostedImage = InputImage.fromBitmap(boosted, 0)
                val boostedText = if (useJapanese) {
                    japaneseRecognizer.process(boostedImage).await()
                } else {
                    latinRecognizer.process(boostedImage).await()
                }
                val extraBlocks = extractCandidateBlocks(boostedText, width, height)
                for (candidate in extraBlocks) {
                    val alreadyCovered = rawBlocks.any { existing ->
                        overlapRatio(existing.rect, candidate.rect) >= 0.35f
                    }
                    if (!alreadyCovered) {
                        rawBlocks.add(candidate)
                    }
                }
            } finally {
                boosted.recycle()
            }
        }

        val merged = mergeNearbyBubbleBlocks(rawBlocks, width, height)

        // Ordena no fluxo de leitura de mangá (topo -> baixo, direita -> esquerda dentro da mesma faixa).
        val sorted = merged.sortedWith(
            compareBy<RawTextRegion> { (it.rect.top / max(1, height / 8)) }
                .thenByDescending { it.rect.centerX() },
        )

        sorted.mapIndexedNotNull { idx, region ->
            val box = rectToNormalizedBox(region.rect, width, height)
            if (!box.isValid()) return@mapIndexedNotNull null

            val (bgHex, textHex) = sampleBackgroundAndTextColors(bitmap, region.rect)
            OcrBubble(
                id = idx + 1,
                box = box,
                rawText = region.text,
                bgColorHex = bgHex,
                textColorHex = textHex,
            )
        }
    }

    fun close() {
        runCatching { latinRecognizer.close() }
        runCatching { japaneseRecognizer.close() }
    }

    private data class RawTextRegion(
        val rect: Rect,
        val text: String,
    )

    private fun extractCandidateBlocks(
        visionText: Text,
        pageWidth: Int,
        pageHeight: Int,
    ): List<RawTextRegion> {
        val out = mutableListOf<RawTextRegion>()
        for (block in visionText.textBlocks) {
            val rect = block.boundingBox ?: continue
            val cleanText = normalizeOcrText(block.text)
            if (!isReadableDialogueText(cleanText)) continue

            // Ignora ruídos minúsculos (ex.: número de página no canto ou artefato de retícula).
            val w = rect.width()
            val h = rect.height()
            if (w < max(12, pageWidth / 90) && h < max(12, pageHeight / 90)) continue

            val clamped = Rect(
                rect.left.coerceIn(0, pageWidth - 1),
                rect.top.coerceIn(0, pageHeight - 1),
                rect.right.coerceIn(1, pageWidth),
                rect.bottom.coerceIn(1, pageHeight),
            )
            if (clamped.width() <= 2 || clamped.height() <= 2) continue

            out.add(RawTextRegion(clamped, cleanText))
        }
        return out
    }

    /**
     * Une blocos do MLKit que estão muito próximos vertical ou horizontalmente
     * (comum quando o MLKit quebra 1 balão em 2 parágrafos separados).
     */
    private fun mergeNearbyBubbleBlocks(
        blocks: List<RawTextRegion>,
        pageWidth: Int,
        pageHeight: Int,
    ): List<RawTextRegion> {
        if (blocks.size <= 1) return blocks

        val remaining = blocks.toMutableList()
        val maxGapX = max(14, (pageWidth * 0.022f).roundToInt())
        val maxGapY = max(14, (pageHeight * 0.018f).roundToInt())

        var changed = true
        while (changed) {
            changed = false
            outer@ for (i in 0 until remaining.size) {
                for (j in i + 1 until remaining.size) {
                    val a = remaining[i]
                    val b = remaining[j]
                    if (shouldMerge(a.rect, b.rect, maxGapX, maxGapY, pageWidth, pageHeight)) {
                        val union = Rect(
                            min(a.rect.left, b.rect.left),
                            min(a.rect.top, b.rect.top),
                            max(a.rect.right, b.rect.right),
                            max(a.rect.bottom, b.rect.bottom),
                        )
                        val combinedText = if (a.rect.top <= b.rect.top) {
                            "${a.text} ${b.text}"
                        } else {
                            "${b.text} ${a.text}"
                        }
                        remaining[i] = RawTextRegion(union, normalizeOcrText(combinedText))
                        remaining.removeAt(j)
                        changed = true
                        break@outer
                    }
                }
            }
        }
        return remaining
    }

    private fun shouldMerge(
        a: Rect,
        b: Rect,
        maxGapX: Int,
        maxGapY: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): Boolean {
        val gapX = max(0, max(a.left, b.left) - min(a.right, b.right))
        val gapY = max(0, max(a.top, b.top) - min(a.bottom, b.bottom))
        if (gapX > maxGapX || gapY > maxGapY) return false

        // Evita fundir balões muito distantes que formariam uma caixa gigante.
        val unionW = max(a.right, b.right) - min(a.left, b.left)
        val unionH = max(a.bottom, b.bottom) - min(a.top, b.top)
        if (unionW > pageWidth * 0.48f || unionH > pageHeight * 0.42f) return false

        // Exige sobreposição horizontal ou vertical razoável para não juntar balões vizinhos diferentes.
        val overlapX = min(a.right, b.right) - max(a.left, b.left)
        val overlapY = min(a.bottom, b.bottom) - max(a.top, b.top)
        val minW = max(1, min(a.width(), b.width()))
        val minH = max(1, min(a.height(), b.height()))

        val stackedVertically = gapY <= maxGapY && overlapX >= minW * 0.35f
        val sideBySideVerticalJapanese = gapX <= maxGapX && overlapY >= minH * 0.45f
        return stackedVertically || sideBySideVerticalJapanese
    }

    private fun sampleBackgroundAndTextColors(bitmap: Bitmap, rect: Rect): Pair<String, String> {
        val w = bitmap.width
        val h = bitmap.height
        val padX = max(3, (rect.width() * 0.08f).roundToInt())
        val padY = max(3, (rect.height() * 0.08f).roundToInt())
        val left = (rect.left - padX).coerceIn(0, w - 1)
        val right = (rect.right + padX).coerceIn(0, w - 1)
        val top = (rect.top - padY).coerceIn(0, h - 1)
        val bottom = (rect.bottom + padY).coerceIn(0, h - 1)

        var brightCount = 0
        var darkCount = 0
        var sumBrightR = 0
        var sumBrightG = 0
        var sumBrightB = 0
        var sumDarkR = 0
        var sumDarkG = 0
        var sumDarkB = 0

        val stepX = max(1, (right - left) / 10)
        val stepY = max(1, (bottom - top) / 10)

        fun inspect(px: Int, py: Int) {
            val c = bitmap.getPixel(px.coerceIn(0, w - 1), py.coerceIn(0, h - 1))
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val lum = (0.299f * r + 0.587f * g + 0.114f * b)
            if (lum >= 145f) {
                brightCount += 1
                sumBrightR += r
                sumBrightG += g
                sumBrightB += b
            } else if (lum <= 95f) {
                darkCount += 1
                sumDarkR += r
                sumDarkG += g
                sumDarkB += b
            }
        }

        // Amostra o contorno imediato em volta do texto (onde fica o papel limpo do balão).
        var x = left
        while (x <= right) {
            inspect(x, top)
            inspect(x, bottom)
            x += stepX
        }
        var y = top
        while (y <= bottom) {
            inspect(left, y)
            inspect(right, y)
            y += stepY
        }

        return if (darkCount > brightCount * 1.4f && darkCount > 0) {
            val r = (sumDarkR / darkCount).coerceIn(0, 48)
            val g = (sumDarkG / darkCount).coerceIn(0, 48)
            val b = (sumDarkB / darkCount).coerceIn(0, 48)
            String.format("#%02X%02X%02X", r, g, b) to "#FFFFFF"
        } else if (brightCount > 0) {
            val r = (sumBrightR / brightCount).coerceIn(215, 255)
            val g = (sumBrightG / brightCount).coerceIn(215, 255)
            val b = (sumBrightB / brightCount).coerceIn(215, 255)
            String.format("#%02X%02X%02X", r, g, b) to "#111111"
        } else {
            "#FFFFFF" to "#111111"
        }
    }

    private fun createHighContrastGrayscale(source: Bitmap): Bitmap? {
        return try {
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val gray = ColorMatrix().apply { setSaturation(0f) }
            // Reforça contraste para escurecer letras pastel/azuis claras mantendo o fundo branco limpo.
            val contrast = 2.1f
            val translate = (-0.5f * contrast + 0.5f) * 255f - 28f
            val boost = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            gray.postConcat(boost)
            val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(gray) }
            canvas.drawBitmap(source, 0f, 0f, paint)
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun overlapRatio(a: Rect, b: Rect): Float {
        val interL = max(a.left, b.left)
        val interT = max(a.top, b.top)
        val interR = min(a.right, b.right)
        val interB = min(a.bottom, b.bottom)
        if (interR <= interL || interB <= interT) return 0f
        val interArea = (interR - interL).toFloat() * (interB - interT).toFloat()
        val minArea = min(a.width() * a.height(), b.width() * b.height()).coerceAtLeast(1).toFloat()
        return interArea / minArea
    }

    private fun rectToNormalizedBox(rect: Rect, width: Int, height: Int): NormalizedBox2D {
        val ymin = ((rect.top.toFloat() / height) * 1000f).roundToInt().coerceIn(0, 999)
        val xmin = ((rect.left.toFloat() / width) * 1000f).roundToInt().coerceIn(0, 999)
        val ymax = ((rect.bottom.toFloat() / height) * 1000f).roundToInt().coerceIn(ymin + 1, 1000)
        val xmax = ((rect.right.toFloat() / width) * 1000f).roundToInt().coerceIn(xmin + 1, 1000)
        return NormalizedBox2D(ymin = ymin, xmin = xmin, ymax = ymax, xmax = xmax)
    }

    companion object {
        fun normalizeOcrText(raw: String): String {
            return raw
                .replace("-\n", "")
                .replace("\r\n", " ")
                .replace("\n", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun isReadableDialogueText(text: String): Boolean {
            if (text.isEmpty() || text.length > 500) return false
            // Exige ao menos 1 letra latina ou caractere japonês (hiragana/katakana/kanji).
            val hasMeaningfulChar = text.any { ch ->
                ch.isLetter() ||
                    ch in '\u3040'..'\u30FF' ||
                    ch in '\u4E00'..'\u9FFF'
            }
            if (!hasMeaningfulChar) return false
            // Ignora número isolado ou 1 única letra solta que costuma ser ruído de arte.
            if (text.length == 1 && text[0].isLetter() && text[0] < '\u3040') return false
            return true
        }
    }
}

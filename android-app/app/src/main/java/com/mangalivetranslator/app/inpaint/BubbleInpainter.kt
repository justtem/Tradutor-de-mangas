package com.mangalivetranslator.app.inpaint

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.mangalivetranslator.app.data.PageImageSlice
import com.mangalivetranslator.app.model.NormalizedBox2D
import com.mangalivetranslator.app.model.TranslatedBubble
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PixelRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

data class BubbleLayoutFraction(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val inpainted: Boolean,
)

data class ComputedBubbleMask(
    val mask: ByteArray,
    val fillColor: Int,
    val textRect: PixelRect,
    val pixelCount: Int,
)

/**
 * Port nativo em Kotlin do algoritmo de limpeza pixel-a-pixel dos balões:
 * 1. Flood-fill da cor de fundo a partir do núcleo da caixa (para exatamente na linha preta do balão).
 * 2. Flood-fill externo a partir das bordas do recorte (preserva 100% do contorno e arte externa).
 * 3. Separação por Voronoi para balões duplos unidos + Maior Retângulo Inscrito seguro.
 * 4. Renderização do texto traduzido com busca binária de fonte (auto-fit) numa camada transparente.
 */
object BubbleInpainter {
    private const val MAX_WORK_WIDTH_PX = 1080
    private const val MAX_WORK_HEIGHT_PX = 2600
    private const val BG_COLOR_DISTANCE_SQ = 72 * 72

    /**
     * Projeta apenas os balões que caem dentro desta fatia vertical e renderiza o overlay
     * em alta resolução na largura (evita texto pixelado/esticado em Webtoons longos).
     */
    fun renderOverlayForSlice(
        slice: PageImageSlice,
        pageBubbles: List<TranslatedBubble>,
    ): Bitmap? {
        if (pageBubbles.isEmpty()) return null
        val sliceH = slice.bitmap.height.coerceAtLeast(1)
        val fullH = slice.fullHeightPx.coerceAtLeast(1)

        if (slice.yOffsetPx == 0 && sliceH >= fullH - 2) {
            return renderOverlayBitmap(slice.bitmap, pageBubbles)
        }

        val sliceTopNorm = (slice.yOffsetPx.toFloat() / fullH) * 1000f
        val sliceBottomNorm = ((slice.yOffsetPx + sliceH).toFloat() / fullH) * 1000f
        val sliceSpanNorm = (sliceBottomNorm - sliceTopNorm).coerceAtLeast(1f)

        val localBubbles = pageBubbles.mapNotNull { bubble ->
            val centerY = (bubble.box.ymin + bubble.box.ymax) / 2f
            if (centerY < sliceTopNorm || centerY > sliceBottomNorm) return@mapNotNull null

            val localYmin = (((bubble.box.ymin - sliceTopNorm) / sliceSpanNorm) * 1000f)
                .roundToInt().coerceIn(0, 999)
            val localYmax = (((bubble.box.ymax - sliceTopNorm) / sliceSpanNorm) * 1000f)
                .roundToInt().coerceIn(localYmin + 1, 1000)

            val localBox = NormalizedBox2D(
                ymin = localYmin,
                xmin = bubble.box.xmin,
                ymax = localYmax,
                xmax = bubble.box.xmax,
            )
            if (localBox.isValid()) bubble.copy(box = localBox) else null
        }

        if (localBubbles.isEmpty()) return null
        return renderOverlayBitmap(slice.bitmap, localBubbles)
    }

    fun renderOverlayBitmap(
        source: Bitmap,
        bubbles: List<TranslatedBubble>,
    ): Bitmap? {
        if (source.width < 16 || source.height < 16 || bubbles.isEmpty()) return null

        val scaleW = MAX_WORK_WIDTH_PX.toFloat() / source.width
        val scaleH = MAX_WORK_HEIGHT_PX.toFloat() / source.height
        val scale = min(1f, min(scaleW, scaleH))
        val workW = max(16, (source.width * scale).roundToInt())
        val workH = max(16, (source.height * scale).roundToInt())

        val workBitmap = if (workW == source.width && workH == source.height) {
            source
        } else {
            Bitmap.createScaledBitmap(source, workW, workH, true)
        }

        val srcPixels = IntArray(workW * workH)
        workBitmap.getPixels(srcPixels, 0, workW, 0, 0, workW, workH)
        if (workBitmap !== source) {
            workBitmap.recycle()
        }

        val outPixels = IntArray(workW * workH)
        val layouts = mutableMapOf<Int, BubbleLayoutFraction>()
        val allWorkRects = bubbles.map { boxToPixelRect(it.box, workW, workH) }

        for (i in bubbles.indices) {
            val bubble = bubbles[i]
            val rect = allWorkRects[i]

            val padX = (rect.width * 0.45f).roundToInt().coerceIn(24, 110)
            val padY = (rect.height * 0.45f).roundToInt().coerceIn(24, 120)

            val cropX = max(0, rect.x - padX)
            val cropY = max(0, rect.y - padY)
            val cropRight = min(workW, rect.x + rect.width + padX)
            val cropBottom = min(workH, rect.y + rect.height + padY)
            val cropW = cropRight - cropX
            val cropH = cropBottom - cropY
            if (cropW < 8 || cropH < 8) {
                layouts[i] = fallbackLayout(bubble.box)
                continue
            }

            val cropPixels = IntArray(cropW * cropH)
            for (y in 0 until cropH) {
                System.arraycopy(srcPixels, (cropY + y) * workW + cropX, cropPixels, y * cropW, cropW)
            }

            val relTarget = PixelRect(rect.x - cropX, rect.y - cropY, rect.width, rect.height)
            val relOthers = buildList {
                for (j in allWorkRects.indices) {
                    if (j == i) continue
                    val o = allWorkRects[j]
                    if (o.x + o.width > cropX && o.x < cropRight && o.y + o.height > cropY && o.y < cropBottom) {
                        add(PixelRect(o.x - cropX, o.y - cropY, o.width, o.height))
                    }
                }
            }

            val computed = computeBubbleInteriorMask(
                pixels = cropPixels,
                cropWidth = cropW,
                cropHeight = cropH,
                targetBox = relTarget,
                bgColor = parseHexColorSafe(bubble.bgColorHex, Color.WHITE),
                otherBoxes = relOthers,
            )

            if (computed == null) {
                layouts[i] = fallbackLayout(bubble.box)
                continue
            }

            val mask = computed.mask
            val fill = computed.fillColor
            for (y in 0 until cropH) {
                val dstRow = (cropY + y) * workW + cropX
                val srcRow = y * cropW
                for (x in 0 until cropW) {
                    if (mask[srcRow + x].toInt() == 1) {
                        outPixels[dstRow + x] = fill
                    }
                }
            }

            val tr = computed.textRect
            layouts[i] = BubbleLayoutFraction(
                left = (cropX + tr.x).toFloat() / workW,
                top = (cropY + tr.y).toFloat() / workH,
                width = tr.width.toFloat() / workW,
                height = tr.height.toFloat() / workH,
                inpainted = true,
            )
        }

        resolveOverlappingLayouts(layouts)

        val overlay = Bitmap.createBitmap(workW, workH, Bitmap.Config.ARGB_8888)
        overlay.setPixels(outPixels, 0, workW, 0, 0, workW, workH)

        val canvas = Canvas(overlay)
        val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val fallbackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, workW * 0.002f)
        }

        for (i in bubbles.indices) {
            val bubble = bubbles[i]
            val layout = layouts[i] ?: continue

            val rectF = RectF(
                layout.left * workW,
                layout.top * workH,
                (layout.left + layout.width) * workW,
                (layout.top + layout.height) * workH,
            )
            if (rectF.width() < 10f || rectF.height() < 10f) continue

            val bgColor = parseHexColorSafe(bubble.bgColorHex, Color.WHITE)
            val textColor = parseHexColorSafe(bubble.textColorHex, Color.parseColor("#111111"))

            if (!layout.inpainted) {
                // Caixa nítida de legenda para texto flutuante fora de balão fechado.
                val expandX = max(4f, rectF.width() * 0.08f)
                val expandY = max(4f, rectF.height() * 0.10f)
                val card = RectF(
                    (rectF.left - expandX).coerceAtLeast(2f),
                    (rectF.top - expandY).coerceAtLeast(2f),
                    (rectF.right + expandX).coerceAtMost(workW - 2f),
                    (rectF.bottom + expandY).coerceAtMost(workH - 2f),
                )
                fallbackFillPaint.color = bgColor
                fallbackStrokePaint.color = if (textColor == Color.WHITE) {
                    Color.argb(120, 255, 255, 255)
                } else {
                    Color.argb(200, 24, 24, 27)
                }
                val radius = max(6f, workW * 0.01f)
                canvas.drawRoundRect(card, radius, radius, fallbackFillPaint)
                canvas.drawRoundRect(card, radius, radius, fallbackStrokePaint)
            }

            drawAutoFittedText(
                canvas = canvas,
                text = bubble.translatedText,
                rect = rectF,
                textColor = textColor,
                pageWidthPx = workW,
            )
        }

        return overlay
    }

    fun computeBubbleInteriorMask(
        pixels: IntArray,
        cropWidth: Int,
        cropHeight: Int,
        targetBox: PixelRect,
        bgColor: Int,
        otherBoxes: List<PixelRect> = emptyList(),
    ): ComputedBubbleMask? {
        val total = cropWidth * cropHeight
        if (total == 0 || pixels.size < total) return null

        val targetR = (bgColor shr 16) and 0xFF
        val targetG = (bgColor shr 8) and 0xFF
        val targetB = bgColor and 0xFF

        val isBg = ByteArray(total)
        for (i in 0 until total) {
            val c = pixels[i]
            val dr = ((c shr 16) and 0xFF) - targetR
            val dg = ((c shr 8) and 0xFF) - targetG
            val db = (c and 0xFF) - targetB
            if (dr * dr + dg * dg + db * db <= BG_COLOR_DISTANCE_SQ) {
                isBg[i] = 1
            }
        }

        val coreX0 = max(0, floor(targetBox.x + targetBox.width * 0.15).toInt())
        val coreX1 = min(cropWidth - 1, ceil(targetBox.x + targetBox.width * 0.85).toInt())
        val coreY0 = max(0, floor(targetBox.y + targetBox.height * 0.15).toInt())
        val coreY1 = min(cropHeight - 1, ceil(targetBox.y + targetBox.height * 0.85).toInt())

        val visited = ByteArray(total)
        val queue = IntArray(total)
        var bestComponent: IntArray? = null
        var bestLen = 0
        var bestCoreHits = 0

        for (y in coreY0..coreY1) {
            for (x in coreX0..coreX1) {
                val startIdx = y * cropWidth + x
                if (isBg[startIdx].toInt() == 0 || visited[startIdx].toInt() == 1) continue

                var head = 0
                var tail = 0
                var coreHits = 0
                visited[startIdx] = 1
                queue[tail++] = startIdx

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % cropWidth
                    val cy = idx / cropWidth
                    if (cx in coreX0..coreX1 && cy in coreY0..coreY1) coreHits++

                    if (cx > 0) {
                        val n = idx - 1
                        if (isBg[n].toInt() == 1 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            queue[tail++] = n
                        }
                    }
                    if (cx + 1 < cropWidth) {
                        val n = idx + 1
                        if (isBg[n].toInt() == 1 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            queue[tail++] = n
                        }
                    }
                    if (cy > 0) {
                        val n = idx - cropWidth
                        if (isBg[n].toInt() == 1 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            queue[tail++] = n
                        }
                    }
                    if (cy + 1 < cropHeight) {
                        val n = idx + cropWidth
                        if (isBg[n].toInt() == 1 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            queue[tail++] = n
                        }
                    }
                }

                if (coreHits > bestCoreHits || (coreHits == bestCoreHits && tail > bestLen)) {
                    bestCoreHits = coreHits
                    bestLen = tail
                    bestComponent = queue.copyOf(tail)
                }
            }
        }

        val targetArea = max(1, targetBox.width * targetBox.height)
        if (bestComponent == null || bestCoreHits < targetArea * 0.08f) return null

        val interiorMask = ByteArray(total)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var touchesTop = false
        var touchesBottom = false
        var touchesLeft = false
        var touchesRight = false

        for (idx in bestComponent) {
            interiorMask[idx] = 1
            val c = pixels[idx]
            sumR += (c shr 16) and 0xFF
            sumG += (c shr 8) and 0xFF
            sumB += c and 0xFF

            val x = idx % cropWidth
            val y = idx / cropWidth
            if (y == 0) touchesTop = true
            if (y == cropHeight - 1) touchesBottom = true
            if (x == 0) touchesLeft = true
            if (x == cropWidth - 1) touchesRight = true
        }

        val touchedEdges = (if (touchesTop) 1 else 0) +
            (if (touchesBottom) 1 else 0) +
            (if (touchesLeft) 1 else 0) +
            (if (touchesRight) 1 else 0)

        // Passo 2: flood-fill externo a partir das bordas do recorte para preservar o contorno do balão.
        val outsideOrOutline = ByteArray(total)
        var head = 0
        var tail = 0
        fun enqueue(idx: Int) {
            if (interiorMask[idx].toInt() == 0 && outsideOrOutline[idx].toInt() == 0) {
                outsideOrOutline[idx] = 1
                queue[tail++] = idx
            }
        }

        for (x in 0 until cropWidth) {
            enqueue(x)
            enqueue((cropHeight - 1) * cropWidth + x)
        }
        for (y in 0 until cropHeight) {
            enqueue(y * cropWidth)
            enqueue(y * cropWidth + (cropWidth - 1))
        }

        while (head < tail) {
            val idx = queue[head++]
            val cx = idx % cropWidth
            val cy = idx / cropWidth
            if (cx > 0) enqueue(idx - 1)
            if (cx + 1 < cropWidth) enqueue(idx + 1)
            if (cy > 0) enqueue(idx - cropWidth)
            if (cy + 1 < cropHeight) enqueue(idx + cropWidth)
        }

        // Passo 3: tudo que não é externo nem contorno = interior + letras originais a apagar.
        val finalMask = ByteArray(total)
        var minX = cropWidth
        var minY = cropHeight
        var maxX = -1
        var maxY = -1
        var pixelCount = 0

        val restrictToTarget = touchedEdges >= 3
        val borderlessPadX = (targetBox.width * 0.16f).roundToInt().coerceIn(12, 32)
        val borderlessPadY = (targetBox.height * 0.18f).roundToInt().coerceIn(12, 32)
        val clampX0 = max(0, targetBox.x - borderlessPadX)
        val clampY0 = max(0, targetBox.y - borderlessPadY)
        val clampX1 = min(cropWidth - 1, targetBox.x + targetBox.width + borderlessPadX)
        val clampY1 = min(cropHeight - 1, targetBox.y + targetBox.height + borderlessPadY)

        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                val idx = y * cropWidth + x
                if (outsideOrOutline[idx].toInt() == 1) continue
                if (restrictToTarget && (x < clampX0 || x > clampX1 || y < clampY0 || y > clampY1)) continue

                finalMask[idx] = 1
                pixelCount++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }

        if (pixelCount < targetArea * 0.1f || maxX <= minX || maxY <= minY) return null

        // Passo 4: separação por Voronoi entre balões unidos.
        val selfCx = targetBox.x + targetBox.width / 2f
        val selfCy = targetBox.y + targetBox.height / 2f
        val winPadX = max(14, (targetBox.width * 0.35f).roundToInt())
        val winPadY = max(14, (targetBox.height * 0.35f).roundToInt())
        val winX0 = max(minX, targetBox.x - winPadX)
        val winY0 = max(minY, targetBox.y - winPadY)
        val winX1 = min(maxX, targetBox.x + targetBox.width + winPadX)
        val winY1 = min(maxY, targetBox.y + targetBox.height + winPadY)

        val textMask = ByteArray(total)
        var tMinX = cropWidth
        var tMinY = cropHeight
        var tMaxX = -1
        var tMaxY = -1

        for (y in winY0..winY1) {
            val dySelf = y - selfCy
            for (x in winX0..winX1) {
                val idx = y * cropWidth + x
                if (finalMask[idx].toInt() == 0) continue

                if (otherBoxes.isNotEmpty()) {
                    val dxSelf = x - selfCx
                    val distSelfSq = dxSelf * dxSelf + dySelf * dySelf
                    var closerToOther = false
                    for (other in otherBoxes) {
                        val dxO = x - (other.x + other.width / 2f)
                        val dyO = y - (other.y + other.height / 2f)
                        if (dxO * dxO + dyO * dyO + 16f < distSelfSq) {
                            closerToOther = true
                            break
                        }
                    }
                    if (closerToOther) continue
                }

                textMask[idx] = 1
                if (x < tMinX) tMinX = x
                if (x > tMaxX) tMaxX = x
                if (y < tMinY) tMinY = y
                if (y > tMaxY) tMaxY = y
            }
        }

        val useTextMask = tMaxX > tMinX && tMaxY > tMinY
        val textRect = findMaxInscribedTextRect(
            mask = if (useTextMask) textMask else finalMask,
            cropWidth = cropWidth,
            cropHeight = cropHeight,
            minX = if (useTextMask) tMinX else minX,
            minY = if (useTextMask) tMinY else minY,
            maxX = if (useTextMask) tMaxX else maxX,
            maxY = if (useTextMask) tMaxY else maxY,
            preferredCenterX = selfCx.roundToInt(),
        )

        val fillColor = (0xFF shl 24) or
            (((sumR / bestLen).toInt().coerceIn(0, 255)) shl 16) or
            (((sumG / bestLen).toInt().coerceIn(0, 255)) shl 8) or
            ((sumB / bestLen).toInt().coerceIn(0, 255))

        return ComputedBubbleMask(
            mask = finalMask,
            fillColor = fillColor,
            textRect = textRect,
            pixelCount = pixelCount,
        )
    }

    private fun findMaxInscribedTextRect(
        mask: ByteArray,
        cropWidth: Int,
        cropHeight: Int,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        preferredCenterX: Int,
    ): PixelRect {
        val totalW = maxX - minX + 1
        val totalH = maxY - minY + 1
        if (totalW < 8 || totalH < 8) {
            return PixelRect(minX, minY, max(1, totalW), max(1, totalH))
        }

        val runLeft = IntArray(cropHeight) { -1 }
        val runRight = IntArray(cropHeight) { -1 }

        for (y in minY..maxY) {
            val rowOff = y * cropWidth
            var bestL = -1
            var bestR = -1
            var bestScore = -1f
            var x = minX
            while (x <= maxX) {
                if (mask[rowOff + x].toInt() == 0) {
                    x++
                    continue
                }
                val start = x
                while (x <= maxX && mask[rowOff + x].toInt() == 1) x++
                val end = x - 1
                val segLen = end - start + 1
                val containsCenter = preferredCenterX in start..end
                val dist = if (containsCenter) 0 else min(abs(preferredCenterX - start), abs(preferredCenterX - end))
                val score = segLen - dist * 0.5f + if (containsCenter) 50f else 0f
                if (score > bestScore) {
                    bestScore = score
                    bestL = start
                    bestR = end
                }
            }
            runLeft[y] = bestL
            runRight[y] = bestR
        }

        val step = max(1, totalH / 40)
        val sampleYs = mutableListOf<Int>()
        var sy = minY
        while (sy <= maxY) {
            sampleYs.add(sy)
            sy += step
        }
        if (sampleYs.lastOrNull() != maxY) sampleYs.add(maxY)

        var bestAreaScore = -1f
        var bestRect = PixelRect(minX, minY, totalW, totalH)

        for (i in sampleYs.indices) {
            val yTop = sampleYs[i]
            var safeL = minX
            var safeR = maxX

            for (j in i until sampleYs.size) {
                val yBottom = sampleYs[j]
                val prevY = if (j == i) yTop else sampleYs[j - 1] + 1
                var validBand = true
                for (y in prevY..yBottom) {
                    val l = runLeft[y]
                    val r = runRight[y]
                    if (l == -1 || r == -1) {
                        validBand = false
                        break
                    }
                    if (l > safeL) safeL = l
                    if (r < safeR) safeR = r
                }
                if (!validBand || safeR <= safeL) break

                val w = safeR - safeL + 1
                val h = yBottom - yTop + 1
                if (w < 8 || h < 8) continue

                val widthBalance = min(1f, w.toFloat() / max(1f, h * 0.42f))
                val areaScore = w * h * (0.7f + 0.3f * widthBalance)
                if (areaScore > bestAreaScore) {
                    bestAreaScore = areaScore
                    bestRect = PixelRect(safeL, yTop, w, h)
                }
            }
        }

        val padX = if (bestRect.width >= 20) (bestRect.width * 0.03f).roundToInt().coerceIn(2, 4) else 1
        val padY = if (bestRect.height >= 20) (bestRect.height * 0.03f).roundToInt().coerceIn(2, 4) else 1

        return PixelRect(
            x = bestRect.x + padX,
            y = bestRect.y + padY,
            width = max(8, bestRect.width - padX * 2),
            height = max(8, bestRect.height - padY * 2),
        )
    }

    fun resolveOverlappingLayouts(layouts: MutableMap<Int, BubbleLayoutFraction>) {
        val keys = layouts.keys.toList()
        val minSize = 0.03f
        val gap = 0.006f

        repeat(2) {
            for (a in keys.indices) {
                for (b in a + 1 until keys.size) {
                    val keyA = keys[a]
                    val keyB = keys[b]
                    val boxA = layouts[keyA] ?: continue
                    val boxB = layouts[keyB] ?: continue

                    val overlapX = min(boxA.left + boxA.width, boxB.left + boxB.width) - max(boxA.left, boxB.left)
                    val overlapY = min(boxA.top + boxA.height, boxB.top + boxB.height) - max(boxA.top, boxB.top)
                    if (overlapX <= 0.001f || overlapY <= 0.001f) continue

                    if (overlapX <= overlapY) {
                        val leftKey = if (boxA.left <= boxB.left) keyA else keyB
                        val rightKey = if (leftKey == keyA) keyB else keyA
                        val leftBox = layouts[leftKey]!!
                        val rightBox = layouts[rightKey]!!
                        val splitX = (leftBox.left + leftBox.width + rightBox.left) / 2f

                        val newLeftW = max(minSize, splitX - gap / 2f - leftBox.left)
                        val newRightL = splitX + gap / 2f
                        val newRightW = max(minSize, rightBox.left + rightBox.width - newRightL)
                        layouts[leftKey] = leftBox.copy(width = newLeftW)
                        layouts[rightKey] = rightBox.copy(left = newRightL, width = newRightW)
                    } else {
                        val topKey = if (boxA.top <= boxB.top) keyA else keyB
                        val bottomKey = if (topKey == keyA) keyB else keyA
                        val topBox = layouts[topKey]!!
                        val bottomBox = layouts[bottomKey]!!
                        val splitY = (topBox.top + topBox.height + bottomBox.top) / 2f

                        val newTopH = max(minSize, splitY - gap / 2f - topBox.top)
                        val newBottomT = splitY + gap / 2f
                        val newBottomH = max(minSize, bottomBox.top + bottomBox.height - newBottomT)
                        layouts[topKey] = topBox.copy(height = newTopH)
                        layouts[bottomKey] = bottomBox.copy(top = newBottomT, height = newBottomH)
                    }
                }
            }
        }
    }

    private fun drawAutoFittedText(
        canvas: Canvas,
        text: String,
        rect: RectF,
        textColor: Int,
        pageWidthPx: Int,
    ) {
        val cleanText = text
            .replace(Regex("""\s+([.,!?;:])"""), "$1")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanText.isEmpty()) return

        val availW = max(16, (rect.width() - 6f).toInt())
        val availH = max(14, (rect.height() - 4f).toInt())

        val isShort = cleanText.length <= 14
        val pageCap = (pageWidthPx * if (isShort) 0.032f else 0.025f).coerceIn(14f, 34f)
        val axisCap = min(rect.width(), rect.height()) * 0.34f
        val maxPx = max(9f, min(pageCap, axisCap))
        val minPx = 7.5f

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val words = cleanText.split(Regex("""\s+""")).filter { it.isNotEmpty() }

        fun allWordsFitWidth(paint: TextPaint): Boolean {
            for (word in words) {
                if (paint.measureText(word) > availW - 1f) return false
            }
            return true
        }

        fun buildLayout(sizePx: Float, lineMult: Float, allowHyphenation: Boolean): StaticLayout {
            textPaint.textSize = sizePx
            return StaticLayout.Builder
                .obtain(cleanText, 0, cleanText.length, textPaint, availW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, lineMult)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
                .setHyphenationFrequency(
                    if (allowHyphenation) Layout.HYPHENATION_FREQUENCY_NORMAL else Layout.HYPHENATION_FREQUENCY_NONE,
                )
                .build()
        }

        // 1º passe: busca a maior fonte onde TODAS as palavras cabem inteiras (nunca quebra "Aparenteme/nte"!).
        var low = minPx
        var high = maxPx
        var bestLayout: StaticLayout? = null

        repeat(11) {
            val mid = (low + high) / 2f
            textPaint.textSize = mid
            val wordsOk = allWordsFitWidth(textPaint)
            val candidate = if (wordsOk) buildLayout(mid, 1.08f, allowHyphenation = false) else null
            if (candidate != null && candidate.height <= availH) {
                bestLayout = candidate
                low = mid + 0.35f
            } else {
                high = mid - 0.35f
            }
        }

        // 2º passe (fallback para balões bem estreitos): espaçamento mais justo + hifenização real se precisar.
        val finalLayout = bestLayout ?: run {
            var fbLow = minPx
            var fbHigh = maxPx
            var fbBest: StaticLayout? = null
            repeat(10) {
                val mid = (fbLow + fbHigh) / 2f
                val candidate = buildLayout(mid, 1.03f, allowHyphenation = true)
                if (candidate.height <= availH) {
                    fbBest = candidate
                    fbLow = mid + 0.35f
                } else {
                    fbHigh = mid - 0.35f
                }
            }
            fbBest ?: buildLayout(minPx, 1.0f, allowHyphenation = true)
        }

        canvas.save()
        canvas.clipRect(rect)
        val dy = rect.top + max(0f, (rect.height() - finalLayout.height) / 2f)
        val dx = rect.left + max(0f, (rect.width() - availW) / 2f)
        canvas.translate(dx, dy)
        finalLayout.draw(canvas)
        canvas.restore()
    }

    private fun boxToPixelRect(box: NormalizedBox2D, workW: Int, workH: Int): PixelRect {
        val x = ((box.xmin / 1000f) * workW).roundToInt()
        val y = ((box.ymin / 1000f) * workH).roundToInt()
        val w = max(1, (((box.xmax - box.xmin) / 1000f) * workW).roundToInt())
        val h = max(1, (((box.ymax - box.ymin) / 1000f) * workH).roundToInt())
        return PixelRect(x, y, w, h)
    }

    private fun fallbackLayout(box: NormalizedBox2D): BubbleLayoutFraction = BubbleLayoutFraction(
        left = box.xmin / 1000f,
        top = box.ymin / 1000f,
        width = (box.xmax - box.xmin) / 1000f,
        height = (box.ymax - box.ymin) / 1000f,
        inpainted = false,
    )

    private fun parseHexColorSafe(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            fallback
        }
    }
}

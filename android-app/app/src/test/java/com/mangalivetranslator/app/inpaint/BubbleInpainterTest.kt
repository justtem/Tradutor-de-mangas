package com.mangalivetranslator.app.inpaint

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleInpainterTest {

    @Test
    fun computesBubbleMaskPreservingBlackOutline() {
        val w = 80
        val h = 80
        val white = (0xFF shl 24) or (0xFF shl 16) or (0xFF shl 8) or 0xFF
        val black = (0xFF shl 24)
        val gray = (0xFF shl 24) or (0x80 shl 16) or (0x80 shl 8) or 0x80

        val pixels = IntArray(w * h) { gray }
        // Desenha um balão branco (x=15..65, y=15..65) com contorno preto de 2px.
        for (y in 15..65) {
            for (x in 15..65) {
                val isBorder = x <= 16 || x >= 64 || y <= 16 || y >= 64
                pixels[y * w + x] = if (isBorder) black else white
            }
        }
        // Desenha "letras" pretas no meio do balão.
        for (y in 35..45) {
            for (x in 30..50) {
                pixels[y * w + x] = black
            }
        }

        val computed = BubbleInpainter.computeBubbleInteriorMask(
            pixels = pixels,
            cropWidth = w,
            cropHeight = h,
            targetBox = PixelRect(25, 25, 30, 30),
            bgColor = white,
        )

        assertNotNull(computed)
        val mask = computed!!.mask
        // Letras no interior devem estar marcadas para apagar (1).
        assertTrue(mask[40 * w + 40].toInt() == 1)
        // Contorno preto do balão deve ser preservado (0).
        assertTrue(mask[15 * w + 40].toInt() == 0)
        // Arte externa cinza deve ser preservada (0).
        assertTrue(mask[5 * w + 5].toInt() == 0)
    }

    @Test
    fun resolvesOverlappingLayoutsCleanly() {
        val layouts = mutableMapOf(
            0 to BubbleLayoutFraction(0.10f, 0.10f, 0.30f, 0.20f, true),
            1 to BubbleLayoutFraction(0.30f, 0.10f, 0.30f, 0.20f, true),
        )

        BubbleInpainter.resolveOverlappingLayouts(layouts)
        val a = layouts[0]!!
        val b = layouts[1]!!
        assertTrue(a.left + a.width <= b.left + 0.001f)
    }
}

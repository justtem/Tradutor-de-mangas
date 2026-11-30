package com.mangalivetranslator.app.translation

import com.mangalivetranslator.app.model.NormalizedBox2D
import com.mangalivetranslator.app.model.OcrBubble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterPipelineTest {

    @Test
    fun triggersNextChapterPrefetchAtFiftyPercentRead() {
        // 10 páginas: pág 0..3 = 10%..40% (não dispara); pág 4 = 50% (dispara!).
        assertFalse(ChapterPipeline.shouldTriggerNextChapterPrefetch(0, 10))
        assertFalse(ChapterPipeline.shouldTriggerNextChapterPrefetch(3, 10))
        assertTrue(ChapterPipeline.shouldTriggerNextChapterPrefetch(4, 10))
        assertTrue(ChapterPipeline.shouldTriggerNextChapterPrefetch(9, 10))
    }

    @Test
    fun handlesZeroOrSinglePageSafely() {
        assertFalse(ChapterPipeline.shouldTriggerNextChapterPrefetch(0, 0))
        assertTrue(ChapterPipeline.shouldTriggerNextChapterPrefetch(0, 1))
    }

    @Test
    fun splitsHeavyBubbleBatchesUnderLimit() {
        fun fakePage(idx: Int, bubbleCount: Int): BatchPageInput {
            val bubbles = (1..bubbleCount).map { id ->
                OcrBubble(id, NormalizedBox2D(10, 10, 50, 50), "hi $id", "#FFFFFF", "#111111")
            }
            return BatchPageInput(idx, bubbles)
        }

        // 10 páginas com 9 balões cada = 90 balões -> deve dividir em 3 sub-lotes (36, 36, 18).
        val pages = (0 until 10).map { fakePage(it, 9) }
        val split = ChapterPipeline.splitByBubbleLimit(pages, maxBubbles = 40)
        assertEquals(3, split.size)
        assertEquals(4, split[0].size)
        assertEquals(4, split[1].size)
        assertEquals(2, split[2].size)
    }
}

package com.mangalivetranslator.app.translation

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
}

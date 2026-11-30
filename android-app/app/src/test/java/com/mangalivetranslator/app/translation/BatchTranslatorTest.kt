package com.mangalivetranslator.app.translation

import com.mangalivetranslator.app.model.GlossaryEntry
import com.mangalivetranslator.app.model.NormalizedBox2D
import com.mangalivetranslator.app.model.OcrBubble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchTranslatorTest {

    @Test
    fun buildsPromptWithPagesAndGlossary() {
        val pages = listOf(
            BatchPageInput(
                pageIndex = 0,
                bubbles = listOf(
                    OcrBubble(1, NormalizedBox2D(100, 100, 200, 300), "Let's go!", "#FFFFFF", "#111111"),
                ),
            ),
            BatchPageInput(
                pageIndex = 1,
                bubbles = listOf(
                    OcrBubble(1, NormalizedBox2D(150, 200, 300, 400), "Watch out!", "#FFFFFF", "#111111"),
                ),
            ),
        )
        val prompt = BatchTranslator.buildBatchPrompt(
            pages = pages,
            mangaTitle = "Test Manga",
            sourceLanguage = "en",
            glossary = listOf(GlossaryEntry("Soul Society", "Sociedade das Almas")),
        )

        assertTrue(prompt.contains("Test Manga"))
        assertTrue(prompt.contains("Sociedade das Almas"))
        assertTrue(prompt.contains("0:1"))
        assertTrue(prompt.contains("1:1"))
    }

    @Test
    fun parsesFencedJsonResponse() {
        val raw = """
            ```json
            {
              "translations": {
                "0:1": "Vamos lá!",
                "1:1": "Cuidado!"
              },
              "glossary": [
                {"term": "Bankai", "translation": "Bankai"}
              ]
            }
            ```
        """.trimIndent()

        val (translations, glossary) = BatchTranslator.parseBatchResponseJson(raw)
        assertEquals("Vamos lá!", translations[0 to 1])
        assertEquals("Cuidado!", translations[1 to 1])
        assertEquals(1, glossary.size)
        assertEquals("Bankai", glossary[0].term)
    }
}

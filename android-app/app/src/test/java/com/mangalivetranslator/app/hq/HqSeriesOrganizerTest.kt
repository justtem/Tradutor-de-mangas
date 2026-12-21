package com.mangalivetranslator.app.hq

import com.mangalivetranslator.app.hq.data.HqSeriesOrganizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HqSeriesOrganizerTest {
    @Test
    fun extractsCleanSeriesTitlesFromRealDownloadNames() {
        assertEquals(
            "Absolute Batman",
            HqSeriesOrganizer.extractSeriesTitleFromFileName("Absolute Batman 001 (2024) 001.cbr"),
        )
        assertEquals(
            "AbsltBtm",
            HqSeriesOrganizer.extractSeriesTitleFromFileName("AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr"),
        )
        assertEquals(
            "Absolute Superman",
            HqSeriesOrganizer.extractSeriesTitleFromFileName("Absolute Superman #01 [2024][SoQuadrinhos].cbr"),
        )
        assertEquals(
            "O Espantoso Homem-Aranha",
            HqSeriesOrganizer.extractSeriesTitleFromFileName(
                "O Espantoso Homem-Aranha #01 (2025) (SóQuadrinhos).cbz",
            ),
        )
        assertEquals(
            "A Piada Mortal",
            HqSeriesOrganizer.extractSeriesTitleFromFileName("A Piada Mortal (1988).pdf"),
        )
    }

    @Test
    fun cleansOnlyDuplicateComicExtensions() {
        assertEquals(
            "AbsltBtm #002 (2024)(ZonaFantasma).cbr",
            HqSeriesOrganizer.cleanDuplicateComicExtension("AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr"),
        )
        assertEquals(
            "Spider #01.cbz",
            HqSeriesOrganizer.cleanDuplicateComicExtension("Spider #01.cbz.cbz.cbz"),
        )
        assertEquals(
            "Absolute Batman 001 (2024) 001.cbr",
            HqSeriesOrganizer.cleanDuplicateComicExtension("Absolute Batman 001 (2024) 001.cbr"),
        )
    }

    @Test
    fun matchesScanlationAbbreviationsAndAvoidsFalsePositives() {
        assertTrue(HqSeriesOrganizer.isSmartAbbreviationMatch("AbsltBtm", "Absolute Batman"))
        assertFalse(HqSeriesOrganizer.isSmartAbbreviationMatch("AbsltBtm", "Absolute Superman"))
        assertFalse(HqSeriesOrganizer.isSmartAbbreviationMatch("Batman", "Superman"))
        assertFalse(HqSeriesOrganizer.isSmartAbbreviationMatch("Bat", "Absolute Batman"))
    }

    @Test
    fun buildsKnownPoolAndResolvesBatchWithAbbreviationAndAliases() {
        val batchTitles = listOf(
            "AbsltBtm",
            "Absolute Batman",
            "Absolute Superman",
            "O Espantoso Homem-Aranha",
        )
        val pool = HqSeriesOrganizer.buildKnownFolderPool(
            existingSubdirs = emptyList(),
            batchTitles = batchTitles,
            aliases = emptyMap(),
        )

        assertTrue(pool.contains("Absolute Batman"))
        assertFalse("AbsltBtm não deve virar pasta separada quando Absolute Batman existe no lote", pool.contains("AbsltBtm"))

        assertEquals(
            "Absolute Batman",
            HqSeriesOrganizer.resolveTargetSeriesFolderName("AbsltBtm", pool, emptyMap()),
        )
        assertEquals(
            "Absolute Superman",
            HqSeriesOrganizer.resolveTargetSeriesFolderName("Absolute Superman", pool, emptyMap()),
        )
        assertEquals(
            "O Espantoso Homem-Aranha",
            HqSeriesOrganizer.resolveTargetSeriesFolderName("O Espantoso Homem-Aranha", pool, emptyMap()),
        )

        // Alias persistido vence sobre tudo
        val aliases = mapOf("absltbtm" to "Batman Absoluto")
        assertEquals(
            "Batman Absoluto",
            HqSeriesOrganizer.resolveTargetSeriesFolderName("AbsltBtm", pool, aliases),
        )
    }
}

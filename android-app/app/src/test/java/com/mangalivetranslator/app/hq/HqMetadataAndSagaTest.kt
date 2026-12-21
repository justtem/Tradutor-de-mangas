package com.mangalivetranslator.app.hq

import com.mangalivetranslator.app.hq.archive.HqComicInfoReader
import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import com.mangalivetranslator.app.hq.data.HqSeriesOrganizer
import com.mangalivetranslator.app.hq.metadata.HqMetadataService
import com.mangalivetranslator.app.hq.metadata.HqTitleTranslator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HqMetadataAndSagaTest {

    @Test
    fun `agrupa sagas crossover Legado do Demonio e ordena 01 a 15 corretamente`() {
        val files = listOf(
            "Shadow of the Bat 53 - Legado do Demônio 01 de 15.cbr" to 1.0,
            "Batman 533 - Legado do Demônio 02 de 15.cbr" to 2.0,
            "Detective Comics 700 - Legado do Demônio 03 de 15.cbr" to 3.0,
            "Mulher Gato 36 - Legado do Demônio 04 de 15.cbr" to 4.0,
            "Robin 32 - Legado do Demônio 05 de 15.cbr" to 5.0,
            "Bane.do.Demônio.00.de.04.Legado.do.Demônio.11.de.15.cbr" to 11.0,
            "Bane.do.Demônio.04.de.04.Legado.do.Demônio.15.de.15.cbr" to 15.0,
        )

        for ((fileName, expectedIssue) in files) {
            assertEquals("Legado do Demônio", HqSeriesOrganizer.extractSeriesTitleFromFileName(fileName))
            assertEquals(expectedIssue, HqNaturalSort.extractIssueNumber(fileName))
        }
    }

    @Test
    fun `extrai ano de publicacao e traduz titulos PT-BR para EN`() {
        assertEquals(2024, HqNaturalSort.extractComicYear("Absolute Batman 001 (2024) 001.cbr"))
        assertEquals(2024, HqNaturalSort.extractComicYear("Absolute Superman #01 [2024][SoQuadrinhos].cbr"))
        assertEquals(2025, HqNaturalSort.extractComicYear("O Espantoso Homem-Aranha #01 (2025) (SóQuadrinhos).cbz"))
        assertNull(HqNaturalSort.extractComicYear("Batman - Veneno.cbr"))

        assertEquals("The Amazing Spider-Man", HqTitleTranslator.lookupCuratedTranslation("O Espantoso Homem-Aranha"))
        assertEquals("Batman: Legacy", HqTitleTranslator.lookupCuratedTranslation("Legado do Demônio"))
        assertEquals("Batman: The Killing Joke", HqTitleTranslator.lookupCuratedTranslation("Batman - A Piada Mortal"))
    }

    @Test
    fun `desambigua fases do Homem-Aranha pelo ano no Metron`() {
        val score2025 = HqMetadataService.scoreCandidate(
            queryTitle = "The Amazing Spider-Man",
            targetYear = 2025,
            localIssueCount = 16,
            candidateName = "The Amazing Spider-Man",
            candidateYear = 2025,
            candidateIssueCount = 20,
        )
        val score2022 = HqMetadataService.scoreCandidate(
            queryTitle = "The Amazing Spider-Man",
            targetYear = 2025,
            localIssueCount = 16,
            candidateName = "The Amazing Spider-Man",
            candidateYear = 2022,
            candidateIssueCount = 70,
        )
        val score1963 = HqMetadataService.scoreCandidate(
            queryTitle = "The Amazing Spider-Man",
            targetYear = 2025,
            localIssueCount = 16,
            candidateName = "The Amazing Spider-Man",
            candidateYear = 1963,
            candidateIssueCount = 441,
        )

        assertTrue(score2025 >= 95)
        assertTrue(score2025 - score2022 >= 20)
        assertTrue(score2025 - score1963 >= 40)
    }

    @Test
    fun `aplica allowlist estrita anti-SSRF e parser seguro de ComicInfo`() {
        assertTrue(HqMetadataService.isAllowedRemoteImageUrl("https://static.metron.cloud/media/issue/1.jpg"))
        assertTrue(HqMetadataService.isAllowedRemoteImageUrl("https://static.wikia.nocookie.net/dc/logo.png"))
        assertTrue(HqMetadataService.isAllowedRemoteImageUrl("https://upload.wikimedia.org/wikipedia/commons/a/a1/Logo.png"))
        assertFalse(HqMetadataService.isAllowedRemoteImageUrl("http://static.metron.cloud/media/1.jpg"))
        assertFalse(HqMetadataService.isAllowedRemoteImageUrl("https://127.0.0.1/secret"))
        assertFalse(HqMetadataService.isAllowedRemoteImageUrl("https://evil.example.com/a.jpg"))

        val xml = """
            <ComicInfo>
              <Series>The Amazing Spider-Man</Series>
              <Volume>7</Volume>
              <Year>2025</Year>
              <Publisher>Marvel &amp; Comics</Publisher>
            </ComicInfo>
        """.trimIndent()
        val parsed = HqComicInfoReader.parseXml(xml)
        assertEquals("The Amazing Spider-Man", parsed?.series)
        assertEquals(7, parsed?.volume)
        assertEquals(2025, parsed?.year)
        assertEquals("Marvel & Comics", parsed?.publisher)
    }
}

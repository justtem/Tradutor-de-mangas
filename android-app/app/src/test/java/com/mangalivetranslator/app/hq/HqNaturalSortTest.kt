package com.mangalivetranslator.app.hq

import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import org.junit.Assert.assertEquals
import org.junit.Test

class HqNaturalSortTest {
    @Test
    fun sortsComicPagesNaturally() {
        val pages = listOf(
            "Absolute Batman 002 (2025) 010.jpg",
            "Absolute Batman 002 (2025) 001b.jpg",
            "Absolute Batman 002 (2025) 003.jpg",
            "Absolute Batman 002 (2025) 001.jpg",
            "Absolute Batman 002 (2025) 001a.jpg",
        )
        val sorted = pages.sortedWith(HqNaturalSort::naturalCompare)
        assertEquals(
            listOf(
                "Absolute Batman 002 (2025) 001.jpg",
                "Absolute Batman 002 (2025) 001a.jpg",
                "Absolute Batman 002 (2025) 001b.jpg",
                "Absolute Batman 002 (2025) 003.jpg",
                "Absolute Batman 002 (2025) 010.jpg",
            ),
            sorted,
        )
    }

    @Test
    fun cleansDuplicateExtensionsAndSortsIssues() {
        assertEquals(
            "AbsltBtm #002 (2024)(ZonaFantasma)",
            HqNaturalSort.cleanIssueDisplayTitle("AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr"),
        )

        val names = listOf(
            "AbsltBtm #024 (2026)(ZonaFantasma).cbr",
            "AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr",
            "Absolute Batman 001 (2024) 001.cbr",
            "AbsltBtm #010 (2025)(ZonaFantasma).cbr",
        )
        val sorted = names.sortedWith { a, b ->
            HqNaturalSort.compareIssues(
                HqNaturalSort.extractIssueNumber(a),
                HqNaturalSort.cleanIssueDisplayTitle(a),
                a,
                HqNaturalSort.extractIssueNumber(b),
                HqNaturalSort.cleanIssueDisplayTitle(b),
                b,
            )
        }
        assertEquals(
            listOf(
                "Absolute Batman 001 (2024) 001.cbr",
                "AbsltBtm #002 (2024)(ZonaFantasma).cbr.cbr",
                "AbsltBtm #010 (2025)(ZonaFantasma).cbr",
                "AbsltBtm #024 (2026)(ZonaFantasma).cbr",
            ),
            sorted,
        )
    }
}

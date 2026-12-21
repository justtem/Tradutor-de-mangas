package com.mangalivetranslator.app.hq.data

import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import java.text.Normalizer
import java.util.Locale

/**
 * Organizador inteligente de séries para a Pasta Central de HQs no Android.
 * Espelha exatamente as regras do HQ Reader Windows:
 * - Limpa extensões duplicadas (.cbr.cbr -> .cbr) preservando o nome original.
 * - Extrai título limpo da série removendo tags (2024), [Scan], #001 e números finais.
 * - Detecta abreviações de scanlation (ex.: AbsltBtm -> Absolute Batman).
 * - Consulta apelidos persistidos (hq_series_aliases) para lembrar fusões e renomeações.
 */
object HqSeriesOrganizer {
    private val COMBINING_MARKS_RE = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val NON_ALNUM_RUN_RE = Regex("""[^a-z0-9]+""")
    private val NON_ALNUM_RE = Regex("""[^a-z0-9]""")
    private val INVALID_FS_CHARS_RE = Regex("""[<>:"/\\|?*\u0000-\u001f]""")
    private val MULTI_SPACE_RE = Regex("""\s+""")
    private val TRAILING_DOT_SPACE_RE = Regex("""[. ]+$""")
    private val DUP_EXT_RE = Regex("""\.(cbr|cbz|pdf)(\.\1)+$""", RegexOption.IGNORE_CASE)
    private val PAREN_OR_BRACKET_RE = Regex("""\([^)]*\)|\[[^\]]*]""")
    private val EXPLICIT_ISSUE_TAIL_RE = Regex(
        """\s*(?:#|(?:^|[\s._-])(?:no|num|issue|ed|edicao|edição|cap|ch|chapter|vol|livro|book|parte|part)\.?\s*)0*\d{1,4}(?:\.\d+)?(?:\b.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_NUMBER_RE = Regex("""[\s._-]+0*\d{1,4}(?:\.\d+)?(?:\s+0*\d{1,4})*$""")
    private val TRAILING_PUNCT_RE = Regex("""[\s._\-–—:|]+$""")

    fun normalizeLookupKey(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val noDiacritics = COMBINING_MARKS_RE.replace(decomposed, "")
        return NON_ALNUM_RUN_RE.replace(noDiacritics.lowercase(Locale.ROOT), " ").trim()
    }

    fun compactAlnum(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val noDiacritics = COMBINING_MARKS_RE.replace(decomposed, "")
        return NON_ALNUM_RE.replace(noDiacritics.lowercase(Locale.ROOT), "")
    }

    fun sanitizeFolderName(raw: String): String {
        val cleaned = TRAILING_DOT_SPACE_RE.replace(
            MULTI_SPACE_RE.replace(INVALID_FS_CHARS_RE.replace(raw, " "), " "),
            "",
        ).trim()
        return cleaned.ifEmpty { "HQs Avulsas" }
    }

    fun cleanDuplicateComicExtension(fileName: String): String {
        var out = fileName.trim()
        while (DUP_EXT_RE.containsMatchIn(out)) {
            out = DUP_EXT_RE.replace(out, ".$1")
        }
        return out
    }

    fun extractSeriesTitleFromFileName(fileName: String): String {
        var base = HqNaturalSort.cleanIssueDisplayTitle(fileName)
        base = PAREN_OR_BRACKET_RE.replace(base, " ")
        base = EXPLICIT_ISSUE_TAIL_RE.replace(base, "")

        var prev = ""
        while (prev != base) {
            prev = base
            base = TRAILING_NUMBER_RE.replace(base, "")
        }

        base = MULTI_SPACE_RE.replace(TRAILING_PUNCT_RE.replace(base, ""), " ").trim()
        if (base.isEmpty()) {
            base = HqNaturalSort.cleanIssueDisplayTitle(fileName)
        }
        return sanitizeFolderName(base)
    }

    fun isSmartAbbreviationMatch(shortTitle: String, fullTitle: String): Boolean {
        val shortCompact = compactAlnum(shortTitle)
        val fullCompact = compactAlnum(fullTitle)

        if (shortCompact.length < 4 || fullCompact.length <= shortCompact.length + 2) {
            return false
        }
        val maxLen = kotlin.math.ceil(fullCompact.length * 0.78).toInt()
        if (shortCompact.length > maxLen) {
            return false
        }
        if (shortCompact[0] != fullCompact[0]) {
            return false
        }

        var fi = 0
        for (si in shortCompact.indices) {
            val ch = shortCompact[si]
            var found = false
            while (fi < fullCompact.length) {
                if (fullCompact[fi] == ch) {
                    found = true
                    fi += 1
                    break
                }
                fi += 1
            }
            if (!found) return false
        }

        val fullWords = normalizeLookupKey(fullTitle)
            .split(' ')
            .filter { it.length >= 3 }
        if (fullWords.size >= 2) {
            var pos = 0
            for (word in fullWords) {
                val idx = shortCompact.indexOf(word[0], startIndex = pos)
                if (idx == -1) return false
                pos = idx + 1
            }
        }

        return true
    }

    /**
     * Constrói o conjunto de pastas conhecidas combinando subpastas existentes + títulos do lote
     * (ordenados do mais longo para o mais curto), impedindo que abreviações como "AbsltBtm"
     * entrem como pasta independente quando "Absolute Batman" já está presente.
     */
    fun buildKnownFolderPool(
        existingSubdirs: Collection<String>,
        batchTitles: Collection<String>,
        aliases: Map<String, String>,
    ): List<String> {
        val knownMap = LinkedHashMap<String, String>()
        for (dirName in existingSubdirs) {
            val clean = sanitizeFolderName(dirName)
            knownMap.putIfAbsent(normalizeLookupKey(clean), clean)
        }

        val sortedBatch = batchTitles
            .map { sanitizeFolderName(it) }
            .distinct()
            .sortedByDescending { it.length }

        for (title in sortedBatch) {
            val norm = normalizeLookupKey(title)
            val compact = compactAlnum(title)
            if (aliases.containsKey(norm) || aliases.containsKey(compact) || knownMap.containsKey(norm)) {
                continue
            }
            if (knownMap.values.any { existing -> isSmartAbbreviationMatch(title, existing) }) {
                continue
            }
            knownMap[norm] = title
        }

        return knownMap.values.toList()
    }

    fun resolveTargetSeriesFolderName(
        rawSeriesTitle: String,
        knownFolders: Collection<String>,
        aliases: Map<String, String>,
    ): String {
        val cleanTitle = sanitizeFolderName(rawSeriesTitle)
        val normKey = normalizeLookupKey(cleanTitle)
        val compactKey = compactAlnum(cleanTitle)

        // 1. Alias explícito persistido
        val directAlias = aliases[normKey] ?: aliases[compactKey]
        if (!directAlias.isNullOrBlank()) {
            return sanitizeFolderName(directAlias)
        }

        // 2. Correspondência exata (sem acento/caixa)
        for (folder in knownFolders) {
            if (normalizeLookupKey(folder) == normKey || compactAlnum(folder) == compactKey) {
                return sanitizeFolderName(folder)
            }
        }

        // 3. Match inteligente de abreviação (somente quando há alvo único e inequívoco)
        val abbrevMatches = knownFolders
            .filter { folder -> isSmartAbbreviationMatch(cleanTitle, folder) }
            .sortedByDescending { it.length }

        if (abbrevMatches.size == 1) {
            return sanitizeFolderName(abbrevMatches.first())
        }

        return cleanTitle
    }
}

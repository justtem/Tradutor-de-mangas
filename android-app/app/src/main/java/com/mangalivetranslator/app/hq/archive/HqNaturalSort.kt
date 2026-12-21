package com.mangalivetranslator.app.hq.archive

import java.util.Locale

object HqNaturalSort {
    private val TOKEN_RE = Regex("""(\d+|\D+)""")
    private val TRAILING_EXT_RE = Regex("""\.(cbr|cbz|pdf|rar|zip)$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_RE = Regex("""\s+""")
    private val EXPLICIT_ISSUE_RE = Regex(
        """(?:#|(?:^|[\s._-])(?:no|num|issue|ed|edicao|edição|cap|ch|chapter|vol)\.?\s*)0*(\d{1,4}(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val PAREN_TAG_RE = Regex("""\([^)]*\)""")
    private val BRACKET_TAG_RE = Regex("""\[[^\]]*]""")
    private val STANDALONE_NUM_RE = Regex("""(?:^|[\s._-])0*(\d{1,4}(?:\.\d+)?)(?=$|[\s._-])""")

    private data class Token(
        val isNumber: Boolean,
        val numValue: Long,
        val text: String,
    )

    private fun tokenize(input: String): List<Token> =
        TOKEN_RE.findAll(input).map { match ->
            val raw = match.value
            val isDigits = raw.all { it in '0'..'9' }
            if (isDigits) {
                Token(
                    isNumber = true,
                    numValue = raw.toLongOrNull() ?: Long.MAX_VALUE,
                    text = raw,
                )
            } else {
                Token(
                    isNumber = false,
                    numValue = 0L,
                    text = raw.lowercase(Locale.ROOT),
                )
            }
        }.toList()

    fun naturalCompare(a: String, b: String): Int {
        val ta = tokenize(a)
        val tb = tokenize(b)
        val len = minOf(ta.size, tb.size)

        for (i in 0 until len) {
            val pa = ta[i]
            val pb = tb[i]
            if (pa.isNumber && pb.isNumber) {
                if (pa.numValue != pb.numValue) {
                    return pa.numValue.compareTo(pb.numValue)
                }
                if (pa.text.length != pb.text.length) {
                    return pa.text.length.compareTo(pb.text.length)
                }
            } else if (pa.text != pb.text) {
                return pa.text.compareTo(pb.text)
            }
        }
        return ta.size.compareTo(tb.size)
    }

    fun cleanIssueDisplayTitle(fileName: String): String {
        var cleaned = fileName.trim()
        while (TRAILING_EXT_RE.containsMatchIn(cleaned)) {
            cleaned = TRAILING_EXT_RE.replace(cleaned, "")
        }
        cleaned = MULTI_SPACE_RE.replace(cleaned, " ").trim()
        return cleaned.ifEmpty { fileName }
    }

    private fun isLikelyYear(value: Double): Boolean =
        value == value.toInt().toDouble() && value >= 1930.0 && value <= 2099.0

    fun extractIssueNumber(fileName: String): Double? {
        val base = cleanIssueDisplayTitle(fileName)

        val explicit = EXPLICIT_ISSUE_RE.find(base)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        if (explicit != null && explicit.isFinite()) {
            return explicit
        }

        val withoutTags = BRACKET_TAG_RE.replace(PAREN_TAG_RE.replace(base, " "), " ")
        for (match in STANDALONE_NUM_RE.findAll(withoutTags)) {
            val value = match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: continue
            if (value.isFinite() && !isLikelyYear(value)) {
                return value
            }
        }
        return null
    }

    fun compareIssues(
        numA: Double?,
        titleA: String,
        fileA: String,
        numB: Double?,
        titleB: String,
        fileB: String,
    ): Int {
        if (numA != null && numB != null) {
            val cmp = numA.compareTo(numB)
            if (cmp != 0) return cmp
        } else if (numA != null) {
            return -1
        } else if (numB != null) {
            return 1
        }

        val titleCmp = naturalCompare(titleA, titleB)
        if (titleCmp != 0) return titleCmp
        return naturalCompare(fileA, fileB)
    }
}

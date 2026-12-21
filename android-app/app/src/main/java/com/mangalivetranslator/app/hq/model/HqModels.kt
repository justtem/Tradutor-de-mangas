package com.mangalivetranslator.app.hq.model

enum class HqComicFormat(val id: String, val badgeLabel: String) {
    RAR5("rar5", "CBR"),
    RAR4("rar4", "CBR"),
    ZIP("zip", "CBZ"),
    PDF("pdf", "PDF"),
    ;

    companion object {
        fun fromId(raw: String?): HqComicFormat =
            entries.firstOrNull { it.id == raw } ?: ZIP
    }
}

enum class HqReadingMode(val id: String, val label: String) {
    VERTICAL("vertical", "Contínuo"),
    SINGLE("single", "Única"),
    DOUBLE("double", "Dupla"),
    ;

    companion object {
        fun fromId(raw: String?): HqReadingMode =
            entries.firstOrNull { it.id == raw } ?: VERTICAL
    }
}

enum class HqFitMode(val id: String, val label: String) {
    HEIGHT("height", "Altura"),
    WIDTH("width", "Largura"),
    ORIGINAL("original", "Original"),
    ;

    companion object {
        fun fromId(raw: String?): HqFitMode =
            entries.firstOrNull { it.id == raw } ?: WIDTH
    }
}

enum class HqReadingDirection(val id: String, val shortLabel: String) {
    LTR("ltr", "E → D"),
    RTL("rtl", "D → E"),
    ;

    companion object {
        fun fromId(raw: String?): HqReadingDirection =
            entries.firstOrNull { it.id == raw } ?: LTR
    }
}

enum class HqMetadataMatchStatus(val id: String) {
    MATCHED("matched"),
    PENDING("pending"),
    NOT_FOUND("not_found"),
    ;

    companion object {
        fun fromId(raw: String?): HqMetadataMatchStatus =
            entries.firstOrNull { it.id == raw } ?: MATCHED
    }
}

data class HqSeriesMetadata(
    val provider: String,
    val matchStatus: HqMetadataMatchStatus,
    val externalSeriesId: Int?,
    val canonicalTitle: String,
    val volume: Int?,
    val yearBegan: Int?,
    val publisher: String?,
    val description: String?,
    val coverCachePath: String?,
    val logoCachePath: String?,
    val locked: Boolean,
    val updatedAtMs: Long,
)

data class HqMetronCandidate(
    val externalSeriesId: Int,
    val name: String,
    val volume: Int?,
    val yearBegan: Int?,
    val publisher: String?,
    val issueCount: Int?,
    val description: String?,
    val previewCoverUrl: String?,
    val confidenceScore: Int,
)

data class HqSeriesSummary(
    val id: String,
    val title: String,
    val folderUri: String,
    val detectedYear: Int? = null,
    val coverComicId: String?,
    val coverFormat: HqComicFormat?,
    val issueCount: Int,
    val completedCount: Int,
    val inProgressCount: Int,
    val updatedAtMs: Long,
    val metadata: HqSeriesMetadata? = null,
)

data class HqComicIssue(
    val id: String,
    val seriesId: String,
    val seriesTitle: String,
    val documentUri: String,
    val fileName: String,
    val displayTitle: String,
    val issueNumber: Double?,
    val format: HqComicFormat,
    val pageCount: Int,
    val fileSize: Long,
    val mtimeMs: Long,
    val lastPageIndex: Int,
    val completed: Boolean,
    val progressUpdatedAtMs: Long?,
)

data class HqReadingHistoryItem(
    val comicId: String,
    val seriesId: String,
    val seriesTitle: String,
    val issueTitle: String,
    val format: HqComicFormat,
    val lastPageIndex: Int,
    val totalPages: Int,
    val completed: Boolean,
    val updatedAtMs: Long,
    val publisher: String? = null,
    val yearBegan: Int? = null,
)

data class HqReaderSettings(
    val centralFolderUri: String = "",
    val centralFolderLabel: String = "",
    val autoOrganizeCentral: Boolean = true,
    val readingMode: HqReadingMode = HqReadingMode.VERTICAL,
    val fitMode: HqFitMode = HqFitMode.WIDTH,
    val direction: HqReadingDirection = HqReadingDirection.LTR,
    val dimLevel: Float = 0f,
    val doublePageCoverAlone: Boolean = true,
    val lockPortrait: Boolean = true,
    val cacheLimitMb: Int = 512,
)

data class HqCacheStats(
    val pagesCacheBytes: Long,
    val pagesCacheFiles: Int,
    val coversCacheBytes: Long,
    val coversCacheFiles: Int,
    val dbBytes: Long,
) {
    val totalBytes: Long
        get() = pagesCacheBytes + coversCacheBytes + dbBytes
}

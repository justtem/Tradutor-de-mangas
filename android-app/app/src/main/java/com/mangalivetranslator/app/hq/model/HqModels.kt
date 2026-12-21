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

data class HqSeriesSummary(
    val id: String,
    val title: String,
    val folderUri: String,
    val coverComicId: String?,
    val coverFormat: HqComicFormat?,
    val issueCount: Int,
    val completedCount: Int,
    val inProgressCount: Int,
    val updatedAtMs: Long,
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

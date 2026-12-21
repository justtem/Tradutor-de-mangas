package com.mangalivetranslator.app.hq.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqMetadataMatchStatus
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
import com.mangalivetranslator.app.hq.model.HqSeriesMetadata
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import java.security.MessageDigest

data class ExistingComicMeta(
    val fileSize: Long,
    val mtimeMs: Long,
    val format: HqComicFormat,
    val pageCount: Int,
)

data class HqRawProgress(
    val lastPageIndex: Int,
    val totalPages: Int,
    val completed: Boolean,
)

/**
 * Banco SQLite isolado (hq_reader.db) com queries 100% parametrizadas.
 * Não altera nem interfere no banco manga_live.db do tradutor de mangás.
 */
class HqLocalDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    private val appContext = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE hq_series (
                id TEXT PRIMARY KEY,
                folder_uri TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                detected_year INTEGER,
                cover_comic_id TEXT,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hq_series_metadata (
                series_id TEXT PRIMARY KEY REFERENCES hq_series(id) ON DELETE CASCADE,
                provider TEXT NOT NULL,
                match_status TEXT NOT NULL DEFAULT 'matched',
                external_series_id INTEGER,
                canonical_title TEXT NOT NULL,
                volume INTEGER,
                year_began INTEGER,
                publisher TEXT,
                description TEXT,
                cover_cache_path TEXT,
                logo_cache_path TEXT,
                locked INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE hq_comics (
                id TEXT PRIMARY KEY,
                series_id TEXT NOT NULL REFERENCES hq_series(id) ON DELETE CASCADE,
                document_uri TEXT NOT NULL UNIQUE,
                file_name TEXT NOT NULL,
                display_title TEXT NOT NULL,
                issue_number REAL,
                format TEXT NOT NULL,
                page_count INTEGER NOT NULL DEFAULT 0,
                file_size INTEGER NOT NULL,
                mtime_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE hq_progress (
                comic_id TEXT PRIMARY KEY REFERENCES hq_comics(id) ON DELETE CASCADE,
                series_id TEXT NOT NULL REFERENCES hq_series(id) ON DELETE CASCADE,
                last_page_index INTEGER NOT NULL DEFAULT 0,
                total_pages INTEGER NOT NULL DEFAULT 0,
                completed INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hq_series_aliases (
                alias_key TEXT PRIMARY KEY,
                target_name TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL("CREATE INDEX idx_hq_comics_series ON hq_comics(series_id)")
        db.execSQL("CREATE INDEX idx_hq_progress_updated ON hq_progress(updated_at_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS hq_series_aliases (
                    alias_key TEXT PRIMARY KEY,
                    target_name TEXT NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE hq_series ADD COLUMN detected_year INTEGER") }
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS hq_series_metadata (
                    series_id TEXT PRIMARY KEY REFERENCES hq_series(id) ON DELETE CASCADE,
                    provider TEXT NOT NULL,
                    match_status TEXT NOT NULL DEFAULT 'matched',
                    external_series_id INTEGER,
                    canonical_title TEXT NOT NULL,
                    volume INTEGER,
                    year_began INTEGER,
                    publisher TEXT,
                    description TEXT,
                    cover_cache_path TEXT,
                    logo_cache_path TEXT,
                    locked INTEGER NOT NULL DEFAULT 0,
                    updated_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
    }

    fun getSeriesAliases(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        readableDatabase.query(
            "hq_series_aliases",
            arrayOf("alias_key", "target_name"),
            null,
            null,
            null,
            null,
            null,
        ).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1)
            }
        }
        return map
    }

    fun saveSeriesAlias(aliasKey: String, targetName: String) {
        val trimmedKey = aliasKey.trim()
        val trimmedTarget = targetName.trim()
        if (trimmedKey.isEmpty() || trimmedTarget.isEmpty()) return
        val values = ContentValues().apply {
            put("alias_key", trimmedKey)
            put("target_name", trimmedTarget)
            put("updated_at_ms", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "hq_series_aliases",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getRawProgress(comicId: String): HqRawProgress? {
        readableDatabase.query(
            "hq_progress",
            arrayOf("last_page_index", "total_pages", "completed"),
            "comic_id = ?",
            arrayOf(comicId),
            null,
            null,
            null,
            "1",
        ).use { c ->
            if (!c.moveToFirst()) return null
            return HqRawProgress(
                lastPageIndex = c.getInt(0),
                totalPages = c.getInt(1),
                completed = c.getInt(2) == 1,
            )
        }
    }

    fun upsertSeries(
        id: String,
        folderUri: String,
        title: String,
        detectedYear: Int? = null,
        coverComicId: String?,
        updatedAtMs: Long,
    ) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("id", id)
            put("folder_uri", folderUri)
            put("title", title)
            if (detectedYear != null) put("detected_year", detectedYear) else putNull("detected_year")
            put("cover_comic_id", coverComicId)
            put("updated_at_ms", updatedAtMs)
        }
        val updated = db.update("hq_series", values, "id = ?", arrayOf(id))
        if (updated == 0) {
            db.insertWithOnConflict("hq_series", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun upsertSeriesMetadata(seriesId: String, meta: HqSeriesMetadata) {
        val values = ContentValues().apply {
            put("series_id", seriesId)
            put("provider", meta.provider)
            put("match_status", meta.matchStatus.id)
            if (meta.externalSeriesId != null) put("external_series_id", meta.externalSeriesId) else putNull("external_series_id")
            put("canonical_title", meta.canonicalTitle)
            if (meta.volume != null) put("volume", meta.volume) else putNull("volume")
            if (meta.yearBegan != null) put("year_began", meta.yearBegan) else putNull("year_began")
            if (meta.publisher != null) put("publisher", meta.publisher) else putNull("publisher")
            if (meta.description != null) put("description", meta.description) else putNull("description")
            if (meta.coverCachePath != null) put("cover_cache_path", meta.coverCachePath) else putNull("cover_cache_path")
            if (meta.logoCachePath != null) put("logo_cache_path", meta.logoCachePath) else putNull("logo_cache_path")
            put("locked", if (meta.locked) 1 else 0)
            put("updated_at_ms", meta.updatedAtMs)
        }
        writableDatabase.insertWithOnConflict(
            "hq_series_metadata",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getSeriesMetadata(seriesId: String): HqSeriesMetadata? {
        readableDatabase.query(
            "hq_series_metadata",
            arrayOf(
                "provider",
                "match_status",
                "external_series_id",
                "canonical_title",
                "volume",
                "year_began",
                "publisher",
                "description",
                "cover_cache_path",
                "logo_cache_path",
                "locked",
                "updated_at_ms",
            ),
            "series_id = ?",
            arrayOf(seriesId),
            null,
            null,
            null,
            "1",
        ).use { c ->
            if (!c.moveToFirst()) return null
            return HqSeriesMetadata(
                provider = c.getString(0),
                matchStatus = HqMetadataMatchStatus.fromId(c.getString(1)),
                externalSeriesId = if (c.isNull(2)) null else c.getInt(2),
                canonicalTitle = c.getString(3),
                volume = if (c.isNull(4)) null else c.getInt(4),
                yearBegan = if (c.isNull(5)) null else c.getInt(5),
                publisher = if (c.isNull(6)) null else c.getString(6),
                description = if (c.isNull(7)) null else c.getString(7),
                coverCachePath = if (c.isNull(8)) null else c.getString(8),
                logoCachePath = if (c.isNull(9)) null else c.getString(9),
                locked = c.getInt(10) == 1,
                updatedAtMs = c.getLong(11),
            )
        }
    }

    fun findSeriesIdsByExternalId(externalSeriesId: Int): List<String> {
        val ids = mutableListOf<String>()
        readableDatabase.query(
            "hq_series_metadata",
            arrayOf("series_id"),
            "external_series_id = ? AND match_status = ?",
            arrayOf(externalSeriesId.toString(), HqMetadataMatchStatus.MATCHED.id),
            null,
            null,
            null,
        ).use { c ->
            while (c.moveToNext()) {
                ids.add(c.getString(0))
            }
        }
        return ids
    }

    fun upsertComic(
        id: String,
        seriesId: String,
        documentUri: String,
        fileName: String,
        displayTitle: String,
        issueNumber: Double?,
        format: HqComicFormat,
        pageCount: Int,
        fileSize: Long,
        mtimeMs: Long,
    ) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("id", id)
            put("series_id", seriesId)
            put("document_uri", documentUri)
            put("file_name", fileName)
            put("display_title", displayTitle)
            if (issueNumber != null) put("issue_number", issueNumber) else putNull("issue_number")
            put("format", format.id)
            put("page_count", pageCount)
            put("file_size", fileSize)
            put("mtime_ms", mtimeMs)
        }
        val updated = db.update("hq_comics", values, "id = ?", arrayOf(id))
        if (updated == 0) {
            db.insertWithOnConflict("hq_comics", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun getExistingComicMetaBySeries(seriesId: String): Map<String, ExistingComicMeta> {
        val map = mutableMapOf<String, ExistingComicMeta>()
        readableDatabase.query(
            "hq_comics",
            arrayOf("id", "file_size", "mtime_ms", "format", "page_count"),
            "series_id = ?",
            arrayOf(seriesId),
            null,
            null,
            null,
        ).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = ExistingComicMeta(
                    fileSize = c.getLong(1),
                    mtimeMs = c.getLong(2),
                    format = HqComicFormat.fromId(c.getString(3)),
                    pageCount = c.getInt(4),
                )
            }
        }
        return map
    }

    fun pruneSeries(validSeriesIds: Set<String>) {
        val db = writableDatabase
        val existing = mutableListOf<String>()
        db.query("hq_series", arrayOf("id"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) existing.add(c.getString(0))
        }
        for (id in existing) {
            if (id !in validSeriesIds) {
                db.delete("hq_series", "id = ?", arrayOf(id))
            }
        }
    }

    fun pruneComicsForSeries(seriesId: String, validComicIds: Set<String>) {
        val db = writableDatabase
        val existing = mutableListOf<String>()
        db.query("hq_comics", arrayOf("id"), "series_id = ?", arrayOf(seriesId), null, null, null).use { c ->
            while (c.moveToNext()) existing.add(c.getString(0))
        }
        for (id in existing) {
            if (id !in validComicIds) {
                db.delete("hq_comics", "id = ?", arrayOf(id))
            }
        }
    }

    fun updateComicPageCount(comicId: String, pageCount: Int) {
        val db = writableDatabase
        val cv = ContentValues().apply { put("page_count", pageCount) }
        db.update("hq_comics", cv, "id = ?", arrayOf(comicId))

        val pcv = ContentValues().apply { put("total_pages", pageCount) }
        db.update("hq_progress", pcv, "comic_id = ? AND total_pages = 0", arrayOf(comicId))
    }

    fun listSeriesSummaries(): List<HqSeriesSummary> {
        val list = mutableListOf<HqSeriesSummary>()
        val sql = """
            SELECT
                s.id,
                s.title,
                s.folder_uri,
                s.detected_year,
                s.cover_comic_id,
                cover.format AS cover_format,
                COUNT(c.id) AS issue_count,
                SUM(CASE WHEN COALESCE(p.completed, 0) = 1 THEN 1 ELSE 0 END) AS completed_count,
                SUM(CASE WHEN COALESCE(p.completed, 0) = 0 AND COALESCE(p.last_page_index, 0) > 0 THEN 1 ELSE 0 END) AS in_progress_count,
                s.updated_at_ms,
                m.provider,
                m.match_status,
                m.external_series_id,
                m.canonical_title,
                m.volume,
                m.year_began,
                m.publisher,
                m.description,
                m.cover_cache_path,
                m.logo_cache_path,
                m.locked,
                m.updated_at_ms
            FROM hq_series s
            LEFT JOIN hq_comics c ON c.series_id = s.id
            LEFT JOIN hq_progress p ON p.comic_id = c.id
            LEFT JOIN hq_comics cover ON cover.id = s.cover_comic_id
            LEFT JOIN hq_series_metadata m ON m.series_id = s.id
            GROUP BY s.id
            ORDER BY COALESCE(m.canonical_title, s.title) COLLATE NOCASE ASC
        """.trimIndent()

        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val coverFmt = if (c.isNull(5)) null else HqComicFormat.fromId(c.getString(5))
                val meta = if (!c.isNull(10) && !c.isNull(13)) {
                    HqSeriesMetadata(
                        provider = c.getString(10),
                        matchStatus = HqMetadataMatchStatus.fromId(c.getString(11)),
                        externalSeriesId = if (c.isNull(12)) null else c.getInt(12),
                        canonicalTitle = c.getString(13),
                        volume = if (c.isNull(14)) null else c.getInt(14),
                        yearBegan = if (c.isNull(15)) null else c.getInt(15),
                        publisher = if (c.isNull(16)) null else c.getString(16),
                        description = if (c.isNull(17)) null else c.getString(17),
                        coverCachePath = if (c.isNull(18)) null else c.getString(18),
                        logoCachePath = if (c.isNull(19)) null else c.getString(19),
                        locked = !c.isNull(20) && c.getInt(20) == 1,
                        updatedAtMs = if (c.isNull(21)) c.getLong(9) else c.getLong(21),
                    )
                } else {
                    null
                }
                list.add(
                    HqSeriesSummary(
                        id = c.getString(0),
                        title = c.getString(1),
                        folderUri = c.getString(2),
                        detectedYear = if (c.isNull(3)) null else c.getInt(3),
                        coverComicId = if (c.isNull(4)) null else c.getString(4),
                        coverFormat = coverFmt,
                        issueCount = c.getInt(6),
                        completedCount = if (c.isNull(7)) 0 else c.getInt(7),
                        inProgressCount = if (c.isNull(8)) 0 else c.getInt(8),
                        updatedAtMs = c.getLong(9),
                        metadata = meta,
                    ),
                )
            }
        }
        return list
    }

    fun getSeriesSummary(seriesId: String): HqSeriesSummary? =
        listSeriesSummaries().firstOrNull { it.id == seriesId }

    fun listIssuesForSeries(seriesId: String): List<HqComicIssue> {
        val list = mutableListOf<HqComicIssue>()
        val sql = """
            SELECT
                c.id,
                c.series_id,
                s.title,
                c.document_uri,
                c.file_name,
                c.display_title,
                c.issue_number,
                c.format,
                c.page_count,
                c.file_size,
                c.mtime_ms,
                COALESCE(p.last_page_index, 0),
                COALESCE(p.completed, 0),
                p.updated_at_ms
            FROM hq_comics c
            JOIN hq_series s ON s.id = c.series_id
            LEFT JOIN hq_progress p ON p.comic_id = c.id
            WHERE c.series_id = ?
        """.trimIndent()

        readableDatabase.rawQuery(sql, arrayOf(seriesId)).use { c ->
            while (c.moveToNext()) {
                list.add(
                    HqComicIssue(
                        id = c.getString(0),
                        seriesId = c.getString(1),
                        seriesTitle = c.getString(2),
                        documentUri = c.getString(3),
                        fileName = c.getString(4),
                        displayTitle = c.getString(5),
                        issueNumber = if (c.isNull(6)) null else c.getDouble(6),
                        format = HqComicFormat.fromId(c.getString(7)),
                        pageCount = c.getInt(8),
                        fileSize = c.getLong(9),
                        mtimeMs = c.getLong(10),
                        lastPageIndex = c.getInt(11),
                        completed = c.getInt(12) == 1,
                        progressUpdatedAtMs = if (c.isNull(13)) null else c.getLong(13),
                    ),
                )
            }
        }

        return list.sortedWith { a, b ->
            HqNaturalSort.compareIssues(
                a.issueNumber,
                a.displayTitle,
                a.fileName,
                b.issueNumber,
                b.displayTitle,
                b.fileName,
            )
        }
    }

    fun getComicById(comicId: String): HqComicIssue? {
        val sql = """
            SELECT
                c.id,
                c.series_id,
                s.title,
                c.document_uri,
                c.file_name,
                c.display_title,
                c.issue_number,
                c.format,
                c.page_count,
                c.file_size,
                c.mtime_ms,
                COALESCE(p.last_page_index, 0),
                COALESCE(p.completed, 0),
                p.updated_at_ms
            FROM hq_comics c
            JOIN hq_series s ON s.id = c.series_id
            LEFT JOIN hq_progress p ON p.comic_id = c.id
            WHERE c.id = ?
            LIMIT 1
        """.trimIndent()

        readableDatabase.rawQuery(sql, arrayOf(comicId)).use { c ->
            if (!c.moveToFirst()) return null
            return HqComicIssue(
                id = c.getString(0),
                seriesId = c.getString(1),
                seriesTitle = c.getString(2),
                documentUri = c.getString(3),
                fileName = c.getString(4),
                displayTitle = c.getString(5),
                issueNumber = if (c.isNull(6)) null else c.getDouble(6),
                format = HqComicFormat.fromId(c.getString(7)),
                pageCount = c.getInt(8),
                fileSize = c.getLong(9),
                mtimeMs = c.getLong(10),
                lastPageIndex = c.getInt(11),
                completed = c.getInt(12) == 1,
                progressUpdatedAtMs = if (c.isNull(13)) null else c.getLong(13),
            )
        }
    }

    fun saveProgress(
        comicId: String,
        seriesId: String,
        lastPageIndex: Int,
        totalPages: Int,
        completed: Boolean,
    ) {
        val db = writableDatabase
        val safePage = lastPageIndex.coerceAtLeast(0)
        val safeTotal = totalPages.coerceAtLeast(0)
        val values = ContentValues().apply {
            put("comic_id", comicId)
            put("series_id", seriesId)
            put("last_page_index", safePage)
            put("total_pages", safeTotal)
            put("completed", if (completed) 1 else 0)
            put("updated_at_ms", System.currentTimeMillis())
        }
        db.insertWithOnConflict("hq_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE)

        if (safeTotal > 0) {
            val cv = ContentValues().apply { put("page_count", safeTotal) }
            db.update("hq_comics", cv, "id = ? AND page_count = 0", arrayOf(comicId))
        }
    }

    fun listReadingHistory(limit: Int = 16): List<HqReadingHistoryItem> {
        val safeLimit = limit.coerceIn(1, 50)
        val list = mutableListOf<HqReadingHistoryItem>()
        val sql = """
            SELECT
                p.comic_id,
                p.series_id,
                COALESCE(m.canonical_title, s.title),
                c.display_title,
                c.format,
                p.last_page_index,
                CASE WHEN p.total_pages > 0 THEN p.total_pages ELSE c.page_count END,
                p.completed,
                p.updated_at_ms,
                m.publisher,
                COALESCE(m.year_began, s.detected_year)
            FROM hq_progress p
            JOIN hq_comics c ON c.id = p.comic_id
            JOIN hq_series s ON s.id = p.series_id
            LEFT JOIN hq_series_metadata m ON m.series_id = s.id
            ORDER BY p.updated_at_ms DESC
            LIMIT ?
        """.trimIndent()

        readableDatabase.rawQuery(sql, arrayOf(safeLimit.toString())).use { c ->
            while (c.moveToNext()) {
                list.add(
                    HqReadingHistoryItem(
                        comicId = c.getString(0),
                        seriesId = c.getString(1),
                        seriesTitle = c.getString(2),
                        issueTitle = c.getString(3),
                        format = HqComicFormat.fromId(c.getString(4)),
                        lastPageIndex = c.getInt(5),
                        totalPages = c.getInt(6),
                        completed = c.getInt(7) == 1,
                        updatedAtMs = c.getLong(8),
                        publisher = if (c.isNull(9)) null else c.getString(9),
                        yearBegan = if (c.isNull(10)) null else c.getInt(10),
                    ),
                )
            }
        }
        return list
    }

    fun getDatabaseSizeBytes(): Long {
        val dbFile = appContext.getDatabasePath(DB_NAME)
        var total = if (dbFile.exists()) dbFile.length() else 0L
        val wal = java.io.File("${dbFile.absolutePath}-wal")
        if (wal.exists()) total += wal.length()
        return total
    }

    companion object {
        private const val DB_NAME = "hq_reader.db"
        private const val DB_VERSION = 3

        fun deterministicId(prefix: String, key: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$prefix:$key".toByteArray(Charsets.UTF_8))
            val hex = digest.take(8).joinToString("") { "%02x".format(it) }
            return "${prefix}_$hex"
        }
    }
}

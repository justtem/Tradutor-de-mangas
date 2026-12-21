package com.mangalivetranslator.app.hq.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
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
                cover_comic_id TEXT,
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
        coverComicId: String?,
        updatedAtMs: Long,
    ) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("id", id)
            put("folder_uri", folderUri)
            put("title", title)
            put("cover_comic_id", coverComicId)
            put("updated_at_ms", updatedAtMs)
        }
        val updated = db.update("hq_series", values, "id = ?", arrayOf(id))
        if (updated == 0) {
            db.insertWithOnConflict("hq_series", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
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
                s.cover_comic_id,
                cover.format AS cover_format,
                COUNT(c.id) AS issue_count,
                SUM(CASE WHEN COALESCE(p.completed, 0) = 1 THEN 1 ELSE 0 END) AS completed_count,
                SUM(CASE WHEN COALESCE(p.completed, 0) = 0 AND COALESCE(p.last_page_index, 0) > 0 THEN 1 ELSE 0 END) AS in_progress_count,
                s.updated_at_ms
            FROM hq_series s
            LEFT JOIN hq_comics c ON c.series_id = s.id
            LEFT JOIN hq_progress p ON p.comic_id = c.id
            LEFT JOIN hq_comics cover ON cover.id = s.cover_comic_id
            GROUP BY s.id
            ORDER BY s.title COLLATE NOCASE ASC
        """.trimIndent()

        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val coverFmt = if (c.isNull(4)) null else HqComicFormat.fromId(c.getString(4))
                list.add(
                    HqSeriesSummary(
                        id = c.getString(0),
                        title = c.getString(1),
                        folderUri = c.getString(2),
                        coverComicId = if (c.isNull(3)) null else c.getString(3),
                        coverFormat = coverFmt,
                        issueCount = c.getInt(5),
                        completedCount = if (c.isNull(6)) 0 else c.getInt(6),
                        inProgressCount = if (c.isNull(7)) 0 else c.getInt(7),
                        updatedAtMs = c.getLong(8),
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
                s.title,
                c.display_title,
                c.format,
                p.last_page_index,
                CASE WHEN p.total_pages > 0 THEN p.total_pages ELSE c.page_count END,
                p.completed,
                p.updated_at_ms
            FROM hq_progress p
            JOIN hq_comics c ON c.id = p.comic_id
            JOIN hq_series s ON s.id = p.series_id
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
        private const val DB_VERSION = 2

        fun deterministicId(prefix: String, key: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$prefix:$key".toByteArray(Charsets.UTF_8))
            val hex = digest.take(8).joinToString("") { "%02x".format(it) }
            return "${prefix}_$hex"
        }
    }
}

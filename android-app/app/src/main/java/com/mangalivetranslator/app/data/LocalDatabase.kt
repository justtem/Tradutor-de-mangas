package com.mangalivetranslator.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mangalivetranslator.app.model.GlossaryEntry
import com.mangalivetranslator.app.model.NormalizedBox2D
import com.mangalivetranslator.app.model.PageTranslation
import com.mangalivetranslator.app.model.ReadingHistoryItem
import com.mangalivetranslator.app.model.TranslatedBubble
import org.json.JSONArray
import org.json.JSONObject

/**
 * Banco SQLite local leve (queries 100% parametrizadas):
 * - Cache persistente de traduções por capítulo/página (evita gastar API ao reler)
 * - Glossário de termos/nomes por mangá (mantém consistência entre capítulos)
 * - Histórico de leitura ("Continuar lendo")
 */
class LocalDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE page_translations (
                chapter_id TEXT NOT NULL,
                page_index INTEGER NOT NULL,
                target_lang TEXT NOT NULL,
                provider_used TEXT NOT NULL,
                bubbles_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (chapter_id, page_index, target_lang)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE manga_glossary (
                manga_id TEXT NOT NULL,
                term TEXT NOT NULL,
                translation TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (manga_id, term)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE reading_history (
                manga_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                cover_url TEXT,
                last_chapter_id TEXT NOT NULL,
                last_chapter_label TEXT NOT NULL,
                last_page_index INTEGER NOT NULL,
                total_pages INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Sem migrações destrutivas por enquanto (v1).
    }

    fun getPageTranslation(
        chapterId: String,
        pageIndex: Int,
        targetLang: String = "pt-BR",
    ): PageTranslation? {
        readableDatabase.query(
            "page_translations",
            arrayOf("provider_used", "bubbles_json"),
            "chapter_id = ? AND page_index = ? AND target_lang = ?",
            arrayOf(chapterId, pageIndex.toString(), targetLang),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val provider = cursor.getString(0)
            val json = cursor.getString(1)
            val bubbles = decodeBubbles(json)
            return PageTranslation(
                chapterId = chapterId,
                pageIndex = pageIndex,
                bubbles = bubbles,
                providerUsed = provider,
            )
        }
    }

    fun getChapterTranslations(
        chapterId: String,
        targetLang: String = "pt-BR",
    ): Map<Int, PageTranslation> {
        val result = mutableMapOf<Int, PageTranslation>()
        readableDatabase.query(
            "page_translations",
            arrayOf("page_index", "provider_used", "bubbles_json"),
            "chapter_id = ? AND target_lang = ?",
            arrayOf(chapterId, targetLang),
            null,
            null,
            "page_index ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val pageIndex = cursor.getInt(0)
                val provider = cursor.getString(1)
                val bubbles = decodeBubbles(cursor.getString(2))
                result[pageIndex] = PageTranslation(chapterId, pageIndex, bubbles, provider)
            }
        }
        return result
    }

    fun getTranslatedChapterIds(chapterIds: List<String>, targetLang: String = "pt-BR"): Set<String> {
        if (chapterIds.isEmpty()) return emptySet()
        val found = mutableSetOf<String>()
        // Fatiado em blocos de 400 para nunca exceder SQLITE_MAX_VARIABLE_NUMBER (999) em mangás longos.
        for (chunk in chapterIds.chunked(400)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = (chunk + targetLang).toTypedArray()
            readableDatabase.rawQuery(
                "SELECT DISTINCT chapter_id FROM page_translations WHERE chapter_id IN ($placeholders) AND target_lang = ?",
                args,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    found.add(cursor.getString(0))
                }
            }
        }
        return found
    }

    fun savePageTranslations(pages: List<PageTranslation>, targetLang: String = "pt-BR") {
        if (pages.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (page in pages) {
                val values = ContentValues().apply {
                    put("chapter_id", page.chapterId)
                    put("page_index", page.pageIndex)
                    put("target_lang", targetLang)
                    put("provider_used", page.providerUsed)
                    put("bubbles_json", encodeBubbles(page.bubbles))
                    put("updated_at", now)
                }
                db.insertWithOnConflict(
                    "page_translations",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteChapterTranslations(chapterId: String) {
        writableDatabase.delete(
            "page_translations",
            "chapter_id = ?",
            arrayOf(chapterId),
        )
    }

    fun clearAllTranslations() {
        writableDatabase.delete("page_translations", null, null)
        runCatching { writableDatabase.execSQL("VACUUM") }
    }

    fun countCachedPages(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM page_translations", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun countCachedChapters(): Int {
        readableDatabase.rawQuery("SELECT COUNT(DISTINCT chapter_id) FROM page_translations", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun getDatabaseSizeBytes(): Long {
        val mainDb = appContext.getDatabasePath(DB_NAME)
        val walFile = java.io.File("${mainDb.path}-wal")
        val shmFile = java.io.File("${mainDb.path}-shm")
        var total = 0L
        if (mainDb.exists()) total += mainDb.length()
        if (walFile.exists()) total += walFile.length()
        if (shmFile.exists()) total += shmFile.length()
        return total
    }

    fun getGlossary(mangaId: String, limit: Int = 40): List<GlossaryEntry> {
        val entries = mutableListOf<GlossaryEntry>()
        readableDatabase.query(
            "manga_glossary",
            arrayOf("term", "translation"),
            "manga_id = ?",
            arrayOf(mangaId),
            null,
            null,
            "updated_at DESC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                entries.add(GlossaryEntry(cursor.getString(0), cursor.getString(1)))
            }
        }
        return entries
    }

    fun upsertGlossary(mangaId: String, entries: List<GlossaryEntry>) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (entry in entries.take(30)) {
                val term = entry.term.trim().take(60)
                val translation = entry.translation.trim().take(80)
                if (term.length < 2 || translation.isEmpty()) continue
                val values = ContentValues().apply {
                    put("manga_id", mangaId)
                    put("term", term)
                    put("translation", translation)
                    put("updated_at", now)
                }
                db.insertWithOnConflict(
                    "manga_glossary",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertHistory(item: ReadingHistoryItem) {
        val values = ContentValues().apply {
            put("manga_id", item.mangaId)
            put("title", item.title.take(200))
            put("cover_url", item.coverUrl)
            put("last_chapter_id", item.lastChapterId)
            put("last_chapter_label", item.lastChapterLabel.take(120))
            put("last_page_index", item.lastPageIndex)
            put("total_pages", item.totalPages)
            put("updated_at", item.updatedAtMs)
        }
        writableDatabase.insertWithOnConflict(
            "reading_history",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getRecentHistory(limit: Int = 20): List<ReadingHistoryItem> {
        val list = mutableListOf<ReadingHistoryItem>()
        readableDatabase.query(
            "reading_history",
            arrayOf(
                "manga_id",
                "title",
                "cover_url",
                "last_chapter_id",
                "last_chapter_label",
                "last_page_index",
                "total_pages",
                "updated_at",
            ),
            null,
            null,
            null,
            null,
            "updated_at DESC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    ReadingHistoryItem(
                        mangaId = cursor.getString(0),
                        title = cursor.getString(1),
                        coverUrl = cursor.getString(2),
                        lastChapterId = cursor.getString(3),
                        lastChapterLabel = cursor.getString(4),
                        lastPageIndex = cursor.getInt(5),
                        totalPages = cursor.getInt(6),
                        updatedAtMs = cursor.getLong(7),
                    ),
                )
            }
        }
        return list
    }

    private fun encodeBubbles(bubbles: List<TranslatedBubble>): String {
        val arr = JSONArray()
        for (b in bubbles) {
            arr.put(
                JSONObject().apply {
                    put("ymin", b.box.ymin)
                    put("xmin", b.box.xmin)
                    put("ymax", b.box.ymax)
                    put("xmax", b.box.xmax)
                    put("orig", b.originalText)
                    put("text", b.translatedText)
                    put("bg", b.bgColorHex)
                    put("fg", b.textColorHex)
                },
            )
        }
        return arr.toString()
    }

    private fun decodeBubbles(raw: String): List<TranslatedBubble> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val box = NormalizedBox2D(
                        ymin = obj.optInt("ymin", -1),
                        xmin = obj.optInt("xmin", -1),
                        ymax = obj.optInt("ymax", -1),
                        xmax = obj.optInt("xmax", -1),
                    )
                    if (!box.isValid()) continue
                    val text = obj.optString("text", "").trim()
                    if (text.isEmpty()) continue
                    add(
                        TranslatedBubble(
                            box = box,
                            originalText = obj.optString("orig", ""),
                            translatedText = text,
                            bgColorHex = obj.optString("bg", "#FFFFFF"),
                            textColorHex = obj.optString("fg", "#111111"),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val DB_NAME = "manga_live_reader.db"
        private const val DB_VERSION = 1
    }
}

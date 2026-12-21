import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import {
  PROVIDER_CATALOG,
  type PageTranslationDto,
  type ProviderType,
  type ReadingHistoryDto,
  type ReadingMode,
  type TranslatedBubbleDto,
} from '../../../shared/types';

export interface StoredProviderMeta {
  type: ProviderType;
  enabled: boolean;
  model: string;
  customBaseUrl: string;
}

export interface StoredAppSettings {
  primaryProviderType: ProviderType;
  providers: Record<ProviderType, StoredProviderMeta>;
  batchSizePages: number;
  useGlossary: boolean;
  prefetchNextChapter: boolean;
  dataSaver: boolean;
  readingMode: ReadingMode;
  dimLevel: number;
  defaultLanguagesFilter: string[];
}

export interface GlossaryEntry {
  term: string;
  translation: string;
}

export function defaultStoredSettings(): StoredAppSettings {
  return {
    primaryProviderType: 'gemini',
    providers: {
      gemini: {
        type: 'gemini',
        enabled: true,
        model: PROVIDER_CATALOG.gemini.defaultModel,
        customBaseUrl: '',
      },
      groq: {
        type: 'groq',
        enabled: true,
        model: PROVIDER_CATALOG.groq.defaultModel,
        customBaseUrl: '',
      },
      openrouter: {
        type: 'openrouter',
        enabled: true,
        model: PROVIDER_CATALOG.openrouter.defaultModel,
        customBaseUrl: '',
      },
      custom_openai: {
        type: 'custom_openai',
        enabled: false,
        model: '',
        customBaseUrl: '',
      },
    },
    batchSizePages: 3,
    useGlossary: true,
    prefetchNextChapter: true,
    dataSaver: false,
    readingMode: 'vertical',
    dimLevel: 0,
    defaultLanguagesFilter: ['en', 'ja'],
  };
}

export class LocalDatabase {
  readonly dbPath: string;
  private readonly db: DatabaseSync;

  constructor(dbPath: string) {
    this.dbPath = dbPath;
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
    this.db = new DatabaseSync(dbPath);
    this.db.exec('PRAGMA journal_mode = WAL;');
    this.db.exec('PRAGMA busy_timeout = 5000;');
    this.initSchema();
  }

  private initSchema(): void {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS page_translations (
        chapter_id TEXT NOT NULL,
        page_index INTEGER NOT NULL,
        target_lang TEXT NOT NULL,
        provider_used TEXT NOT NULL,
        bubbles_json TEXT NOT NULL,
        updated_at INTEGER NOT NULL,
        PRIMARY KEY (chapter_id, page_index, target_lang)
      );

      CREATE TABLE IF NOT EXISTS manga_glossary (
        manga_id TEXT NOT NULL,
        term TEXT NOT NULL,
        translation TEXT NOT NULL,
        updated_at INTEGER NOT NULL,
        PRIMARY KEY (manga_id, term)
      );

      CREATE TABLE IF NOT EXISTS reading_history (
        manga_id TEXT PRIMARY KEY,
        title TEXT NOT NULL,
        cover_url TEXT,
        last_chapter_id TEXT NOT NULL,
        last_chapter_label TEXT NOT NULL,
        last_page_index INTEGER NOT NULL,
        total_pages INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS app_settings (
        key TEXT PRIMARY KEY,
        value_json TEXT NOT NULL
      );
    `);
  }

  close(): void {
    this.db.close();
  }

  getPageTranslation(
    chapterId: string,
    pageIndex: number,
    targetLang = 'pt-BR',
  ): PageTranslationDto | null {
    const row = this.db
      .prepare(
        'SELECT provider_used, bubbles_json FROM page_translations WHERE chapter_id = ? AND page_index = ? AND target_lang = ?',
      )
      .get(chapterId, pageIndex, targetLang) as
      | { provider_used: string; bubbles_json: string }
      | undefined;

    if (!row) return null;
    try {
      const bubbles = JSON.parse(row.bubbles_json) as TranslatedBubbleDto[];
      return {
        chapterId,
        pageIndex,
        bubbles: Array.isArray(bubbles) ? bubbles : [],
        providerUsed: row.provider_used,
        fromCache: true,
      };
    } catch {
      return null;
    }
  }

  listTranslatedPageIndices(chapterId: string, targetLang = 'pt-BR'): number[] {
    const rows = this.db
      .prepare(
        'SELECT page_index FROM page_translations WHERE chapter_id = ? AND target_lang = ? ORDER BY page_index ASC',
      )
      .all(chapterId, targetLang) as Array<{ page_index: number }>;
    return rows.map((r) => r.page_index);
  }

  countCachedPagesByChapter(chapterIds: string[]): Map<string, number> {
    const map = new Map<string, number>();
    if (chapterIds.length === 0) return map;
    const stmt = this.db.prepare(
      'SELECT COUNT(*) AS cnt FROM page_translations WHERE chapter_id = ? AND target_lang = ?',
    );
    for (const id of chapterIds) {
      const row = stmt.get(id, 'pt-BR') as { cnt: number } | undefined;
      if (row && row.cnt > 0) {
        map.set(id, Number(row.cnt));
      }
    }
    return map;
  }

  savePageTranslation(input: {
    chapterId: string;
    pageIndex: number;
    providerUsed: string;
    bubbles: TranslatedBubbleDto[];
    targetLang?: string;
  }): void {
    this.db
      .prepare(
        `INSERT INTO page_translations (chapter_id, page_index, target_lang, provider_used, bubbles_json, updated_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT(chapter_id, page_index, target_lang) DO UPDATE SET
           provider_used = excluded.provider_used,
           bubbles_json = excluded.bubbles_json,
           updated_at = excluded.updated_at`,
      )
      .run(
        input.chapterId,
        input.pageIndex,
        input.targetLang ?? 'pt-BR',
        input.providerUsed,
        JSON.stringify(input.bubbles),
        Date.now(),
      );
  }

  deleteChapterTranslations(chapterId: string): void {
    this.db.prepare('DELETE FROM page_translations WHERE chapter_id = ?').run(chapterId);
  }

  getGlossary(mangaId: string, limit = 40): GlossaryEntry[] {
    const rows = this.db
      .prepare(
        'SELECT term, translation FROM manga_glossary WHERE manga_id = ? ORDER BY updated_at DESC LIMIT ?',
      )
      .all(mangaId, limit) as Array<{ term: string; translation: string }>;
    return rows.map((r) => ({ term: r.term, translation: r.translation }));
  }

  upsertGlossary(mangaId: string, entries: GlossaryEntry[]): void {
    const stmt = this.db.prepare(
      `INSERT INTO manga_glossary (manga_id, term, translation, updated_at)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(manga_id, term) DO UPDATE SET
         translation = excluded.translation,
         updated_at = excluded.updated_at`,
    );
    const now = Date.now();
    for (const entry of entries) {
      const term = entry.term.trim();
      const translation = entry.translation.trim();
      if (!term || !translation) continue;
      stmt.run(mangaId, term.slice(0, 80), translation.slice(0, 120), now);
    }
  }

  saveReadingHistory(input: Omit<ReadingHistoryDto, 'updatedAtMs'>): void {
    this.db
      .prepare(
        `INSERT INTO reading_history (manga_id, title, cover_url, last_chapter_id, last_chapter_label, last_page_index, total_pages, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(manga_id) DO UPDATE SET
           title = excluded.title,
           cover_url = excluded.cover_url,
           last_chapter_id = excluded.last_chapter_id,
           last_chapter_label = excluded.last_chapter_label,
           last_page_index = excluded.last_page_index,
           total_pages = excluded.total_pages,
           updated_at = excluded.updated_at`,
      )
      .run(
        input.mangaId,
        input.title,
        input.coverUrl,
        input.lastChapterId,
        input.lastChapterLabel,
        Math.max(0, Math.floor(input.lastPageIndex)),
        Math.max(0, Math.floor(input.totalPages)),
        Date.now(),
      );
  }

  listReadingHistory(limit = 16): ReadingHistoryDto[] {
    const rows = this.db
      .prepare(
        'SELECT manga_id, title, cover_url, last_chapter_id, last_chapter_label, last_page_index, total_pages, updated_at FROM reading_history ORDER BY updated_at DESC LIMIT ?',
      )
      .all(Math.max(1, Math.min(50, limit))) as Array<{
      manga_id: string;
      title: string;
      cover_url: string | null;
      last_chapter_id: string;
      last_chapter_label: string;
      last_page_index: number;
      total_pages: number;
      updated_at: number;
    }>;

    return rows.map((r) => ({
      mangaId: r.manga_id,
      title: r.title,
      coverUrl: r.cover_url,
      lastChapterId: r.last_chapter_id,
      lastChapterLabel: r.last_chapter_label,
      lastPageIndex: r.last_page_index,
      totalPages: r.total_pages,
      updatedAtMs: r.updated_at,
    }));
  }

  getSettings(): StoredAppSettings {
    const row = this.db
      .prepare('SELECT value_json FROM app_settings WHERE key = ?')
      .get('app_settings') as { value_json: string } | undefined;

    const defaults = defaultStoredSettings();
    if (!row) return defaults;

    try {
      const parsed = JSON.parse(row.value_json) as Partial<StoredAppSettings>;
      const mergedProviders = { ...defaults.providers };
      if (parsed.providers) {
        for (const key of ['gemini', 'groq', 'openrouter', 'custom_openai'] as ProviderType[]) {
          const item = parsed.providers[key];
          if (item) {
            let resolvedModel =
              typeof item.model === 'string' ? item.model : defaults.providers[key].model;
            if (
              key === 'gemini' &&
              (resolvedModel === 'gemini-2.5-flash' || resolvedModel === 'gemini-2.0-flash')
            ) {
              resolvedModel = PROVIDER_CATALOG.gemini.defaultModel;
            }
            if (
              key === 'groq' &&
              (resolvedModel === 'meta-llama/llama-4-scout-17b-16e-instruct' ||
                resolvedModel === 'meta-llama/llama-4-maverick-17b-128e-instruct')
            ) {
              resolvedModel = PROVIDER_CATALOG.groq.defaultModel;
            }
            mergedProviders[key] = {
              type: key,
              enabled: Boolean(item.enabled),
              model: resolvedModel,
              customBaseUrl: typeof item.customBaseUrl === 'string' ? item.customBaseUrl : '',
            };
          }
        }
      }

      return {
        primaryProviderType:
          parsed.primaryProviderType === 'gemini' ||
          parsed.primaryProviderType === 'groq' ||
          parsed.primaryProviderType === 'openrouter' ||
          parsed.primaryProviderType === 'custom_openai'
            ? parsed.primaryProviderType
            : defaults.primaryProviderType,
        providers: mergedProviders,
        batchSizePages:
          typeof parsed.batchSizePages === 'number' && Number.isFinite(parsed.batchSizePages)
            ? Math.max(1, Math.min(10, Math.round(parsed.batchSizePages)))
            : defaults.batchSizePages,
        useGlossary:
          typeof parsed.useGlossary === 'boolean' ? parsed.useGlossary : defaults.useGlossary,
        prefetchNextChapter:
          typeof parsed.prefetchNextChapter === 'boolean'
            ? parsed.prefetchNextChapter
            : defaults.prefetchNextChapter,
        dataSaver: typeof parsed.dataSaver === 'boolean' ? parsed.dataSaver : defaults.dataSaver,
        readingMode:
          parsed.readingMode === 'vertical' || parsed.readingMode === 'single'
            ? parsed.readingMode
            : defaults.readingMode,
        dimLevel:
          typeof parsed.dimLevel === 'number' && Number.isFinite(parsed.dimLevel)
            ? Math.max(0, Math.min(0.75, parsed.dimLevel))
            : defaults.dimLevel,
        defaultLanguagesFilter:
          Array.isArray(parsed.defaultLanguagesFilter) && parsed.defaultLanguagesFilter.length > 0
            ? parsed.defaultLanguagesFilter.filter((l) => l === 'en' || l === 'ja')
            : defaults.defaultLanguagesFilter,
      };
    } catch {
      return defaults;
    }
  }

  saveSettings(next: StoredAppSettings): StoredAppSettings {
    this.db
      .prepare(
        `INSERT INTO app_settings (key, value_json) VALUES (?, ?)
         ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json`,
      )
      .run('app_settings', JSON.stringify(next));
    return next;
  }

  clearAllTranslations(): void {
    this.db.exec('DELETE FROM page_translations; DELETE FROM manga_glossary;');
  }

  getTranslationStats(): { translatedPages: number; translatedChapters: number; dbBytes: number } {
    const pagesRow = this.db
      .prepare('SELECT COUNT(*) AS cnt FROM page_translations')
      .get() as { cnt: number };
    const chRow = this.db
      .prepare('SELECT COUNT(DISTINCT chapter_id) AS cnt FROM page_translations')
      .get() as { cnt: number };

    let dbBytes = 0;
    for (const suffix of ['', '-wal', '-shm']) {
      const f = `${this.dbPath}${suffix}`;
      if (fs.existsSync(f)) {
        try {
          dbBytes += fs.statSync(f).size;
        } catch {
          // ignore
        }
      }
    }

    return {
      translatedPages: Number(pagesRow?.cnt ?? 0),
      translatedChapters: Number(chRow?.cnt ?? 0),
      dbBytes,
    };
  }
}

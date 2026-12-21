import { Router, type NextFunction, type Request, type Response } from 'express';
import type { AppSettingsPublicDto, ProviderType } from '../../../shared/types';
import type { LocalDatabase, StoredAppSettings } from '../db/localDatabase';
import {
  chapterIdParamSchema,
  chapterPageParamSchema,
  chapterPipelineQuerySchema,
  clearCacheQuerySchema,
  mangaCoverParamSchema,
  mangaIdParamSchema,
  prefetchChapterBodySchema,
  saveHistoryBodySchema,
  searchQuerySchema,
  testProviderBodySchema,
  translatePageBodySchema,
  updateSettingsBodySchema,
} from '../schemas/apiSchemas';
import { SecureKeyStore } from '../security/secureKeyStore';
import type { ChapterPipeline } from '../services/chapterPipeline';
import type { MangaDexClient } from '../services/mangaDexClient';
import type { TranslatorService } from '../services/translatorService';

type AsyncHandler = (req: Request, res: Response, next: NextFunction) => Promise<void>;

function asyncRoute(fn: AsyncHandler) {
  return (req: Request, res: Response, next: NextFunction): void => {
    void fn(req, res, next).catch(next);
  };
}

function toPublicSettings(
  stored: StoredAppSettings,
  keyStore: SecureKeyStore,
): AppSettingsPublicDto {
  const buildSlot = (type: ProviderType) => {
    const rawKey = keyStore.readKey(type);
    const meta = stored.providers[type];
    return {
      type,
      enabled: meta.enabled,
      model: meta.model,
      customBaseUrl: meta.customBaseUrl,
      hasApiKey: rawKey.length > 0,
      maskedKey: SecureKeyStore.maskKey(rawKey),
    };
  };

  return {
    primaryProviderType: stored.primaryProviderType,
    providers: {
      gemini: buildSlot('gemini'),
      groq: buildSlot('groq'),
      openrouter: buildSlot('openrouter'),
      custom_openai: buildSlot('custom_openai'),
    },
    batchSizePages: stored.batchSizePages,
    useGlossary: stored.useGlossary,
    prefetchNextChapter: stored.prefetchNextChapter,
    dataSaver: stored.dataSaver,
    readingMode: stored.readingMode,
    dimLevel: stored.dimLevel,
    defaultLanguagesFilter: stored.defaultLanguagesFilter,
  };
}

export function createApiRouter(deps: {
  db: LocalDatabase;
  keyStore: SecureKeyStore;
  mangaDex: MangaDexClient;
  translator: TranslatorService;
  pipeline: ChapterPipeline;
}): Router {
  const router = Router();
  const { db, keyStore, mangaDex, translator, pipeline } = deps;

  router.get('/health', (_req, res) => {
    res.json({ ok: true, app: 'manga-live-desktop' });
  });

  router.get('/history', (_req, res) => {
    res.json({ history: db.listReadingHistory(16) });
  });

  router.put('/history', (req, res) => {
    const parsed = saveHistoryBodySchema.parse(req.body);
    db.saveReadingHistory({
      mangaId: parsed.mangaId,
      title: parsed.title,
      coverUrl: parsed.coverUrl ?? null,
      lastChapterId: parsed.lastChapterId,
      lastChapterLabel: parsed.lastChapterLabel,
      lastPageIndex: parsed.lastPageIndex,
      totalPages: parsed.totalPages,
    });
    res.json({ ok: true });
  });

  router.get(
    '/manga/search',
    asyncRoute(async (req, res) => {
      const parsed = searchQuerySchema.parse(req.query);
      const langs =
        parsed.lang === 'en' ? ['en'] : parsed.lang === 'ja' ? ['ja'] : ['en', 'ja'];
      const results = await mangaDex.searchManga({
        query: parsed.q,
        languages: langs,
        sortByLatest: parsed.sort === 'latest',
      });
      res.json({ results });
    }),
  );

  router.get(
    '/manga/:mangaId/cover/:fileName',
    asyncRoute(async (req, res) => {
      const { mangaId, fileName } = mangaCoverParamSchema.parse(req.params);
      const cover = await mangaDex.getOrDownloadCover(mangaId, fileName);
      res.setHeader('Content-Type', cover.mime);
      res.setHeader('Cache-Control', 'private, max-age=86400');
      res.sendFile(cover.filePath);
    }),
  );

  router.get(
    '/manga/:mangaId/chapters',
    asyncRoute(async (req, res) => {
      const { mangaId } = mangaIdParamSchema.parse(req.params);
      const langParam = typeof req.query.lang === 'string' ? req.query.lang : 'both';
      const langs =
        langParam === 'en'
          ? ['en']
          : langParam === 'ja'
            ? ['ja']
            : langParam === 'pt-br'
              ? ['pt-br']
              : ['en', 'ja'];
      const chapters = await mangaDex.getChapters(mangaId, langs, new Map());
      const counts = db.countCachedPagesByChapter(chapters.map((c) => c.id));
      const enriched = chapters.map((ch) => ({
        ...ch,
        cachedPages: counts.get(ch.id) ?? 0,
      }));
      res.json({ chapters: enriched });
    }),
  );

  router.get(
    '/chapters/:chapterId/manifest',
    asyncRoute(async (req, res) => {
      const { chapterId } = chapterIdParamSchema.parse(req.params);
      const settings = db.getSettings();
      const manifest = await mangaDex.getChapterManifest(chapterId, settings.dataSaver);
      const translatedPages = db.listTranslatedPageIndices(chapterId);
      res.json({
        chapterId,
        pageCount: manifest.files.length,
        dataSaver: settings.dataSaver,
        translatedPages,
      });
    }),
  );

  router.get(
    '/chapters/:chapterId/pages/:pageIndex',
    asyncRoute(async (req, res) => {
      const { chapterId, pageIndex } = chapterPageParamSchema.parse(req.params);
      const settings = db.getSettings();
      const page = await mangaDex.getOrDownloadPage(chapterId, pageIndex, settings.dataSaver);
      res.setHeader('Content-Type', page.mime);
      res.setHeader('Cache-Control', 'private, max-age=3600');
      res.sendFile(page.filePath);
    }),
  );

  router.get('/chapters/:chapterId/pages/:pageIndex/translation', (req, res) => {
    const { chapterId, pageIndex } = chapterPageParamSchema.parse(req.params);
    const cached = db.getPageTranslation(chapterId, pageIndex);
    if (!cached) {
      res.status(404).json({ error: 'Página ainda não traduzida.' });
      return;
    }
    res.json(cached);
  });

  router.post(
    '/chapters/:chapterId/pages/:pageIndex/translate',
    asyncRoute(async (req, res) => {
      const { chapterId, pageIndex } = chapterPageParamSchema.parse(req.params);
      const body = translatePageBodySchema.parse(req.body);
      const settings = db.getSettings();
      const page = await mangaDex.getOrDownloadPage(chapterId, pageIndex, settings.dataSaver);
      const result = await translator.translatePage({
        mangaId: body.mangaId,
        mangaTitle: body.mangaTitle,
        chapterId,
        pageIndex,
        imagePath: page.filePath,
        mime: page.mime,
        force: body.force,
      });
      res.json(result);
    }),
  );

  router.delete('/chapters/:chapterId/translations', (req, res) => {
    const { chapterId } = chapterIdParamSchema.parse(req.params);
    db.deleteChapterTranslations(chapterId);
    res.json({ ok: true });
  });

  // SSE stream mirroring Android ChapterPipeline.translateChapterInBatches
  router.get('/chapters/:chapterId/stream', (req, res) => {
    const { chapterId } = chapterIdParamSchema.parse(req.params);
    const query = chapterPipelineQuerySchema.parse(req.query);
    const force = query.force === '1' || query.force === 'true';

    res.setHeader('Content-Type', 'text/event-stream');
    res.setHeader('Cache-Control', 'no-cache');
    res.setHeader('Connection', 'keep-alive');
    res.flushHeaders();

    const detach = pipeline.attachOrStartReaderPipeline({
      mangaId: query.mangaId,
      mangaTitle: query.mangaTitle,
      chapterId,
      chapterLanguage: query.lang,
      forceRetranslate: force,
      onPageReady: (page) => {
        res.write(`event: page\ndata: ${JSON.stringify(page)}\n\n`);
      },
      onStatusChanged: (status) => {
        res.write(`event: status\ndata: ${JSON.stringify(status)}\n\n`);
      },
    });

    const keepAlive = setInterval(() => {
      res.write(': ping\n\n');
    }, 20_000);

    req.on('close', () => {
      clearInterval(keepAlive);
      detach();
    });
  });

  // Silent 50% next-chapter prefetch
  router.post('/chapters/:chapterId/prefetch', (req, res) => {
    const { chapterId } = chapterIdParamSchema.parse(req.params);
    const body = prefetchChapterBodySchema.parse(req.body);
    const state = pipeline.startBackgroundPrefetch({
      mangaId: body.mangaId,
      mangaTitle: body.mangaTitle,
      chapterId,
      chapterLanguage: body.chapterLanguage,
    });
    res.json({ state });
  });

  router.get('/chapters/:chapterId/prefetch-status', (req, res) => {
    const { chapterId } = chapterIdParamSchema.parse(req.params);
    res.json({ state: pipeline.getPrefetchState(chapterId) });
  });

  router.get('/settings', (_req, res) => {
    res.json(toPublicSettings(db.getSettings(), keyStore));
  });

  router.put('/settings', (req, res) => {
    const parsed = updateSettingsBodySchema.parse(req.body);

    for (const type of ['gemini', 'groq', 'openrouter', 'custom_openai'] as ProviderType[]) {
      const slot = parsed.providers[type];
      if (typeof slot.apiKey === 'string') {
        keyStore.saveKey(type, slot.apiKey);
      }
    }

    const saved = db.saveSettings({
      primaryProviderType: parsed.primaryProviderType,
      providers: {
        gemini: {
          type: 'gemini',
          enabled: parsed.providers.gemini.enabled,
          model: parsed.providers.gemini.model,
          customBaseUrl: parsed.providers.gemini.customBaseUrl,
        },
        groq: {
          type: 'groq',
          enabled: parsed.providers.groq.enabled,
          model: parsed.providers.groq.model,
          customBaseUrl: parsed.providers.groq.customBaseUrl,
        },
        openrouter: {
          type: 'openrouter',
          enabled: parsed.providers.openrouter.enabled,
          model: parsed.providers.openrouter.model,
          customBaseUrl: parsed.providers.openrouter.customBaseUrl,
        },
        custom_openai: {
          type: 'custom_openai',
          enabled: parsed.providers.custom_openai.enabled,
          model: parsed.providers.custom_openai.model,
          customBaseUrl: parsed.providers.custom_openai.customBaseUrl,
        },
      },
      batchSizePages: parsed.batchSizePages,
      useGlossary: parsed.useGlossary,
      prefetchNextChapter: parsed.prefetchNextChapter,
      dataSaver: parsed.dataSaver,
      readingMode: parsed.readingMode,
      dimLevel: parsed.dimLevel,
      defaultLanguagesFilter: parsed.defaultLanguagesFilter,
    });
    translator.resetCooldowns();
    res.json(toPublicSettings(saved, keyStore));
  });

  router.post(
    '/settings/test-provider',
    asyncRoute(async (req, res) => {
      const parsed = testProviderBodySchema.parse(req.body);
      const result = await translator.testProvider(parsed);
      res.json(result);
    }),
  );

  router.get('/cache/stats', (_req, res) => {
    const disk = mangaDex.getDiskCacheStats();
    const tr = db.getTranslationStats();
    res.json({
      imageCacheBytes: disk.imageCacheBytes,
      imageCachedPages: disk.imageCachedPages,
      dbBytes: tr.dbBytes,
      translatedPages: tr.translatedPages,
      translatedChapters: tr.translatedChapters,
      totalBytes: disk.imageCacheBytes + tr.dbBytes,
    });
  });

  router.delete('/cache', (req, res) => {
    const { scope } = clearCacheQuerySchema.parse(req.query);
    mangaDex.clearDiskImageCache();
    if (scope === 'all') {
      db.clearAllTranslations();
    }
    const disk = mangaDex.getDiskCacheStats();
    const tr = db.getTranslationStats();
    res.json({
      cleared: scope,
      stats: {
        imageCacheBytes: disk.imageCacheBytes,
        imageCachedPages: disk.imageCachedPages,
        dbBytes: tr.dbBytes,
        translatedPages: tr.translatedPages,
        translatedChapters: tr.translatedChapters,
        totalBytes: disk.imageCacheBytes + tr.dbBytes,
      },
    });
  });

  return router;
}

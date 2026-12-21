import type { ChapterProgressStatusDto, PageTranslationDto } from '../../../shared/types';
import type { LocalDatabase } from '../db/localDatabase';
import { redactSecrets } from '../security/urlSafety';
import type { MangaDexClient } from './mangaDexClient';
import type { TranslatorService } from './translatorService';

export const PREFETCH_READ_THRESHOLD = 0.5;

export function shouldTriggerNextChapterPrefetch(
  currentPageIndex: number,
  totalPages: number,
): boolean {
  if (totalPages <= 0) return false;
  return (currentPageIndex + 1) / totalPages >= PREFETCH_READ_THRESHOLD;
}

interface ActiveChapterJob {
  chapterId: string;
  abortController: AbortController;
  isBackgroundPrefetch: boolean;
  latestStatus: ChapterProgressStatusDto;
  pageListeners: Set<(page: PageTranslationDto) => void>;
  statusListeners: Set<(status: ChapterProgressStatusDto) => void>;
  done: boolean;
  succeeded: boolean;
}

/**
 * Espelho fiel do ChapterPipeline.kt (Android):
 * - Traduz o capítulo inteiro em lotes automaticamente (1 requisição = N páginas)
 * - Reaproveita 100% do cache SQLite
 * - Pula capítulos já em PT-BR (0 requisições)
 * - Pré-traduz silenciosamente o próximo capítulo em segundo plano ao passar de 50%
 * - Se o usuário entrar no próximo capítulo enquanto o prefetch ainda roda, promove o job sem desperdício
 */
export class ChapterPipeline {
  private readonly activeJobs = new Map<string, ActiveChapterJob>();

  constructor(
    private readonly db: LocalDatabase,
    private readonly mangaDex: MangaDexClient,
    private readonly translator: TranslatorService,
  ) {}

  getPrefetchState(chapterId: string): 'idle' | 'running' | 'ready' {
    const job = this.activeJobs.get(chapterId);
    if (job && !job.done) return 'running';
    const translated = this.db.listTranslatedPageIndices(chapterId);
    if (translated.length > 0 && (!job || job.succeeded)) {
      return 'ready';
    }
    return 'idle';
  }

  startBackgroundPrefetch(input: {
    mangaId: string;
    mangaTitle: string;
    chapterId: string;
    chapterLanguage: string;
  }): 'started' | 'already_running' | 'disabled' {
    const settings = this.db.getSettings();
    if (!settings.prefetchNextChapter || !this.translator.hasAnyConfiguredKey()) {
      return 'disabled';
    }

    const existing = this.activeJobs.get(input.chapterId);
    if (existing && !existing.done) {
      return 'already_running';
    }

    this.launchJob({
      ...input,
      forceRetranslate: false,
      isBackgroundPrefetch: true,
    });
    return 'started';
  }

  attachOrStartReaderPipeline(input: {
    mangaId: string;
    mangaTitle: string;
    chapterId: string;
    chapterLanguage: string;
    forceRetranslate: boolean;
    onPageReady: (page: PageTranslationDto) => void;
    onStatusChanged: (status: ChapterProgressStatusDto) => void;
  }): () => void {
    if (input.forceRetranslate) {
      const prev = this.activeJobs.get(input.chapterId);
      if (prev && !prev.done) {
        prev.abortController.abort();
      }
      this.activeJobs.delete(input.chapterId);
    }

    // Immediately deliver already-cached pages from SQLite unless forcing retranslate
    if (!input.forceRetranslate) {
      const cachedIndices = this.db.listTranslatedPageIndices(input.chapterId);
      for (const idx of cachedIndices) {
        const tr = this.db.getPageTranslation(input.chapterId, idx);
        if (tr) input.onPageReady(tr);
      }
    }

    let job = this.activeJobs.get(input.chapterId);
    if (job && !job.done) {
      // Promote background prefetch into active reader stream seamlessly
      job.isBackgroundPrefetch = false;
      job.pageListeners.add(input.onPageReady);
      job.statusListeners.add(input.onStatusChanged);
      input.onStatusChanged(job.latestStatus);
    } else {
      job = this.launchJob({
        mangaId: input.mangaId,
        mangaTitle: input.mangaTitle,
        chapterId: input.chapterId,
        chapterLanguage: input.chapterLanguage,
        forceRetranslate: input.forceRetranslate,
        isBackgroundPrefetch: false,
      });
      job.pageListeners.add(input.onPageReady);
      job.statusListeners.add(input.onStatusChanged);
      input.onStatusChanged(job.latestStatus);
    }

    const boundJob = job;
    return () => {
      boundJob.pageListeners.delete(input.onPageReady);
      boundJob.statusListeners.delete(input.onStatusChanged);
    };
  }

  private launchJob(input: {
    mangaId: string;
    mangaTitle: string;
    chapterId: string;
    chapterLanguage: string;
    forceRetranslate: boolean;
    isBackgroundPrefetch: boolean;
  }): ActiveChapterJob {
    const job: ActiveChapterJob = {
      chapterId: input.chapterId,
      abortController: new AbortController(),
      isBackgroundPrefetch: input.isBackgroundPrefetch,
      latestStatus: {
        chapterId: input.chapterId,
        phaseLabel: 'Preparando capítulo...',
        translatedPages: 0,
        totalPages: 0,
        totalBubbles: 0,
        apiRequestsUsed: 0,
        isRunning: true,
        providerLabel: null,
        errorMessage: null,
      },
      pageListeners: new Set(),
      statusListeners: new Set(),
      done: false,
      succeeded: false,
    };

    this.activeJobs.set(input.chapterId, job);

    const emitStatus = (next: ChapterProgressStatusDto) => {
      job.latestStatus = next;
      for (const listener of job.statusListeners) {
        try {
          listener(next);
        } catch {
          // ignore
        }
      }
    };

    const emitPage = (page: PageTranslationDto) => {
      for (const listener of job.pageListeners) {
        try {
          listener(page);
        } catch {
          // ignore
        }
      }
    };

    void (async () => {
      try {
        const settings = this.db.getSettings();
        const manifest = await this.mangaDex.getChapterManifest(input.chapterId, settings.dataSaver);
        const total = manifest.files.length;

        const langLower = input.chapterLanguage.toLowerCase();
        if (langLower === 'pt-br' || langLower === 'pt') {
          if (job.isBackgroundPrefetch) {
            for (let i = 0; i < Math.min(2, total); i += 1) {
              await this.mangaDex
                .getOrDownloadPage(input.chapterId, i, settings.dataSaver)
                .catch(() => undefined);
            }
          }
          job.succeeded = true;
          emitStatus({
            chapterId: input.chapterId,
            phaseLabel: 'Capítulo já está em Português (0 req)',
            translatedPages: total,
            totalPages: total,
            totalBubbles: 0,
            apiRequestsUsed: 0,
            isRunning: false,
            providerLabel: null,
            errorMessage: null,
          });
          return;
        }

        if (input.forceRetranslate) {
          this.db.deleteChapterTranslations(input.chapterId);
        }

        const cachedIndices = new Set(this.db.listTranslatedPageIndices(input.chapterId));
        let totalBubbles = 0;
        for (const idx of cachedIndices) {
          const tr = this.db.getPageTranslation(input.chapterId, idx);
          if (tr) {
            totalBubbles += tr.bubbles.length;
          }
        }

        const missingIndices: number[] = [];
        for (let i = 0; i < total; i += 1) {
          if (!cachedIndices.has(i)) missingIndices.push(i);
        }

        if (missingIndices.length === 0) {
          job.succeeded = true;
          emitStatus({
            chapterId: input.chapterId,
            phaseLabel: `Pronto (cache • ${totalBubbles} balões)`,
            translatedPages: total,
            totalPages: total,
            totalBubbles,
            apiRequestsUsed: 0,
            isRunning: false,
            providerLabel: null,
            errorMessage: null,
          });
          return;
        }

        if (!this.translator.hasAnyConfiguredKey()) {
          emitStatus({
            chapterId: input.chapterId,
            phaseLabel: 'Sem API Key configurada',
            translatedPages: cachedIndices.size,
            totalPages: total,
            totalBubbles,
            apiRequestsUsed: 0,
            isRunning: false,
            providerLabel: null,
            errorMessage:
              'Nenhuma API Key ativa configurada. Abra Configurações para colar sua chave do Gemini, Groq ou OpenRouter.',
          });
          return;
        }

        let translatedCount = cachedIndices.size;
        let apiCalls = 0;
        let lastProvider: string | null = null;
        const batchSize = Math.max(1, Math.min(10, settings.batchSizePages || 3));

        for (let offset = 0; offset < missingIndices.length; offset += batchSize) {
          if (job.abortController.signal.aborted) return;

          const batchIndices = missingIndices.slice(offset, offset + batchSize);
          const downloaded: Array<{ pageIndex: number; imagePath: string; mime: string }> = [];

          for (const pageIndex of batchIndices) {
            if (job.abortController.signal.aborted) return;
            emitStatus({
              chapterId: input.chapterId,
              phaseLabel: `Baixando pág. ${pageIndex + 1}/${total}...`,
              translatedPages: translatedCount,
              totalPages: total,
              totalBubbles,
              apiRequestsUsed: apiCalls,
              isRunning: true,
              providerLabel: lastProvider,
              errorMessage: null,
            });
            try {
              const page = await this.mangaDex.getOrDownloadPage(
                input.chapterId,
                pageIndex,
                settings.dataSaver,
              );
              downloaded.push({ pageIndex, imagePath: page.filePath, mime: page.mime });
            } catch {
              // skip broken remote page
            }
          }

          if (downloaded.length === 0) continue;

          emitStatus({
            chapterId: input.chapterId,
            phaseLabel: `Traduzindo lote de ${downloaded.length} págs (${translatedCount}/${total})...`,
            translatedPages: translatedCount,
            totalPages: total,
            totalBubbles,
            apiRequestsUsed: apiCalls,
            isRunning: true,
            providerLabel: lastProvider,
            errorMessage: null,
          });

          const batchOut = await this.translator.translatePagesBatch({
            mangaId: input.mangaId,
            mangaTitle: input.mangaTitle,
            chapterId: input.chapterId,
            pages: downloaded,
            signal: job.abortController.signal,
            onAttemptingProvider: (providerAttempt) => {
              emitStatus({
                chapterId: input.chapterId,
                phaseLabel: `Traduzindo ${downloaded.length} págs • ${providerAttempt}...`,
                translatedPages: translatedCount,
                totalPages: total,
                totalBubbles,
                apiRequestsUsed: apiCalls,
                isRunning: true,
                providerLabel: providerAttempt,
                errorMessage: null,
              });
            },
          });

          apiCalls += batchOut.apiRequestsUsed;
          lastProvider = batchOut.providerLabel;

          for (const pageTr of batchOut.results) {
            totalBubbles += pageTr.bubbles.length;
            translatedCount += 1;
            emitPage(pageTr);
          }

          emitStatus({
            chapterId: input.chapterId,
            phaseLabel: `Traduzido: ${translatedCount}/${total} págs (${apiCalls} req) • ${lastProvider}`,
            translatedPages: translatedCount,
            totalPages: total,
            totalBubbles,
            apiRequestsUsed: apiCalls,
            isRunning: translatedCount < total,
            providerLabel: lastProvider,
            errorMessage: null,
          });
        }

        job.succeeded = true;
        const via = lastProvider ? ` • ${lastProvider}` : '';
        emitStatus({
          chapterId: input.chapterId,
          phaseLabel: `Pronto! ${totalBubbles} balões (${apiCalls} req)${via}`,
          translatedPages: translatedCount,
          totalPages: total,
          totalBubbles,
          apiRequestsUsed: apiCalls,
          isRunning: false,
          providerLabel: lastProvider,
          errorMessage: null,
        });
      } catch (err) {
        if (job.abortController.signal.aborted) return;
        const msg = err instanceof Error ? redactSecrets(err.message) : 'Erro na tradução.';
        emitStatus({
          ...job.latestStatus,
          phaseLabel: 'Erro na tradução',
          isRunning: false,
          errorMessage: msg,
        });
      } finally {
        job.done = true;
        // Keep completed state briefly out of activeJobs so fresh re-runs work cleanly
        setTimeout(() => {
          if (this.activeJobs.get(input.chapterId) === job) {
            this.activeJobs.delete(input.chapterId);
          }
        }, 15_000).unref();
      }
    })();

    return job;
  }

  close(): void {
    for (const job of this.activeJobs.values()) {
      job.abortController.abort();
    }
    this.activeJobs.clear();
  }
}

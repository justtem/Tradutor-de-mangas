import type {
  AppSettingsPublicDto,
  AppSettingsUpdateDto,
  CacheStatsDto,
  ChapterManifestDto,
  MangaChapterDto,
  MangaSummaryDto,
  PageTranslationDto,
  ProviderType,
  ReadingHistoryDto,
} from '@shared/types';

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    ...init,
    headers: {
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...init?.headers,
    },
  });
  if (!res.ok) {
    let message = `Erro HTTP ${res.status}`;
    try {
      const payload = (await res.json()) as { error?: string };
      if (payload.error) message = payload.error;
    } catch {
      // ignore
    }
    throw new Error(message);
  }
  return (await res.json()) as T;
}

export const api = {
  searchManga: (q: string, lang: 'both' | 'en' | 'ja', sort: 'latest' | 'popular') =>
    requestJson<{ results: MangaSummaryDto[] }>(
      `/api/manga/search?q=${encodeURIComponent(q)}&lang=${lang}&sort=${sort}`,
    ),

  getChapters: (mangaId: string, lang: 'both' | 'en' | 'ja' | 'pt-br' = 'both') =>
    requestJson<{ chapters: MangaChapterDto[] }>(
      `/api/manga/${encodeURIComponent(mangaId)}/chapters?lang=${lang}`,
    ),

  getChapterManifest: (chapterId: string) =>
    requestJson<ChapterManifestDto>(`/api/chapters/${encodeURIComponent(chapterId)}/manifest`),

  pageUrl: (chapterId: string, pageIndex: number) =>
    `/api/chapters/${encodeURIComponent(chapterId)}/pages/${pageIndex}`,

  getCachedTranslation: async (
    chapterId: string,
    pageIndex: number,
  ): Promise<PageTranslationDto | null> => {
    const res = await fetch(
      `/api/chapters/${encodeURIComponent(chapterId)}/pages/${pageIndex}/translation`,
    );
    if (res.status === 404) return null;
    if (!res.ok) return null;
    return (await res.json()) as PageTranslationDto;
  },

  translatePage: (
    chapterId: string,
    pageIndex: number,
    payload: { mangaId: string; mangaTitle: string; force?: boolean },
  ) =>
    requestJson<PageTranslationDto>(
      `/api/chapters/${encodeURIComponent(chapterId)}/pages/${pageIndex}/translate`,
      {
        method: 'POST',
        body: JSON.stringify(payload),
      },
    ),

  clearChapterTranslations: (chapterId: string) =>
    requestJson<{ ok: boolean }>(
      `/api/chapters/${encodeURIComponent(chapterId)}/translations`,
      { method: 'DELETE' },
    ),

  chapterStreamUrl: (
    chapterId: string,
    params: { mangaId: string; mangaTitle: string; lang: string; force: boolean },
  ) =>
    `/api/chapters/${encodeURIComponent(chapterId)}/stream?mangaId=${encodeURIComponent(
      params.mangaId,
    )}&mangaTitle=${encodeURIComponent(params.mangaTitle)}&lang=${encodeURIComponent(
      params.lang,
    )}&force=${params.force ? '1' : '0'}`,

  prefetchChapter: (
    chapterId: string,
    payload: { mangaId: string; mangaTitle: string; chapterLanguage: string },
  ) =>
    requestJson<{ state: 'started' | 'already_running' | 'disabled' }>(
      `/api/chapters/${encodeURIComponent(chapterId)}/prefetch`,
      {
        method: 'POST',
        body: JSON.stringify(payload),
      },
    ),

  getPrefetchStatus: (chapterId: string) =>
    requestJson<{ state: 'idle' | 'running' | 'ready' }>(
      `/api/chapters/${encodeURIComponent(chapterId)}/prefetch-status`,
    ),

  getHistory: () => requestJson<{ history: ReadingHistoryDto[] }>('/api/history'),

  saveHistory: (payload: Omit<ReadingHistoryDto, 'updatedAtMs'>) =>
    requestJson<{ ok: boolean }>('/api/history', {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),

  getSettings: () => requestJson<AppSettingsPublicDto>('/api/settings'),

  saveSettings: (payload: AppSettingsUpdateDto) =>
    requestJson<AppSettingsPublicDto>('/api/settings', {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),

  testProvider: (payload: {
    type: ProviderType;
    apiKey?: string;
    model?: string;
    customBaseUrl?: string;
  }) =>
    requestJson<{ ok: boolean; message: string }>('/api/settings/test-provider', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  getCacheStats: () => requestJson<CacheStatsDto>('/api/cache/stats'),

  clearCache: (scope: 'images' | 'all') =>
    requestJson<{ cleared: string; stats: CacheStatsDto }>(
      `/api/cache?scope=${scope}`,
      { method: 'DELETE' },
    ),
};

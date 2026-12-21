export type ProviderType = 'gemini' | 'groq' | 'openrouter' | 'custom_openai';

export type ReadingMode = 'vertical' | 'single';

export interface ProviderSlotPublicDto {
  type: ProviderType;
  enabled: boolean;
  model: string;
  customBaseUrl: string;
  hasApiKey: boolean;
  maskedKey: string;
}

export interface ProviderSlotUpdateDto {
  type: ProviderType;
  enabled: boolean;
  model: string;
  customBaseUrl: string;
  /** If omitted or undefined, keeps existing encrypted key. If empty string "", clears key. */
  apiKey?: string;
}

export interface AppSettingsPublicDto {
  primaryProviderType: ProviderType;
  providers: Record<ProviderType, ProviderSlotPublicDto>;
  batchSizePages: number;
  useGlossary: boolean;
  prefetchNextChapter: boolean;
  dataSaver: boolean;
  readingMode: ReadingMode;
  dimLevel: number;
  defaultLanguagesFilter: string[];
}

export interface AppSettingsUpdateDto {
  primaryProviderType: ProviderType;
  providers: Record<ProviderType, ProviderSlotUpdateDto>;
  batchSizePages: number;
  useGlossary: boolean;
  prefetchNextChapter: boolean;
  dataSaver: boolean;
  readingMode: ReadingMode;
  dimLevel: number;
  defaultLanguagesFilter: string[];
}

export interface ChapterProgressStatusDto {
  chapterId: string;
  phaseLabel: string;
  translatedPages: number;
  totalPages: number;
  totalBubbles: number;
  apiRequestsUsed: number;
  isRunning: boolean;
  providerLabel: string | null;
  errorMessage: string | null;
}

export interface MangaSummaryDto {
  id: string;
  title: string;
  description: string;
  coverUrl: string | null;
  originalLanguage: string;
  availableLanguages: string[];
  status: string;
}

export interface MangaChapterDto {
  id: string;
  mangaId: string;
  volume: string | null;
  chapter: string | null;
  title: string | null;
  language: string;
  pages: number;
  scanlationGroup: string | null;
  publishedAt: string | null;
  displayLabel: string;
  cachedPages: number;
}

export interface ChapterManifestDto {
  chapterId: string;
  pageCount: number;
  dataSaver: boolean;
  translatedPages: number[];
}

export interface NormalizedBox2DDto {
  ymin: number;
  xmin: number;
  ymax: number;
  xmax: number;
}

export interface TranslatedBubbleDto {
  box: NormalizedBox2DDto;
  originalText: string;
  translatedText: string;
  bgColorHex: string;
  textColorHex: string;
}

export interface PageTranslationDto {
  chapterId: string;
  pageIndex: number;
  bubbles: TranslatedBubbleDto[];
  providerUsed: string;
  fromCache: boolean;
}

export interface ReadingHistoryDto {
  mangaId: string;
  title: string;
  coverUrl: string | null;
  lastChapterId: string;
  lastChapterLabel: string;
  lastPageIndex: number;
  totalPages: number;
  updatedAtMs: number;
}

export interface CacheStatsDto {
  imageCacheBytes: number;
  imageCachedPages: number;
  dbBytes: number;
  translatedPages: number;
  translatedChapters: number;
  totalBytes: number;
}

export const PROVIDER_CATALOG: Record<
  ProviderType,
  {
    displayName: string;
    shortName: string;
    defaultBaseUrl: string;
    defaultModel: string;
    suggestedModels: string[];
  }
> = {
  gemini: {
    displayName: 'Google Gemini (Visão + Tradução)',
    shortName: 'Gemini',
    defaultBaseUrl: 'https://generativelanguage.googleapis.com/v1beta/models',
    defaultModel: 'gemini-3.5-flash-lite',
    suggestedModels: [
      'gemini-3.5-flash-lite',
      'gemini-3.6-flash',
      'gemini-3.8-flash',
      'gemini-3.5-flash',
      'gemini-2.5-flash-lite',
    ],
  },
  groq: {
    displayName: 'Groq (Visão + Texto rápido)',
    shortName: 'Groq',
    defaultBaseUrl: 'https://api.groq.com/openai/v1/chat/completions',
    defaultModel: 'qwen/qwen3.8-27b',
    suggestedModels: [
      'qwen/qwen3.8-27b',
      'openai/gpt-oss-120b',
      'openai/gpt-oss-20b',
    ],
  },
  openrouter: {
    displayName: 'OpenRouter',
    shortName: 'OpenRouter',
    defaultBaseUrl: 'https://openrouter.ai/api/v1/chat/completions',
    defaultModel: 'openrouter/free',
    suggestedModels: [
      'openrouter/free',
      'qwen/qwen-2.5-72b-instruct:free',
      'meta-llama/llama-3.3-70b-instruct:free',
    ],
  },
  custom_openai: {
    displayName: 'Outro (OpenAI HTTPS)',
    shortName: 'Outro',
    defaultBaseUrl: '',
    defaultModel: '',
    suggestedModels: [],
  },
};

import { z } from 'zod';

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const providerEnum = z.enum(['gemini', 'groq', 'openrouter', 'custom_openai']);

export const searchQuerySchema = z.object({
  q: z.string().max(120).optional().default(''),
  lang: z.enum(['both', 'en', 'ja']).optional().default('both'),
  sort: z.enum(['latest', 'popular']).optional().default('latest'),
}).strict();

export const mangaIdParamSchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
}).strict();

export const mangaCoverParamSchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
  fileName: z.string().regex(/^[a-zA-Z0-9._-]{1,120}$/, 'Nome de capa inválido.'),
}).strict();

export const chapterIdParamSchema = z.object({
  chapterId: z.string().regex(UUID_RE, 'ID de capítulo inválido.'),
}).strict();

export const chapterPageParamSchema = z.object({
  chapterId: z.string().regex(UUID_RE, 'ID de capítulo inválido.'),
  pageIndex: z.coerce.number().int().min(0).max(2000),
}).strict();

export const translatePageBodySchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
  mangaTitle: z.string().trim().min(1).max(200),
  force: z.boolean().optional().default(false),
}).strict();

export const saveHistoryBodySchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
  title: z.string().trim().min(1).max(220),
  coverUrl: z.string().max(600).nullable().optional().default(null),
  lastChapterId: z.string().regex(UUID_RE, 'ID de capítulo inválido.'),
  lastChapterLabel: z.string().trim().min(1).max(160),
  lastPageIndex: z.number().int().min(0).max(5000),
  totalPages: z.number().int().min(0).max(5000),
}).strict();

const providerSlotUpdateSchema = z.object({
  type: providerEnum,
  enabled: z.boolean(),
  model: z.string().max(140),
  customBaseUrl: z.string().max(400),
  apiKey: z.string().max(400).optional(),
}).strict();

export const updateSettingsBodySchema = z.object({
  primaryProviderType: providerEnum,
  providers: z.object({
    gemini: providerSlotUpdateSchema,
    groq: providerSlotUpdateSchema,
    openrouter: providerSlotUpdateSchema,
    custom_openai: providerSlotUpdateSchema,
  }).strict(),
  batchSizePages: z.number().int().min(1).max(10).optional().default(3),
  useGlossary: z.boolean(),
  prefetchNextChapter: z.boolean().optional().default(true),
  dataSaver: z.boolean(),
  readingMode: z.enum(['vertical', 'single']),
  dimLevel: z.number().min(0).max(0.75),
  defaultLanguagesFilter: z.array(z.enum(['en', 'ja'])).min(1).max(2),
}).strict();

export const chapterPipelineQuerySchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
  mangaTitle: z.string().trim().min(1).max(200),
  lang: z.string().max(16).optional().default('en'),
  force: z.enum(['0', '1', 'true', 'false']).optional().default('0'),
}).strict();

export const prefetchChapterBodySchema = z.object({
  mangaId: z.string().regex(UUID_RE, 'ID de mangá inválido.'),
  mangaTitle: z.string().trim().min(1).max(200),
  chapterLanguage: z.string().max(16).optional().default('en'),
}).strict();

export const testProviderBodySchema = z.object({
  type: providerEnum,
  apiKey: z.string().max(400).optional(),
  model: z.string().max(140).optional(),
  customBaseUrl: z.string().max(400).optional(),
}).strict();

export const clearCacheQuerySchema = z.object({
  scope: z.enum(['images', 'all']).optional().default('images'),
}).strict();

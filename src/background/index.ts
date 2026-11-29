import {
  STORAGE_KEY_CACHE,
  STORAGE_KEY_SETTINGS,
  detectImageMimeFromBytes,
  normalizeImageMimeType,
  parseTranslationResult,
  sanitizeSettings,
  type ExtensionSettings,
  type GetSettingsResponse,
  type PrefetchMangaDexPagesRequest,
  type RuntimeRequest,
  type TranslateImageByDataRequest,
  type TranslateImageByUrlRequest,
  type TranslateImageResponse,
  type TranslationPriority,
  type TranslationResult,
} from "../types/translation";
import {
  TranslatorApiError,
  resetModelCooldowns,
  translateMangaImageWithMeta,
} from "./translatorApi";

const MAX_CACHE_ENTRIES = 80;
const MAX_HIGH_CONCURRENT = 3;
const MAX_LOW_CONCURRENT = 1;
const MAX_IMAGE_BYTES = 10 * 1024 * 1024;
const MAX_BASE64_LENGTH = Math.ceil((MAX_IMAGE_BYTES * 4) / 3) + 16;
const IMAGE_FETCH_TIMEOUT_MS = 20_000;
const TARGET_MAX_IMAGE_EDGE_PX = 1024;
const TARGET_RECOMPRESS_BYTES = 260 * 1024;
const BASE64_PATTERN = /^[A-Za-z0-9+/]+={0,2}$/;
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TRANSLATE_PORT_NAME = "mlt-translate";
const MANGADEX_AT_HOME_TTL_MS = 10 * 60_000;
// Pré-carrega apenas 1 página à frente para economizar cota gratuita (evita HTTP 429 no plano grátis).
const PREFETCH_AHEAD_CHAPTER_PAGES = 1;

class LruTranslationCache {
  private readonly entries = new Map<string, TranslationResult>();

  constructor(private readonly maxEntries: number) {}

  get(key: string): TranslationResult | undefined {
    const value = this.entries.get(key);
    if (value === undefined) {
      return undefined;
    }

    // Promove item acessado para o mais recente (LRU).
    this.entries.delete(key);
    this.entries.set(key, value);
    return value;
  }

  has(key: string): boolean {
    return this.entries.has(key);
  }

  set(key: string, value: TranslationResult): void {
    if (this.entries.has(key)) {
      this.entries.delete(key);
    } else if (this.entries.size >= this.maxEntries) {
      const oldestKey = this.entries.keys().next().value;
      if (oldestKey !== undefined) {
        this.entries.delete(oldestKey);
      }
    }

    this.entries.set(key, value);
  }

  toSerializableEntries(): Array<readonly [string, TranslationResult]> {
    return Array.from(this.entries.entries());
  }

  clear(): void {
    this.entries.clear();
  }
}

/**
 * Permite que a página visível (high) rode imediatamente sem esperar pré-traduções (low),
 * enquanto limita pré-traduções em segundo plano a 1 por vez para evitar rajadas 503.
 */
class PriorityConcurrencyLimiter {
  private activeHigh = 0;
  private activeLow = 0;
  private readonly highQueue: Array<() => void> = [];
  private readonly lowQueue: Array<() => void> = [];

  constructor(
    private readonly maxHigh: number,
    private readonly maxLow: number,
  ) {}

  async run<T>(
    task: () => Promise<T>,
    priority: TranslationPriority = "high",
  ): Promise<T> {
    const canStartNow =
      priority === "high"
        ? this.activeHigh < this.maxHigh
        : this.activeLow < this.maxLow && this.activeHigh + this.activeLow < this.maxHigh;

    if (!canStartNow) {
      await new Promise<void>((resolve) => {
        if (priority === "high") {
          // LIFO para alta prioridade: a página mais recente que o usuário está vendo agora sempre passa na frente de páginas já puladas!
          this.highQueue.unshift(resolve);
        } else {
          this.lowQueue.push(resolve);
        }
      });
    }

    if (priority === "high") {
      this.activeHigh += 1;
    } else {
      this.activeLow += 1;
    }

    try {
      return await task();
    } finally {
      if (priority === "high") {
        this.activeHigh -= 1;
      } else {
        this.activeLow -= 1;
      }
      this.drainQueue();
    }
  }

  private drainQueue(): void {
    while (this.activeHigh < this.maxHigh && this.highQueue.length > 0) {
      const nextHigh = this.highQueue.shift();
      if (nextHigh !== undefined) {
        nextHigh();
      }
    }

    if (
      this.highQueue.length === 0 &&
      this.activeLow < this.maxLow &&
      this.activeHigh + this.activeLow < this.maxHigh &&
      this.lowQueue.length > 0
    ) {
      const nextLow = this.lowQueue.shift();
      if (nextLow !== undefined) {
        nextLow();
      }
    }
  }
}

interface MangaDexChapterManifest {
  readonly baseUrl: string;
  readonly hash: string;
  readonly files: readonly string[];
  readonly qualityPath: "data-saver" | "data";
  readonly fetchedAt: number;
}

const translationCache = new LruTranslationCache(MAX_CACHE_ENTRIES);
const inFlightRequests = new Map<string, Promise<TranslateImageResponse>>();
const translationLimiter = new PriorityConcurrencyLimiter(
  MAX_HIGH_CONCURRENT,
  MAX_LOW_CONCURRENT,
);
const mangaDexChapters = new Map<string, MangaDexChapterManifest>();
const mangaDexChapterFetches = new Map<
  string,
  Promise<MangaDexChapterManifest | null>
>();
let cacheHydrated = false;
let cachePersistTimer: ReturnType<typeof setTimeout> | null = null;

async function ensureCacheHydrated(): Promise<void> {
  if (cacheHydrated || typeof browser === "undefined" || !browser.storage?.local) {
    cacheHydrated = true;
    return;
  }

  cacheHydrated = true;
  try {
    const stored = await browser.storage.local.get(STORAGE_KEY_CACHE);
    const rawEntries = stored[STORAGE_KEY_CACHE];
    if (!Array.isArray(rawEntries)) {
      return;
    }

    for (const item of rawEntries) {
      if (!Array.isArray(item) || item.length !== 2) {
        continue;
      }
      const [key, rawValue] = item;
      if (typeof key !== "string" || key.length === 0 || key.length > 600) {
        continue;
      }
      const validated = parseTranslationResult(rawValue);
      if (validated !== null) {
        translationCache.set(key, validated);
      }
    }
  } catch {
    // Falha ao ler cache persistente não impede a tradução normal.
  }
}

function scheduleCachePersist(): void {
  if (typeof browser === "undefined" || !browser.storage?.local) {
    return;
  }

  if (cachePersistTimer !== null) {
    clearTimeout(cachePersistTimer);
  }

  cachePersistTimer = setTimeout(() => {
    cachePersistTimer = null;
    const entries = translationCache.toSerializableEntries();
    void browser.storage.local.set({ [STORAGE_KEY_CACHE]: entries }).catch(() => {
      // Ignora erro de cota caso o storage esteja temporariamente cheio.
    });
  }, 600);
}

function isPrivateOrLocalHostname(hostname: string): boolean {
  const lower = hostname.toLowerCase();

  if (
    lower === "localhost" ||
    lower.endsWith(".localhost") ||
    lower.endsWith(".local") ||
    lower === "::1" ||
    lower === "[::1]"
  ) {
    return true;
  }

  const ipv4Match = lower.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (!ipv4Match) {
    return false;
  }

  const octets = ipv4Match.slice(1).map((segment) => Number(segment));
  if (octets.some((octet) => !Number.isInteger(octet) || octet > 255)) {
    return true;
  }

  const [a = 0, b = 0] = octets;
  return (
    a === 0 ||
    a === 10 ||
    a === 127 ||
    (a === 169 && b === 254) ||
    (a === 172 && b >= 16 && b <= 31) ||
    (a === 192 && b === 168)
  );
}

export function isSafeRemoteImageUrl(rawUrl: string): boolean {
  if (rawUrl.length === 0 || rawUrl.length > 2048) {
    return false;
  }

  let parsed: URL;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return false;
  }

  if (parsed.protocol !== "https:") {
    return false;
  }

  if (parsed.username.length > 0 || parsed.password.length > 0) {
    return false;
  }

  return !isPrivateOrLocalHostname(parsed.hostname);
}

export function arrayBufferToBase64(buffer: ArrayBuffer): string {
  const bytes = new Uint8Array(buffer);
  const chunkSize = 0x2000;
  let binary = "";

  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    const chunk = bytes.subarray(offset, offset + chunkSize);
    binary += String.fromCharCode(...chunk);
  }

  return btoa(binary);
}

async function hasOriginHostPermission(imageUrl: string): Promise<boolean> {
  if (typeof browser === "undefined" || !browser.permissions?.contains) {
    return true;
  }

  try {
    const parsed = new URL(imageUrl);
    return await browser.permissions.contains({
      origins: [`${parsed.origin}/*`],
    });
  } catch {
    return true;
  }
}

async function maybeOptimizeImageBlob(
  blob: Blob,
): Promise<{ readonly mimeType: string; readonly buffer: ArrayBuffer } | null> {
  if (
    typeof createImageBitmap !== "function" ||
    typeof OffscreenCanvas !== "function"
  ) {
    return null;
  }

  let bitmap: ImageBitmap | null = null;
  try {
    bitmap = await createImageBitmap(blob);
    const maxEdge = Math.max(bitmap.width, bitmap.height);
    const needsResize = maxEdge > TARGET_MAX_IMAGE_EDGE_PX;
    const needsRecompress = blob.size > TARGET_RECOMPRESS_BYTES;

    if (!needsResize && !needsRecompress) {
      return null;
    }

    const scale = needsResize ? TARGET_MAX_IMAGE_EDGE_PX / maxEdge : 1;
    const width = Math.max(1, Math.round(bitmap.width * scale));
    const height = Math.max(1, Math.round(bitmap.height * scale));

    const canvas = new OffscreenCanvas(width, height);
    const ctx = canvas.getContext("2d");
    if (ctx === null) {
      return null;
    }

    ctx.drawImage(bitmap, 0, 0, width, height);
    const outputBlob = await canvas.convertToBlob({
      type: "image/jpeg",
      quality: 0.82,
    });

    if (outputBlob.size === 0 || outputBlob.size >= blob.size && !needsResize) {
      return null;
    }

    return {
      mimeType: "image/jpeg",
      buffer: await outputBlob.arrayBuffer(),
    };
  } catch {
    return null;
  } finally {
    bitmap?.close();
  }
}

async function fetchImageAsBase64(
  imageUrl: string,
): Promise<{ readonly mimeType: string; readonly base64Data: string }> {
  if (!isSafeRemoteImageUrl(imageUrl)) {
    throw new TranslatorApiError(
      "INVALID_IMAGE",
      "URL de imagem inválida ou não permitida.",
    );
  }

  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), IMAGE_FETCH_TIMEOUT_MS);

  let response: Response;
  try {
    response = await fetch(imageUrl, {
      method: "GET",
      credentials: "omit",
      cache: "default",
      signal: controller.signal,
    });
  } catch {
    const permitted = await hasOriginHostPermission(imageUrl);
    if (!permitted) {
      throw new TranslatorApiError(
        "HOST_PERMISSION_DENIED",
        "Permissão de acesso ao host da imagem não concedida (verifique Permissões em about:addons).",
      );
    }

    throw new TranslatorApiError(
      "FETCH_FAILED",
      "Não foi possível baixar a imagem da página para tradução.",
    );
  } finally {
    clearTimeout(timeoutId);
  }

  if (!response.ok) {
    throw new TranslatorApiError(
      "FETCH_FAILED",
      `Falha ao baixar imagem (HTTP ${response.status}).`,
    );
  }

  const contentLengthHeader = response.headers.get("content-length");
  if (contentLengthHeader !== null) {
    const declaredBytes = Number(contentLengthHeader);
    if (Number.isFinite(declaredBytes) && declaredBytes > MAX_IMAGE_BYTES) {
      throw new TranslatorApiError(
        "INVALID_IMAGE",
        "Imagem excede o tamanho máximo suportado para tradução mobile.",
      );
    }
  }

  const blob = await response.blob();
  if (blob.size === 0 || blob.size > MAX_IMAGE_BYTES) {
    throw new TranslatorApiError(
      "INVALID_IMAGE",
      "Imagem vazia ou acima do limite suportado.",
    );
  }

  const rawBuffer = await blob.arrayBuffer();
  const mimeType =
    normalizeImageMimeType(blob.type) ??
    normalizeImageMimeType(response.headers.get("content-type")) ??
    detectImageMimeFromBytes(new Uint8Array(rawBuffer));

  if (mimeType === null) {
    throw new TranslatorApiError(
      "INVALID_IMAGE",
      "Tipo de arquivo da imagem não suportado.",
    );
  }

  const optimized = await maybeOptimizeImageBlob(blob);
  if (optimized !== null) {
    return {
      mimeType: optimized.mimeType,
      base64Data: arrayBufferToBase64(optimized.buffer),
    };
  }

  return {
    mimeType,
    base64Data: arrayBufferToBase64(rawBuffer),
  };
}

async function getStoredSettings(): Promise<ExtensionSettings> {
  const stored = await browser.storage.local.get(STORAGE_KEY_SETTINGS);
  return sanitizeSettings(stored[STORAGE_KEY_SETTINGS]);
}

function buildCacheKey(settings: ExtensionSettings, sourceKey: string): string {
  return `v2|${settings.model}|${settings.thinkingMode}|${settings.sourceLanguage}|${settings.targetLanguage}|${sourceKey}`;
}

function toErrorResponse(error: unknown): TranslateImageResponse {
  if (error instanceof TranslatorApiError) {
    return {
      ok: false,
      errorCode: error.code,
      message: error.message,
    };
  }

  return {
    ok: false,
    errorCode: "API_ERROR",
    message: "Erro inesperado ao traduzir a página.",
  };
}

async function executeCachedTranslation(
  sourceKey: string,
  priority: TranslationPriority,
  loadPayload: () => Promise<{ readonly mimeType: string; readonly base64Data: string }>,
  secondarySourceKey?: string,
): Promise<TranslateImageResponse> {
  await ensureCacheHydrated();
  const settings = await getStoredSettings();

  if (!settings.enabled) {
    return {
      ok: false,
      errorCode: "EXTENSION_DISABLED",
      message: "Tradução automática está desativada nas opções.",
    };
  }

  if (settings.apiKey.length === 0) {
    return {
      ok: false,
      errorCode: "MISSING_API_KEY",
      message: "Informe sua Gemini API Key nas configurações da extensão.",
    };
  }

  const cacheKey = buildCacheKey(settings, sourceKey);
  const secondaryCacheKey =
    secondarySourceKey !== undefined && secondarySourceKey !== sourceKey
      ? buildCacheKey(settings, secondarySourceKey)
      : undefined;

  const cachedResult =
    translationCache.get(cacheKey) ??
    (secondaryCacheKey !== undefined
      ? translationCache.get(secondaryCacheKey)
      : undefined);
  if (cachedResult !== undefined) {
    translationCache.set(cacheKey, cachedResult);
    return {
      ok: true,
      data: cachedResult,
      cached: true,
    };
  }

  const existingInFlight =
    inFlightRequests.get(cacheKey) ??
    (secondaryCacheKey !== undefined
      ? inFlightRequests.get(secondaryCacheKey)
      : undefined);
  if (existingInFlight !== undefined) {
    return existingInFlight;
  }

  const workPromise = translationLimiter
    .run(async (): Promise<TranslateImageResponse> => {
      try {
        const imagePayload = await loadPayload();
        const { result, modelUsed, attempts, usage } =
          await translateMangaImageWithMeta({
            apiKey: settings.apiKey,
            model: settings.model,
            thinkingMode: settings.thinkingMode,
            sourceLanguage: settings.sourceLanguage,
            targetLanguage: settings.targetLanguage,
            mimeType: imagePayload.mimeType,
            base64Data: imagePayload.base64Data,
          });

        translationCache.set(cacheKey, result);
        if (secondaryCacheKey !== undefined) {
          translationCache.set(secondaryCacheKey, result);
        }
        scheduleCachePersist();
        return {
          ok: true,
          data: result,
          cached: false,
          modelUsed,
          attempts,
          usage,
        };
      } catch (error) {
        return toErrorResponse(error);
      }
    }, priority)
    .finally(() => {
      inFlightRequests.delete(cacheKey);
      if (secondaryCacheKey !== undefined) {
        inFlightRequests.delete(secondaryCacheKey);
      }
    });

  inFlightRequests.set(cacheKey, workPromise);
  if (secondaryCacheKey !== undefined) {
    inFlightRequests.set(secondaryCacheKey, workPromise);
  }
  return workPromise;
}

async function getMangaDexChapterManifest(
  chapterId: string,
): Promise<MangaDexChapterManifest | null> {
  const existing = mangaDexChapters.get(chapterId);
  if (
    existing !== undefined &&
    Date.now() - existing.fetchedAt < MANGADEX_AT_HOME_TTL_MS
  ) {
    return existing;
  }

  const pending = mangaDexChapterFetches.get(chapterId);
  if (pending !== undefined) {
    return pending;
  }

  const fetchPromise = (async (): Promise<MangaDexChapterManifest | null> => {
    try {
      const response = await fetch(
        `https://api.mangadex.org/at-home/server/${encodeURIComponent(chapterId)}`,
        { method: "GET", credentials: "omit" },
      );
      if (!response.ok) {
        return null;
      }

      const payload = (await response.json()) as {
        readonly baseUrl?: unknown;
        readonly chapter?: {
          readonly hash?: unknown;
          readonly dataSaver?: unknown;
          readonly data?: unknown;
        };
      };

      const baseUrl = typeof payload.baseUrl === "string" ? payload.baseUrl.replace(/\/+$/, "") : "";
      const hash = typeof payload.chapter?.hash === "string" ? payload.chapter.hash : "";
      const dataSaver = Array.isArray(payload.chapter?.dataSaver)
        ? payload.chapter.dataSaver.filter((f): f is string => typeof f === "string")
        : [];
      const data = Array.isArray(payload.chapter?.data)
        ? payload.chapter.data.filter((f): f is string => typeof f === "string")
        : [];

      if (baseUrl.length === 0 || hash.length === 0) {
        return null;
      }

      const useDataSaver = dataSaver.length > 0;
      const files = useDataSaver ? dataSaver : data;
      if (files.length === 0) {
        return null;
      }

      const manifest: MangaDexChapterManifest = {
        baseUrl,
        hash,
        files,
        qualityPath: useDataSaver ? "data-saver" : "data",
        fetchedAt: Date.now(),
      };
      mangaDexChapters.set(chapterId, manifest);
      return manifest;
    } catch {
      return null;
    } finally {
      mangaDexChapterFetches.delete(chapterId);
    }
  })();

  mangaDexChapterFetches.set(chapterId, fetchPromise);
  return fetchPromise;
}

async function handlePrefetchMangaDexPages(
  request: PrefetchMangaDexPagesRequest,
): Promise<{
  readonly ok: true;
  readonly status: string;
  readonly queuedPages: readonly number[];
}> {
  if (
    !UUID_PATTERN.test(request.chapterId) ||
    !Number.isInteger(request.currentPage) ||
    request.currentPage < 1 ||
    request.currentPage > 2000
  ) {
    return { ok: true, status: "invalid_request", queuedPages: [] };
  }

  await ensureCacheHydrated();
  const settings = await getStoredSettings();
  if (!settings.enabled || settings.apiKey.length === 0) {
    return { ok: true, status: "disabled", queuedPages: [] };
  }

  const manifest = await getMangaDexChapterManifest(request.chapterId);
  if (manifest === null) {
    return { ok: true, status: "manifest_failed", queuedPages: [] };
  }

  const queuedPages: number[] = [];

  for (let offset = 1; offset <= PREFETCH_AHEAD_CHAPTER_PAGES; offset += 1) {
    const nextPageNum = request.currentPage + offset;
    const fileName = manifest.files[nextPageNum - 1];
    if (fileName === undefined) {
      break;
    }

    const sourceKey = `mangadex:${request.chapterId}:${nextPageNum}`;
    const cacheKey = buildCacheKey(settings, sourceKey);
    if (translationCache.has(cacheKey) || inFlightRequests.has(cacheKey)) {
      continue;
    }

    const imageUrl = `${manifest.baseUrl}/${manifest.qualityPath}/${encodeURIComponent(manifest.hash)}/${encodeURIComponent(fileName)}`;
    if (!isSafeRemoteImageUrl(imageUrl)) {
      continue;
    }

    queuedPages.push(nextPageNum);
    // Dispara pré-tradução em baixa prioridade; a página visível sempre tem prioridade máxima.
    void executeCachedTranslation(sourceKey, "low", () =>
      fetchImageAsBase64(imageUrl),
    );
  }

  return {
    ok: true,
    status: queuedPages.length > 0 ? "queued" : "already_cached",
    queuedPages,
  };
}

async function handleTranslateByUrl(
  request: TranslateImageByUrlRequest,
): Promise<TranslateImageResponse> {
  const priority: TranslationPriority =
    request.priority === "low" ? "low" : "high";
  const sourceKey =
    typeof request.logicalCacheKey === "string" &&
    request.logicalCacheKey.trim().length > 0 &&
    request.logicalCacheKey.length <= 512
      ? request.logicalCacheKey.trim()
      : request.imageUrl;
  return executeCachedTranslation(
    sourceKey,
    priority,
    () => fetchImageAsBase64(request.imageUrl),
  );
}

async function handleTranslateByData(
  request: TranslateImageByDataRequest,
): Promise<TranslateImageResponse> {
  const normalizedMime = normalizeImageMimeType(request.mimeType);
  if (
    normalizedMime === null ||
    request.cacheKey.trim().length === 0 ||
    request.cacheKey.length > 512 ||
    request.base64Data.length === 0 ||
    request.base64Data.length > MAX_BASE64_LENGTH ||
    !BASE64_PATTERN.test(request.base64Data)
  ) {
    return {
      ok: false,
      errorCode: "INVALID_IMAGE",
      message: "Dados de imagem inválidos ou acima do limite permitido.",
    };
  }

  const priority: TranslationPriority =
    request.priority === "low" ? "low" : "high";
  const secondaryKey =
    typeof request.secondaryCacheKey === "string" &&
    request.secondaryCacheKey.trim().length > 0 &&
    request.secondaryCacheKey.length <= 512
      ? request.secondaryCacheKey.trim()
      : undefined;
  return executeCachedTranslation(
    request.cacheKey,
    priority,
    async () => ({
      mimeType: normalizedMime,
      base64Data: request.base64Data,
    }),
    secondaryKey,
  );
}

async function handleGetSettings(): Promise<GetSettingsResponse> {
  const settings = await getStoredSettings();
  return {
    ok: true,
    settings: {
      enabled: settings.enabled,
      sourceLanguage: settings.sourceLanguage,
      targetLanguage: settings.targetLanguage,
      model: settings.model,
      thinkingMode: settings.thinkingMode,
      hasApiKey: settings.apiKey.length > 0,
    },
  };
}

function isRuntimeRequest(value: unknown): value is RuntimeRequest {
  if (typeof value !== "object" || value === null || !("type" in value)) {
    return false;
  }

  const record = value as Record<string, unknown>;
  switch (record.type) {
    case "GET_SETTINGS":
      return true;
    case "TRANSLATE_IMAGE_URL":
      return typeof record.imageUrl === "string";
    case "TRANSLATE_IMAGE_DATA":
      return (
        typeof record.cacheKey === "string" &&
        typeof record.mimeType === "string" &&
        typeof record.base64Data === "string"
      );
    case "PREFETCH_MANGADEX_PAGES":
      return (
        typeof record.chapterId === "string" &&
        typeof record.currentPage === "number"
      );
    default:
      return false;
  }
}

function registerBackgroundListeners(): void {
  if (typeof browser === "undefined") {
    return;
  }

  browser.action.onClicked.addListener(() => {
    void browser.runtime.openOptionsPage();
  });

  browser.storage.onChanged.addListener((changes, areaName) => {
    if (areaName === "local" && STORAGE_KEY_SETTINGS in changes) {
      translationCache.clear();
      resetModelCooldowns();
      void browser.storage.local.remove(STORAGE_KEY_CACHE).catch(() => undefined);
    }
  });

  browser.runtime.onMessage.addListener((message: unknown, sender) => {
    if (sender.id !== browser.runtime.id || !isRuntimeRequest(message)) {
      return undefined;
    }

    switch (message.type) {
      case "GET_SETTINGS":
        return handleGetSettings();
      case "TRANSLATE_IMAGE_URL":
        return handleTranslateByUrl(message);
      case "TRANSLATE_IMAGE_DATA":
        return handleTranslateByData(message);
      case "PREFETCH_MANGADEX_PAGES":
        return handlePrefetchMangaDexPages(message);
      default:
        return undefined;
    }
  });

  // Port de longa duração mantém o Event Page MV3 vivo durante chamadas lentas à API Gemini.
  browser.runtime.onConnect.addListener((port) => {
    if (
      port.name !== TRANSLATE_PORT_NAME ||
      port.sender?.id !== browser.runtime.id
    ) {
      port.disconnect();
      return;
    }

    let disconnected = false;
    port.onDisconnect.addListener(() => {
      disconnected = true;
    });

    port.onMessage.addListener((message: unknown) => {
      if (
        typeof message === "object" &&
        message !== null &&
        (message as Record<string, unknown>).type === "PING"
      ) {
        return;
      }

      if (!isRuntimeRequest(message)) {
        return;
      }

      const workPromise: Promise<unknown> =
        message.type === "TRANSLATE_IMAGE_URL"
          ? handleTranslateByUrl(message)
          : message.type === "TRANSLATE_IMAGE_DATA"
            ? handleTranslateByData(message)
            : handleGetSettings();

      void workPromise.then((result) => {
        if (!disconnected) {
          try {
            port.postMessage(result);
          } catch {
            // Porta já encerrada pela aba.
          }
        }
      });
    });
  });
}

registerBackgroundListeners();

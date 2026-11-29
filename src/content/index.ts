import {
  STORAGE_KEY_SETTINGS,
  detectImageMimeFromBytes,
  normalizeImageMimeType,
  type GetSettingsResponse,
  type RuntimeRequest,
  type TranslateImageResponse,
  type TranslationPriority,
} from "../types/translation";
import {
  MangaImageObserver,
  clearImageStatus,
  resolveImageSource,
  setImageStatus,
} from "./observer";
import { OverlayRenderer } from "./overlayRenderer";

const MAX_BLOB_BYTES = 10 * 1024 * 1024;
const MAX_CANVAS_EDGE_PX = 1024;
const TRANSLATE_PORT_NAME = "mlt-translate";
const PORT_KEEPALIVE_INTERVAL_MS = 15_000;
const PREFETCH_AHEAD_PAGES = 1;
const AUTO_RETRY_503_DELAY_MS = 4_000;

let pendingTranslations = 0;
let activeController: ContentController | null = null;

function arrayBufferToBase64(buffer: ArrayBuffer): string {
  const bytes = new Uint8Array(buffer);
  const chunkSize = 0x2000;
  let binary = "";

  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    const chunk = bytes.subarray(offset, offset + chunkSize);
    binary += String.fromCharCode(...chunk);
  }

  return btoa(binary);
}

function captureLoadedImageViaCanvas(
  img: HTMLImageElement,
): { readonly mimeType: string; readonly base64Data: string } | null {
  try {
    const naturalWidth = img.naturalWidth;
    const naturalHeight = img.naturalHeight;
    if (naturalWidth <= 0 || naturalHeight <= 0) {
      return null;
    }

    const scale = Math.min(
      1,
      MAX_CANVAS_EDGE_PX / Math.max(naturalWidth, naturalHeight),
    );
    const width = Math.max(1, Math.round(naturalWidth * scale));
    const height = Math.max(1, Math.round(naturalHeight * scale));

    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;

    const ctx = canvas.getContext("2d");
    if (ctx === null) {
      return null;
    }

    ctx.drawImage(img, 0, 0, width, height);
    const dataUrl = canvas.toDataURL("image/jpeg", 0.82);
    const commaIndex = dataUrl.indexOf(",");
    if (commaIndex === -1) {
      return null;
    }

    const base64Data = dataUrl.slice(commaIndex + 1);
    if (base64Data.length === 0) {
      return null;
    }

    return {
      mimeType: "image/jpeg",
      base64Data,
    };
  } catch {
    return null;
  }
}

async function readSameOriginBlob(
  img: HTMLImageElement,
  blobUrl: string,
): Promise<{ readonly mimeType: string; readonly base64Data: string } | null> {
  // Captura direta da <img> já decodificada produz JPEG leve (~150KB) e evita falha se a blob URL foi revogada.
  const viaCanvas = captureLoadedImageViaCanvas(img);
  if (viaCanvas !== null) {
    return viaCanvas;
  }

  try {
    const response = await fetch(blobUrl);
    if (response.ok) {
      const blob = await response.blob();
      if (blob.size > 0 && blob.size <= MAX_BLOB_BYTES) {
        const buffer = await blob.arrayBuffer();
        const mimeType =
          normalizeImageMimeType(blob.type) ??
          detectImageMimeFromBytes(new Uint8Array(buffer));

        if (mimeType !== null) {
          return {
            mimeType,
            base64Data: arrayBufferToBase64(buffer),
          };
        }
      }
    }
  } catch {
    return null;
  }

  return null;
}

const MANGADEX_CHAPTER_PATH_PATTERN =
  /^\/chapter\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(?:\/(\d+))?/i;

function parseMangaDexChapterPage(): {
  readonly chapterId: string;
  readonly page: number;
} | null {
  if (!window.location.hostname.endsWith("mangadex.org")) {
    return null;
  }

  const match = window.location.pathname.match(MANGADEX_CHAPTER_PATH_PATTERN);
  if (!match?.[1]) {
    return null;
  }

  const parsedPage = match[2] !== undefined ? Number.parseInt(match[2], 10) : 1;
  if (!Number.isInteger(parsedPage) || parsedPage < 1) {
    return null;
  }

  return {
    chapterId: match[1].toLowerCase(),
    page: parsedPage,
  };
}

function countVisibleMangaImages(): number {
  const viewportHeight = window.innerHeight || document.documentElement.clientHeight;
  let count = 0;

  for (const img of document.querySelectorAll("img")) {
    if (img.naturalWidth < 400 || img.naturalHeight < 400) {
      continue;
    }
    const rect = img.getBoundingClientRect();
    if (
      rect.width >= 200 &&
      rect.height >= 200 &&
      rect.bottom > 0 &&
      rect.top < viewportHeight
    ) {
      count += 1;
    }
  }

  return count;
}

async function sendRuntimeMessage<TResponse>(
  request: RuntimeRequest,
): Promise<TResponse | null> {
  try {
    return (await browser.runtime.sendMessage(request)) as TResponse;
  } catch {
    return null;
  }
}

function sendTranslationViaPort(
  request: RuntimeRequest,
): Promise<TranslateImageResponse | null> {
  return new Promise((resolve) => {
    let settled = false;
    let port: browser.runtime.Port;

    try {
      port = browser.runtime.connect({ name: TRANSLATE_PORT_NAME });
    } catch {
      resolve(null);
      return;
    }

    const keepAliveTimer = setInterval(() => {
      try {
        port.postMessage({ type: "PING" });
      } catch {
        // Ignora caso a porta tenha acabado de fechar.
      }
    }, PORT_KEEPALIVE_INTERVAL_MS);

    const finish = (response: TranslateImageResponse | null): void => {
      if (settled) {
        return;
      }
      settled = true;
      clearInterval(keepAliveTimer);
      try {
        port.disconnect();
      } catch {
        // Já desconectada.
      }
      resolve(response);
    };

    port.onMessage.addListener((message: unknown) => {
      if (typeof message === "object" && message !== null && "ok" in message) {
        finish(message as TranslateImageResponse);
      }
    });

    port.onDisconnect.addListener(() => {
      finish(null);
    });

    try {
      port.postMessage(request);
    } catch {
      finish(null);
    }
  });
}

class ContentController {
  private readonly renderer: OverlayRenderer;
  private readonly observer: MangaImageObserver;
  private readonly prefetchedSrcs = new Set<string>();
  private readonly autoRetriedSrcs = new Set<string>();
  private lastTranslatedImg: HTMLImageElement | null = null;
  private prefetchTimer: ReturnType<typeof setTimeout> | null = null;
  private enabled = false;

  constructor() {
    this.renderer = new OverlayRenderer(() => {
      this.observer.retryErroredImages();
    });

    this.observer = new MangaImageObserver({
      onImageVisible: (img, src) => {
        void this.translateImage(img, src);
      },
      onImageSourceChanged: (img) => {
        this.renderer.remove(img);
      },
      onImageRemoved: (img) => {
        this.renderer.remove(img);
      },
      onPreloadCandidateReady: () => {
        this.schedulePrefetchSweep();
      },
    });
  }

  async syncWithSettings(): Promise<void> {
    const response = await sendRuntimeMessage<GetSettingsResponse>({
      type: "GET_SETTINGS",
    });

    if (response === null || !response.ok) {
      return;
    }

    if (!response.settings.enabled) {
      this.disable();
      return;
    }

    this.enable();

    if (!response.settings.hasApiKey) {
      this.renderer.setErrorIndicator("MISSING_API_KEY");
    } else {
      this.renderer.setErrorIndicator(null);
      this.observer.retryErroredImages();
    }
  }

  private enable(): void {
    if (this.enabled) {
      return;
    }

    this.enabled = true;
    this.renderer.mountControls();
    this.observer.start();
  }

  private disable(): void {
    if (!this.enabled) {
      return;
    }

    this.enabled = false;
    this.lastTranslatedImg = null;
    if (this.prefetchTimer !== null) {
      clearTimeout(this.prefetchTimer);
      this.prefetchTimer = null;
    }
    this.prefetchedSrcs.clear();
    this.autoRetriedSrcs.clear();
    this.observer.stop();
    this.renderer.destroy();
  }

  private async translateImage(
    img: HTMLImageElement,
    imageSrc: string,
  ): Promise<void> {
    if (!this.enabled) {
      return;
    }

    pendingTranslations += 1;
    this.renderer.setPendingCount(pendingTranslations);

    const startedAt = performance.now();
    const visibleMangaCount = countVisibleMangaImages();
    const chapterPage =
      visibleMangaCount === 1 ? parseMangaDexChapterPage() : null;
    const logicalCacheKey =
      chapterPage !== null
        ? `mangadex:${chapterPage.chapterId}:${chapterPage.page}`
        : undefined;

    try {
      const response = await this.requestTranslation(
        img,
        imageSrc,
        "high",
        logicalCacheKey,
      );

      // Evita renderizar balões desatualizados se o usuário já trocou de página no SPA,
      // mas limpa "pending" para não travar a imagem caso ela reapareça depois.
      if (
        !this.enabled ||
        !img.isConnected ||
        resolveImageSource(img) !== imageSrc
      ) {
        if (resolveImageSource(img) === imageSrc) {
          clearImageStatus(img);
        }
        return;
      }

      if (response === null) {
        setImageStatus(img, "error", imageSrc);
        const msg = "Sem resposta do background script da extensão.";
        console.warn("[Manga Live Translator]", "API_ERROR", msg);
        this.renderer.setErrorIndicator("API_ERROR", msg);
        return;
      }

      if (!response.ok) {
        setImageStatus(img, "error", imageSrc);
        console.warn("[Manga Live Translator]", response.errorCode, response.message);
        this.renderer.setErrorIndicator(response.errorCode, response.message);

        // Em pico temporário (503 ou 429), agenda 1 nova tentativa automática silenciosa se o usuário ainda estiver nessa página.
        const isTransientOverload =
          response.errorCode === "RATE_LIMITED" ||
          (response.errorCode === "API_ERROR" &&
            (response.message.includes("HTTP 503") || response.message.includes("UNAVAILABLE")));
        if (isTransientOverload && !this.autoRetriedSrcs.has(imageSrc)) {
          this.autoRetriedSrcs.add(imageSrc);
          const retryDelayMs =
            response.errorCode === "RATE_LIMITED" ? 6_000 : AUTO_RETRY_503_DELAY_MS;
          setTimeout(() => {
            if (
              this.enabled &&
              img.isConnected &&
              resolveImageSource(img) === imageSrc
            ) {
              this.observer.retryErroredImages();
            }
          }, retryDelayMs);
        }
        return;
      }

      this.autoRetriedSrcs.delete(imageSrc);
      this.lastTranslatedImg = img;
      setImageStatus(img, "done", imageSrc);
      this.renderer.setErrorIndicator(null);
      this.renderer.render(img, response.data);
      const elapsedMs = Math.round(performance.now() - startedAt);
      const usageInfo =
        response.usage !== undefined
          ? `, api=${response.usage.apiMs}ms, tokens(in=${response.usage.promptTokens ?? "?"}, thought=${response.usage.thoughtTokens ?? 0}, out=${response.usage.outputTokens ?? "?"})`
          : "";
      const sourceLabel = response.cached
        ? "cache"
        : `API, modelo=${response.modelUsed ?? "?"}, tentativas=${response.attempts ?? 1}${usageInfo}`;
      console.info(
        `[Manga Live Translator] página traduzida em ${elapsedMs}ms (${sourceLabel}, ${response.data.bubbles.length} balões, modo=${logicalCacheKey ? `pág.${chapterPage?.page}` : `multi(${visibleMangaCount})`})`,
      );

      this.prefetchUpcomingPages(img);
    } finally {
      pendingTranslations = Math.max(0, pendingTranslations - 1);
      this.renderer.setPendingCount(pendingTranslations);
    }
  }

  private schedulePrefetchSweep(): void {
    if (!this.enabled || this.lastTranslatedImg === null || this.prefetchTimer !== null) {
      return;
    }

    this.prefetchTimer = setTimeout(() => {
      this.prefetchTimer = null;
      if (this.enabled && this.lastTranslatedImg !== null) {
        this.prefetchUpcomingPages(this.lastTranslatedImg);
      }
    }, 350);
  }

  private prefetchUpcomingPages(currentImg: HTMLImageElement): void {
    if (!this.enabled) {
      return;
    }

    const upcoming = this.observer.getUpcomingPrefetchCandidates(
      currentImg,
      PREFETCH_AHEAD_PAGES,
    );

    for (const candidate of upcoming) {
      if (this.prefetchedSrcs.has(candidate.src)) {
        continue;
      }

      this.prefetchedSrcs.add(candidate.src);
      if (this.prefetchedSrcs.size > 80) {
        const oldest = this.prefetchedSrcs.values().next().value;
        if (oldest !== undefined) {
          this.prefetchedSrcs.delete(oldest);
        }
      }

      // Pré-aquece o cache LRU no background em baixa prioridade (sem alterar o indicador visual).
      void this.requestTranslation(candidate.img, candidate.src, "low");
    }
  }

  private async requestTranslation(
    img: HTMLImageElement,
    imageSrc: string,
    priority: TranslationPriority,
    logicalCacheKey?: string,
  ): Promise<TranslateImageResponse | null> {
    if (imageSrc.startsWith("https://")) {
      return sendTranslationViaPort({
        type: "TRANSLATE_IMAGE_URL",
        imageUrl: imageSrc,
        logicalCacheKey,
        priority,
      });
    }

    if (imageSrc.startsWith("blob:")) {
      const blobPayload = await readSameOriginBlob(img, imageSrc);
      if (blobPayload === null) {
        return {
          ok: false,
          errorCode: "FETCH_FAILED",
          message: "Não foi possível ler a imagem blob da página.",
        };
      }

      return sendTranslationViaPort({
        type: "TRANSLATE_IMAGE_DATA",
        cacheKey: logicalCacheKey ?? `blob:${imageSrc}`,
        ...(logicalCacheKey !== undefined ? { secondaryCacheKey: `blob:${imageSrc}` } : {}),
        mimeType: blobPayload.mimeType,
        base64Data: blobPayload.base64Data,
        priority,
      });
    }

    return {
      ok: false,
      errorCode: "INVALID_IMAGE",
      message: "Protocolo de imagem não suportado.",
    };
  }
}

function bootstrap(): void {
  if (typeof browser === "undefined" || window.top !== window) {
    return;
  }

  activeController = new ContentController();
  void activeController.syncWithSettings();

  browser.storage.onChanged.addListener((changes, areaName) => {
    if (areaName === "local" && STORAGE_KEY_SETTINGS in changes) {
      void activeController?.syncWithSettings();
    }
  });
}

bootstrap();

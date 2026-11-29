import type { ImageTranslationStatus } from "../types/translation";

export const MIN_MANGA_IMAGE_WIDTH = 400;
export const MIN_MANGA_IMAGE_HEIGHT = 400;
export const MIN_RENDERED_DIMENSION_PX = 200;

const ATTR_STATUS = "data-mlt-status";
const ATTR_SRC = "data-mlt-src";
const ATTR_STATUS_AT = "data-mlt-status-at";
const ATTR_IGNORE = "data-mlt-ignore";
const ERROR_RETRY_COOLDOWN_MS = 5_000;
const STALE_PENDING_MS = 25_000;
const VISIBILITY_SWEEP_INTERVAL_MS = 1_200;

export interface MangaImageObserverCallbacks {
  readonly onImageVisible: (img: HTMLImageElement, src: string) => void;
  readonly onImageSourceChanged: (img: HTMLImageElement) => void;
  readonly onImageRemoved: (img: HTMLImageElement) => void;
  readonly onPreloadCandidateReady?: () => void;
}

export function isEligibleDimensions(
  naturalWidth: number,
  naturalHeight: number,
): boolean {
  return (
    Number.isFinite(naturalWidth) &&
    Number.isFinite(naturalHeight) &&
    naturalWidth >= MIN_MANGA_IMAGE_WIDTH &&
    naturalHeight >= MIN_MANGA_IMAGE_HEIGHT
  );
}

export function getImageStatus(
  img: HTMLImageElement,
): ImageTranslationStatus | null {
  const value = img.getAttribute(ATTR_STATUS);
  if (value === "pending" || value === "done" || value === "error") {
    return value;
  }
  return null;
}

export function setImageStatus(
  img: HTMLImageElement,
  status: ImageTranslationStatus,
  src?: string,
): void {
  img.setAttribute(ATTR_STATUS, status);
  if (src !== undefined) {
    img.setAttribute(ATTR_SRC, src);
  }
  img.setAttribute(ATTR_STATUS_AT, String(Date.now()));
}

export function clearImageStatus(img: HTMLImageElement): void {
  img.removeAttribute(ATTR_STATUS);
  img.removeAttribute(ATTR_SRC);
  img.removeAttribute(ATTR_STATUS_AT);
}

export function resolveImageSource(img: HTMLImageElement): string {
  return (img.currentSrc || img.src || "").trim();
}

export class MangaImageObserver {
  private intersectionObserver: IntersectionObserver | null = null;
  private mutationObserver: MutationObserver | null = null;
  private visibilitySweepTimer: ReturnType<typeof setInterval> | null = null;
  private readonly observedImages = new Set<HTMLImageElement>();
  private readonly pendingLoadListeners = new WeakSet<HTMLImageElement>();
  private running = false;

  constructor(private readonly callbacks: MangaImageObserverCallbacks) {}

  start(): void {
    if (this.running) {
      return;
    }

    this.running = true;

    this.intersectionObserver = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) {
            continue;
          }

          const target = entry.target;
          if (target instanceof HTMLImageElement) {
            this.evaluateImage(target);
          }
        }
      },
      {
        // Pré-traduz até ~2 telas à frente no scroll vertical (Long Strip) para parecer instantâneo.
        rootMargin: "300px 0px 1800px 0px",
        threshold: 0.02,
      },
    );

    this.mutationObserver = new MutationObserver((mutations) => {
      for (const mutation of mutations) {
        if (
          mutation.type === "attributes" &&
          mutation.target instanceof HTMLImageElement
        ) {
          this.handleAttributeMutation(mutation.target);
          continue;
        }

        if (mutation.type === "childList") {
          for (const node of mutation.addedNodes) {
            this.scanNodeForImages(node);
          }

          for (const node of mutation.removedNodes) {
            this.handleRemovedNode(node);
          }
        }
      }
    });

    const observeRoot = document.body ?? document.documentElement;
    if (observeRoot !== null) {
      this.scanNodeForImages(observeRoot);
      this.mutationObserver.observe(observeRoot, {
        childList: true,
        subtree: true,
        attributes: true,
        attributeFilter: ["src", "srcset"],
      });
    }

    // Watchdog leve (1.2s): captura trocas de página/capítulo via display:none/class no Firefox Android
    // mesmo quando o IntersectionObserver não re-dispara após uma troca rápida.
    this.visibilitySweepTimer = setInterval(() => {
      this.sweepVisibleImages();
    }, VISIBILITY_SWEEP_INTERVAL_MS);
  }

  stop(): void {
    if (!this.running) {
      return;
    }

    this.running = false;
    if (this.visibilitySweepTimer !== null) {
      clearInterval(this.visibilitySweepTimer);
      this.visibilitySweepTimer = null;
    }
    this.intersectionObserver?.disconnect();
    this.intersectionObserver = null;
    this.mutationObserver?.disconnect();
    this.mutationObserver = null;
    this.observedImages.clear();
  }

  private sweepVisibleImages(): void {
    if (!this.running) {
      return;
    }

    // Garante que qualquer <img> nova inserida na troca de capítulo do SPA seja rastreada.
    const root = document.body ?? document.documentElement;
    if (root !== null) {
      this.scanNodeForImages(root);
    }

    for (const img of Array.from(this.observedImages)) {
      if (!img.isConnected) {
        this.untrackImage(img);
        continue;
      }

      if (this.isNearViewport(img)) {
        this.evaluateImage(img);
      }
    }
  }

  retryErroredImages(): void {
    if (!this.running) {
      return;
    }

    for (const img of this.observedImages) {
      if (!img.isConnected) {
        this.observedImages.delete(img);
        continue;
      }

      if (getImageStatus(img) === "error") {
        clearImageStatus(img);
        if (this.isNearViewport(img)) {
          this.evaluateImage(img);
        }
      }
    }
  }

  /**
   * Retorna as próximas imagens de mangá já pré-carregadas no DOM (inclusive ocultas no modo
   * Página Única / Tela Cheia do MangaDex) para aquecer o cache em segundo plano.
   */
  getUpcomingPrefetchCandidates(
    afterImg: HTMLImageElement,
    limit: number,
  ): Array<{ readonly img: HTMLImageElement; readonly src: string }> {
    if (!this.running || limit <= 0) {
      return [];
    }

    const candidates: Array<{ readonly img: HTMLImageElement; readonly src: string }> = [];
    const allImages = Array.from(document.querySelectorAll("img"));
    const startIdx = allImages.indexOf(afterImg);
    const ordered =
      startIdx >= 0
        ? [...allImages.slice(startIdx + 1), ...allImages.slice(0, startIdx)]
        : allImages;

    for (const img of ordered) {
      if (candidates.length >= limit) {
        break;
      }

      if (
        img === afterImg ||
        !img.isConnected ||
        img.hasAttribute(ATTR_IGNORE) ||
        getImageStatus(img) !== null
      ) {
        continue;
      }

      const src = resolveImageSource(img);
      if (src.length === 0) {
        continue;
      }

      if (!img.complete || !isEligibleDimensions(img.naturalWidth, img.naturalHeight)) {
        continue;
      }

      candidates.push({ img, src });
    }

    return candidates;
  }

  private scanNodeForImages(node: Node): void {
    if (node instanceof HTMLImageElement) {
      this.trackImage(node);
      return;
    }

    if (node instanceof Element) {
      const images = node.querySelectorAll("img");
      for (const img of images) {
        this.trackImage(img);
      }
    }
  }

  private handleRemovedNode(node: Node): void {
    if (node instanceof HTMLImageElement) {
      this.untrackImage(node);
      return;
    }

    if (node instanceof Element) {
      const images = node.querySelectorAll("img");
      for (const img of images) {
        this.untrackImage(img);
      }
    }
  }

  private trackImage(img: HTMLImageElement): void {
    if (img.hasAttribute(ATTR_IGNORE) || this.observedImages.has(img)) {
      return;
    }

    this.observedImages.add(img);
    this.intersectionObserver?.observe(img);

    if (img.complete) {
      if (isEligibleDimensions(img.naturalWidth, img.naturalHeight)) {
        this.callbacks.onPreloadCandidateReady?.();
      }
    } else {
      this.attachPreloadReadyListener(img);
    }
  }

  private attachPreloadReadyListener(img: HTMLImageElement): void {
    img.addEventListener(
      "load",
      () => {
        if (
          this.running &&
          img.isConnected &&
          isEligibleDimensions(img.naturalWidth, img.naturalHeight)
        ) {
          this.callbacks.onPreloadCandidateReady?.();
        }
      },
      { once: true },
    );
  }

  private untrackImage(img: HTMLImageElement): void {
    if (!this.observedImages.has(img)) {
      return;
    }

    this.observedImages.delete(img);
    this.intersectionObserver?.unobserve(img);
    this.callbacks.onImageRemoved(img);
  }

  private handleAttributeMutation(img: HTMLImageElement): void {
    if (img.hasAttribute(ATTR_IGNORE)) {
      return;
    }

    if (!this.observedImages.has(img)) {
      this.trackImage(img);
    }

    const currentSrc = resolveImageSource(img);
    const previousSrc = img.getAttribute(ATTR_SRC);

    if (previousSrc !== null && previousSrc !== currentSrc) {
      clearImageStatus(img);
      this.callbacks.onImageSourceChanged(img);
    }

    if (currentSrc.length > 0 && this.isNearViewport(img)) {
      this.evaluateImage(img);
    } else if (currentSrc.length > 0) {
      if (img.complete && isEligibleDimensions(img.naturalWidth, img.naturalHeight)) {
        this.callbacks.onPreloadCandidateReady?.();
      } else {
        this.attachPreloadReadyListener(img);
      }
    }
  }

  private evaluateImage(img: HTMLImageElement): void {
    if (!this.running || !img.isConnected || img.hasAttribute(ATTR_IGNORE)) {
      return;
    }

    const src = resolveImageSource(img);
    if (src.length === 0) {
      return;
    }

    const status = getImageStatus(img);
    const recordedSrc = img.getAttribute(ATTR_SRC);

    if (status !== null && recordedSrc === src) {
      if (status === "done") {
        return;
      }

      const statusAt = Number(img.getAttribute(ATTR_STATUS_AT) ?? "0");
      const elapsed = Number.isFinite(statusAt) ? Date.now() - statusAt : 0;

      if (status === "pending") {
        // Libera "pending" travado após 25s (ex.: troca rápida de página ou queda de rede mobile).
        if (elapsed < STALE_PENDING_MS) {
          return;
        }
        clearImageStatus(img);
      } else if (status === "error") {
        // Permite re-traduzir automaticamente uma página que falhou (ex.: 429/503) ao voltar para ela após 5s.
        if (elapsed < ERROR_RETRY_COOLDOWN_MS) {
          return;
        }
        clearImageStatus(img);
      }
    }

    if (!img.complete) {
      this.attachLoadListener(img);
      return;
    }

    if (!isEligibleDimensions(img.naturalWidth, img.naturalHeight)) {
      return;
    }

    const rect = img.getBoundingClientRect();
    if (
      rect.width < MIN_RENDERED_DIMENSION_PX ||
      rect.height < MIN_RENDERED_DIMENSION_PX
    ) {
      return;
    }

    setImageStatus(img, "pending", src);
    this.callbacks.onImageVisible(img, src);
  }

  private attachLoadListener(img: HTMLImageElement): void {
    if (this.pendingLoadListeners.has(img)) {
      return;
    }

    this.pendingLoadListeners.add(img);
    img.addEventListener(
      "load",
      () => {
        this.pendingLoadListeners.delete(img);
        if (this.running && img.isConnected && this.isNearViewport(img)) {
          this.evaluateImage(img);
        }
      },
      { once: true },
    );
  }

  private isNearViewport(img: HTMLImageElement): boolean {
    const rect = img.getBoundingClientRect();
    if (rect.width === 0 && rect.height === 0) {
      return false;
    }

    const viewportHeight = window.innerHeight || document.documentElement.clientHeight;
    return rect.bottom >= -200 && rect.top <= viewportHeight + 350;
  }
}

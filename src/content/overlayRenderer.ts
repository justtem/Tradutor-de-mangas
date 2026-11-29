import {
  isValidHexColor,
  isValidNormalizedBox,
  type NormalizedBox2D,
  type TranslatedBubble,
  type TranslationErrorCode,
  type TranslationResult,
} from "../types/translation";
import {
  inpaintBubblesToCanvas,
  type InpaintedBubbleLayout,
} from "./bubbleInpainter";

export interface BubblePercentageBox {
  readonly topPercent: number;
  readonly leftPercent: number;
  readonly widthPercent: number;
  readonly heightPercent: number;
}

interface RenderedOverlayRecord {
  readonly img: HTMLImageElement;
  readonly container: HTMLDivElement;
  readonly bubbles: readonly HTMLDivElement[];
  readonly resizeObserver: ResizeObserver;
  lastWidth: number;
  lastHeight: number;
}

const MAX_FONT_SIZE_PX = 24;
const AUTO_FIT_ITERATIONS = 9;
const SOFT_HYPHEN = "\u00AD";

const VOWELS = "aeiouáéíóúâêôãõàüAEIOUÁÉÍÓÚÂÊÔÃÕÀÜ";
const INSEPARABLE_CLUSTERS: ReadonlySet<string> = new Set([
  "bl", "br", "cl", "cr", "dr", "fl", "fr", "gl", "gr",
  "pl", "pr", "tl", "tr", "vr", "ch", "lh", "nh", "qu", "gu",
]);

function isVowelChar(ch: string): boolean {
  return ch.length === 1 && VOWELS.includes(ch);
}

function isLetterChar(ch: string): boolean {
  return /[a-zA-ZÀ-ÿ]/.test(ch);
}

/**
 * Insere hífens suaves (\u00AD) em pontos silábicos válidos de palavras longas em PT-BR (>= 8 letras).
 * O hífen suave fica invisível quando a palavra cabe em 1 linha e exibe "-" apenas se quebrar.
 */
export function hyphenatePortugueseWord(word: string): string {
  // Separa pontuação inicial/final para hifenizar apenas o núcleo alfabético.
  const match = word.match(/^([^a-zA-ZÀ-ÿ]*)([a-zA-ZÀ-ÿ]+)([^a-zA-ZÀ-ÿ]*)$/);
  if (!match) {
    return word;
  }

  const prefix = match[1] ?? "";
  const core = match[2] ?? "";
  const suffix = match[3] ?? "";

  if (core.length < 8) {
    return word;
  }

  const lower = core.toLowerCase();
  const breakPositions = new Set<number>();

  let i = 0;
  while (i < core.length) {
    if (!isVowelChar(core[i]!)) {
      i += 1;
      continue;
    }

    // Avança por vogais consecutivas (ditongo/tritongo simples).
    let vEnd = i;
    while (vEnd + 1 < core.length && isVowelChar(core[vEnd + 1]!)) {
      vEnd += 1;
    }

    // Conta consoantes até a próxima vogal.
    const cStart = vEnd + 1;
    let cEnd = cStart;
    while (cEnd < core.length && !isVowelChar(core[cEnd]!) && isLetterChar(core[cEnd]!)) {
      cEnd += 1;
    }

    if (cEnd >= core.length) {
      break;
    }

    const cCount = cEnd - cStart;
    let splitAt = -1;

    if (cCount === 1) {
      // V + C + V -> quebra antes da consoante (ex.: ca-sa, co-mu-ni-ca-ções).
      splitAt = cStart;
    } else if (cCount === 2) {
      const pair = lower.slice(cStart, cEnd);
      if (INSEPARABLE_CLUSTERS.has(pair)) {
        splitAt = cStart;
      } else {
        // Inclui rr, ss, ns, rt, pt, st, etc. -> separa no meio (ex.: in-ter-cep-ta-das, pro-fis-si-o-nal).
        splitAt = cStart + 1;
      }
    } else if (cCount >= 3) {
      const lastPair = lower.slice(cEnd - 2, cEnd);
      splitAt = INSEPARABLE_CLUSTERS.has(lastPair) ? cEnd - 2 : cEnd - 1;
    }

    if (splitAt >= 2 && splitAt <= core.length - 2) {
      breakPositions.add(splitAt);
    }

    i = cEnd;
  }

  if (breakPositions.size === 0) {
    return word;
  }

  let out = "";
  for (let idx = 0; idx < core.length; idx += 1) {
    if (breakPositions.has(idx)) {
      out += SOFT_HYPHEN;
    }
    out += core[idx]!;
  }

  return `${prefix}${out}${suffix}`;
}

export function hyphenatePortugueseText(text: string): string {
  return text
    .split(/(\s+)/)
    .map((token) => (token.trim().length >= 8 ? hyphenatePortugueseWord(token) : token))
    .join("");
}

export function computeComfortableMinFontPx(pageWidthPx: number): number {
  if (!Number.isFinite(pageWidthPx) || pageWidthPx <= 0) {
    return 11;
  }
  // Garante fonte sempre legível sem forçar a vista: ~12px no desktop e ~10px no celular.
  return Math.max(10, Math.min(13, Math.round(pageWidthPx * 0.0155)));
}

export function expandBubbleBox(box: NormalizedBox2D): NormalizedBox2D {
  const [ymin, xmin, ymax, xmax] = box;
  const width = xmax - xmin;
  const height = ymax - ymin;

  // Expande levemente a máscara para cobrir letras nas extremidades do balão sem invadir o traço externo.
  const padX = Math.min(20, Math.max(8, Math.round(width * 0.1)));
  const padY = Math.min(24, Math.max(10, Math.round(height * 0.14)));

  const nextYmin = Math.max(0, ymin - padY);
  const nextXmin = Math.max(0, xmin - padX);
  const nextYmax = Math.min(1000, ymax + padY);
  const nextXmax = Math.min(1000, xmax + padX);

  return [nextYmin, nextXmin, nextYmax, nextXmax];
}

export function boxToPercentages(box: NormalizedBox2D): BubblePercentageBox {
  const [ymin, xmin, ymax, xmax] = box;
  return {
    topPercent: Number((ymin / 10).toFixed(2)),
    leftPercent: Number((xmin / 10).toFixed(2)),
    heightPercent: Number(((ymax - ymin) / 10).toFixed(2)),
    widthPercent: Number(((xmax - xmin) / 10).toFixed(2)),
  };
}

export function computeMaxFontSizePx(
  bubbleWidthPx: number,
  bubbleHeightPx: number,
  pageWidthPx?: number,
  textLength?: number,
): number {
  const smallestAxis = Math.min(bubbleWidthPx, bubbleHeightPx);
  const scaled = Math.floor(smallestAxis * 0.32);
  let maxPx = Math.max(7, Math.min(MAX_FONT_SIZE_PX, scaled));

  // Mantém tipografia consistente com a largura real da página de mangá (estilo lettering).
  if (typeof pageWidthPx === "number" && Number.isFinite(pageWidthPx) && pageWidthPx > 0) {
    const isShortExclamation = typeof textLength === "number" && textLength <= 14;
    const pageCap = Math.round(pageWidthPx * (isShortExclamation ? 0.025 : 0.019));
    const boundedPageCap = Math.max(11, Math.min(20, pageCap));
    maxPx = Math.min(maxPx, boundedPageCap);
  }

  return Math.max(7, maxPx);
}

function tryBinaryFitFont(
  bubbleEl: HTMLDivElement,
  textNode: HTMLElement | null,
  minPx: number,
  maxPx: number,
): number | null {
  if (minPx > maxPx) {
    return null;
  }

  // Usa passos de 0.5px em telas pequenas (mobile) para aproveitar melhor o espaço sem cortar linhas.
  let low = Math.round(minPx * 2);
  let high = Math.round(maxPx * 2);
  let best: number | null = null;

  for (let i = 0; i < AUTO_FIT_ITERATIONS + 2 && low <= high; i += 1) {
    const midHalf = Math.floor((low + high) / 2);
    const sizePx = midHalf / 2;
    bubbleEl.style.fontSize = `${sizePx}px`;

    const fitsHeight =
      bubbleEl.scrollHeight <= bubbleEl.clientHeight + 1 &&
      (textNode === null || textNode.scrollHeight <= bubbleEl.clientHeight + 1);
    const fitsWidth =
      bubbleEl.scrollWidth <= bubbleEl.clientWidth + 1 &&
      (textNode === null || textNode.scrollWidth <= textNode.clientWidth + 1);

    if (fitsHeight && fitsWidth) {
      best = sizePx;
      low = midHalf + 1;
    } else {
      high = midHalf - 1;
    }
  }

  return best;
}

function fitBubbleText(bubbleEl: HTMLDivElement, pageWidthPx: number): void {
  const width = bubbleEl.clientWidth;
  const height = bubbleEl.clientHeight;
  if (width < 8 || height < 8) {
    return;
  }

  const textNode = bubbleEl.firstElementChild as HTMLElement | null;
  const rawText = bubbleEl.dataset.mltRawText ?? bubbleEl.textContent ?? "";
  const textLength = rawText.trim().length;

  // No celular (tela estreita com alta densidade de pixels), permite descer até 5px CSS para caber inteiro sem cortar.
  const isCompactScreen = pageWidthPx > 0 && pageWidthPx < 560;
  const preferredMinPx = isCompactScreen ? 5 : 7.5;
  const absoluteMinPx = isCompactScreen ? 4.5 : 6.5;

  if (textNode !== null) {
    textNode.textContent = rawText;
  }
  bubbleEl.style.overflow = "hidden";
  bubbleEl.style.overflowWrap = "normal";
  bubbleEl.style.wordBreak = "normal";
  bubbleEl.style.hyphens = "none";
  bubbleEl.style.lineHeight = "1.14";

  const maxPx = Math.max(
    preferredMinPx,
    computeMaxFontSizePx(width, height, pageWidthPx, textLength),
  );

  // 1. Tenta palavras inteiras com espaçamento normal.
  const cleanFit = tryBinaryFitFont(bubbleEl, textNode, preferredMinPx, maxPx);
  if (cleanFit !== null) {
    bubbleEl.style.fontSize = `${cleanFit}px`;
    return;
  }

  // 2. Se faltou pouco na vertical (balão cheio no mobile), aperta levemente o line-height e tenta até o piso mínimo.
  bubbleEl.style.lineHeight = "1.06";
  const tightFit = tryBinaryFitFont(bubbleEl, textNode, absoluteMinPx, preferredMinPx);
  if (tightFit !== null) {
    bubbleEl.style.fontSize = `${tightFit}px`;
    return;
  }

  // 3. Último recurso: mantém no piso mínimo (nunca sobe de volta para 8px!) e libera quebra só se necessário.
  bubbleEl.style.overflowWrap = "break-word";
  const wrappedFit = tryBinaryFitFont(bubbleEl, textNode, absoluteMinPx, preferredMinPx);
  bubbleEl.style.fontSize = `${wrappedFit ?? absoluteMinPx}px`;
}

function createBubbleElement(
  bubble: TranslatedBubble,
  inpaintedLayout?: InpaintedBubbleLayout,
): HTMLDivElement | null {
  if (
    !isValidNormalizedBox(bubble.box_2d) ||
    !isValidHexColor(bubble.bg_color) ||
    !isValidHexColor(bubble.text_color)
  ) {
    return null;
  }

  const coords =
    inpaintedLayout !== undefined
      ? inpaintedLayout
      : boxToPercentages(bubble.box_2d);
  const bubbleEl = document.createElement("div");

  const origTop = `${coords.topPercent}%`;
  const origLeft = `${coords.leftPercent}%`;
  const origWidth = `${coords.widthPercent}%`;
  const origHeight = `${coords.heightPercent}%`;

  bubbleEl.lang = "pt-BR";
  bubbleEl.dataset.mltRawText = bubble.translated_text;
  bubbleEl.dataset.mltOrigTop = origTop;
  bubbleEl.dataset.mltOrigLeft = origLeft;
  bubbleEl.dataset.mltOrigWidth = origWidth;
  bubbleEl.dataset.mltOrigHeight = origHeight;
  bubbleEl.dataset.mltBgColor = bubble.bg_color;
  bubbleEl.dataset.mltTextColor = bubble.text_color;
  bubbleEl.dataset.mltInpainted = inpaintedLayout?.inpainted ? "true" : "false";

  bubbleEl.style.position = "absolute";
  bubbleEl.style.top = origTop;
  bubbleEl.style.left = origLeft;
  bubbleEl.style.width = origWidth;
  bubbleEl.style.height = origHeight;
  bubbleEl.style.color = bubble.text_color;

  if (inpaintedLayout?.inpainted) {
    // O fundo do balão já foi limpo pixel-a-pixel no canvas preservando o contorno original!
    bubbleEl.style.backgroundColor = "transparent";
    bubbleEl.style.padding = "0px 1px";
  } else {
    // Texto flutuante sem balão fechado: caixa nítida de legenda, sem blur.
    const isDark = bubble.text_color.toUpperCase() === "#FFFFFF";
    bubbleEl.style.backgroundColor = bubble.bg_color;
    bubbleEl.style.borderRadius = "8px";
    bubbleEl.style.border = isDark
      ? "1.5px solid rgba(255, 255, 255, 0.38)"
      : "1.5px solid rgba(24, 24, 27, 0.78)";
    bubbleEl.style.boxShadow = "none";
    bubbleEl.style.padding = "3px 6px";
  }

  bubbleEl.style.boxSizing = "border-box";
  bubbleEl.style.display = "flex";
  bubbleEl.style.alignItems = "center";
  bubbleEl.style.justifyContent = "center";
  bubbleEl.style.textAlign = "center";
  bubbleEl.style.fontFamily =
    '"Trebuchet MS", "Segoe UI", system-ui, -apple-system, Roboto, sans-serif';
  bubbleEl.style.fontWeight = "700";
  bubbleEl.style.lineHeight = "1.14";
  bubbleEl.style.letterSpacing = "0.01em";
  bubbleEl.style.overflow = "hidden";
  bubbleEl.style.overflowWrap = "normal";
  bubbleEl.style.wordBreak = "normal";
  bubbleEl.style.pointerEvents = "none";
  bubbleEl.style.userSelect = "none";

  const textNode = document.createElement("span");
  textNode.style.display = "block";
  textNode.style.width = "100%";
  textNode.style.maxWidth = "100%";
  textNode.style.pointerEvents = "none";
  // Prevenção estrita de XSS: apenas textContent, nunca innerHTML.
  textNode.textContent = bubble.translated_text;

  bubbleEl.appendChild(textNode);
  return bubbleEl;
}

function getErrorHint(errorCode: TranslationErrorCode): string {
  switch (errorCode) {
    case "MISSING_API_KEY":
      return "Configure sua API Key nas opções da extensão.";
    case "RATE_LIMITED":
      return "Limite da API atingido temporariamente.";
    case "HOST_PERMISSION_DENIED":
      return "Permissão de acesso à imagem não concedida.";
    case "EXTENSION_DISABLED":
      return "Tradução automática desativada.";
    default:
      return "Erro temporário ao traduzir esta página.";
  }
}

export class OverlayRenderer {
  private overlayRoot: HTMLDivElement | null = null;
  private toggleHost: HTMLDivElement | null = null;
  private toggleButton: HTMLButtonElement | null = null;
  private toggleDot: HTMLSpanElement | null = null;
  private toggleLabel: HTMLSpanElement | null = null;
  private errorToast: HTMLDivElement | null = null;
  private errorToastTimer: ReturnType<typeof setTimeout> | null = null;

  private readonly overlays = new Map<HTMLImageElement, RenderedOverlayRecord>();
  private translationsVisible = true;
  private pendingCount = 0;
  private lastErrorCode: TranslationErrorCode | null = null;
  private lastErrorMessage: string | null = null;
  private syncScheduled = false;
  private listenersBound = false;

  private readonly handleViewportChange = (): void => {
    this.scheduleSyncAll();
  };

  private readonly handleFullscreenChange = (): void => {
    this.reparentForFullscreen();
    requestAnimationFrame(() => {
      this.syncAll(true);
    });
    setTimeout(() => {
      this.syncAll(true);
    }, 250);
  };

  constructor(private readonly onRetryRequested?: () => void) {}

  mountControls(): void {
    this.ensureOverlayRoot();
    this.ensureToggleControl();
    this.bindViewportListeners();
    this.updateToggleVisual();
  }

  render(img: HTMLImageElement, result: TranslationResult): void {
    this.remove(img);

    if (!img.isConnected || result.bubbles.length === 0) {
      return;
    }

    const root = this.ensureOverlayRoot();
    this.ensureToggleControl();
    this.bindViewportListeners();

    const container = document.createElement("div");
    container.setAttribute("data-mlt-overlay", "true");
    container.style.position = "absolute";
    container.style.pointerEvents = "none";
    container.style.userSelect = "none";
    container.style.overflow = "hidden";
    container.style.boxSizing = "border-box";
    container.style.display = this.translationsVisible ? "block" : "none";

    const inpainted = inpaintBubblesToCanvas(img, result.bubbles);
    if (inpainted !== null) {
      inpainted.canvas.style.position = "absolute";
      inpainted.canvas.style.top = "0";
      inpainted.canvas.style.left = "0";
      inpainted.canvas.style.width = "100%";
      inpainted.canvas.style.height = "100%";
      inpainted.canvas.style.pointerEvents = "none";
      container.appendChild(inpainted.canvas);
    }

    const bubbleElements: HTMLDivElement[] = [];
    for (let i = 0; i < result.bubbles.length; i += 1) {
      const bubble = result.bubbles[i]!;
      const bubbleEl = createBubbleElement(bubble, inpainted?.layouts.get(i));
      if (bubbleEl !== null) {
        container.appendChild(bubbleEl);
        bubbleElements.push(bubbleEl);
      }
    }

    if (bubbleElements.length === 0) {
      return;
    }

    root.appendChild(container);

    const record: RenderedOverlayRecord = {
      img,
      container,
      bubbles: bubbleElements,
      resizeObserver: new ResizeObserver(() => {
        this.syncSingle(record, true);
      }),
      lastWidth: 0,
      lastHeight: 0,
    };

    record.resizeObserver.observe(img);
    this.overlays.set(img, record);

    requestAnimationFrame(() => {
      this.syncSingle(record, true);
    });
  }

  remove(img: HTMLImageElement): void {
    const existing = this.overlays.get(img);
    if (existing === undefined) {
      return;
    }

    existing.resizeObserver.disconnect();
    existing.container.remove();
    this.overlays.delete(img);
  }

  setVisible(visible: boolean): void {
    this.translationsVisible = visible;
    for (const record of this.overlays.values()) {
      record.container.style.display = visible ? "block" : "none";
      if (visible) {
        this.syncSingle(record, true);
      }
    }
    this.updateToggleVisual();
  }

  setPendingCount(count: number): void {
    this.pendingCount = Math.max(0, count);
    this.updateToggleVisual();
  }

  setErrorIndicator(
    errorCode: TranslationErrorCode | null,
    detailMessage?: string | null,
  ): void {
    this.lastErrorCode = errorCode;
    this.lastErrorMessage =
      errorCode === null
        ? null
        : typeof detailMessage === "string" && detailMessage.trim().length > 0
          ? detailMessage.trim()
          : getErrorHint(errorCode);
    this.updateToggleVisual();
    this.updateErrorToast();
  }

  destroy(): void {
    for (const img of Array.from(this.overlays.keys())) {
      this.remove(img);
    }

    if (this.errorToastTimer !== null) {
      clearTimeout(this.errorToastTimer);
      this.errorToastTimer = null;
    }

    this.unbindViewportListeners();
    this.overlayRoot?.remove();
    this.overlayRoot = null;
    this.toggleHost?.remove();
    this.toggleHost = null;
    this.toggleButton = null;
    this.toggleDot = null;
    this.toggleLabel = null;
    this.errorToast = null;
  }

  private getMountTarget(): Element {
    const fsElement = document.fullscreenElement;
    if (
      fsElement instanceof HTMLElement &&
      fsElement.tagName !== "IMG" &&
      fsElement.tagName !== "VIDEO"
    ) {
      return fsElement;
    }
    return document.body ?? document.documentElement;
  }

  private isFullscreenActive(): boolean {
    return document.fullscreenElement instanceof HTMLElement;
  }

  private updateTogglePosition(): void {
    if (this.toggleHost === null) {
      return;
    }

    // Em tela cheia do MangaDex, posiciona acima do botão "Menu" e da barra inferior.
    this.toggleHost.style.bottom = this.isFullscreenActive()
      ? "max(96px, env(safe-area-inset-bottom))"
      : "max(16px, env(safe-area-inset-bottom))";
  }

  private reparentForFullscreen(): void {
    const target = this.getMountTarget();

    if (this.overlayRoot !== null && this.overlayRoot.parentElement !== target) {
      target.appendChild(this.overlayRoot);
    }

    if (this.toggleHost !== null && this.toggleHost.parentElement !== target) {
      target.appendChild(this.toggleHost);
    }

    this.updateTogglePosition();
  }

  private ensureOverlayRoot(): HTMLDivElement {
    const target = this.getMountTarget();

    if (this.overlayRoot !== null && this.overlayRoot.isConnected) {
      if (this.overlayRoot.parentElement !== target) {
        target.appendChild(this.overlayRoot);
      }
      return this.overlayRoot;
    }

    const root = document.createElement("div");
    root.setAttribute("data-mlt-overlay-root", "true");
    root.style.position = "absolute";
    root.style.top = "0";
    root.style.left = "0";
    root.style.width = "0";
    root.style.height = "0";
    root.style.overflow = "visible";
    root.style.pointerEvents = "none";
    root.style.zIndex = "2147483640";

    target.appendChild(root);
    this.overlayRoot = root;
    return root;
  }

  private ensureToggleControl(): void {
    const target = this.getMountTarget();

    if (this.toggleHost !== null && this.toggleHost.isConnected) {
      if (this.toggleHost.parentElement !== target) {
        target.appendChild(this.toggleHost);
      }
      this.updateTogglePosition();
      return;
    }

    const host = document.createElement("div");
    host.setAttribute("data-mlt-toggle-host", "true");
    host.style.position = "fixed";
    host.style.right = "max(12px, env(safe-area-inset-right))";
    host.style.zIndex = "2147483645";
    host.style.pointerEvents = "auto";

    // Shadow DOM fechado isola estilos do botão contra o CSS da página de mangá.
    const shadow = host.attachShadow({ mode: "closed" });

    const style = document.createElement("style");
    style.textContent = `
      .mlt-wrap {
        display: flex;
        flex-direction: column;
        align-items: flex-end;
        gap: 8px;
      }
      .mlt-toast {
        display: none;
        max-width: min(300px, calc(100vw - 24px));
        padding: 8px 11px;
        border: 1px solid rgba(239, 68, 68, 0.45);
        border-radius: 10px;
        background: rgba(20, 20, 24, 0.94);
        color: #fecaca;
        font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
        font-size: 12px;
        font-weight: 500;
        line-height: 1.35;
        text-align: left;
        backdrop-filter: blur(6px);
      }
      .mlt-toast[data-visible="true"] {
        display: block;
      }
      .mlt-btn {
        display: inline-flex;
        align-items: center;
        gap: 7px;
        min-height: 44px;
        min-width: 58px;
        padding: 0 13px;
        border: 1px solid rgba(255, 255, 255, 0.16);
        border-radius: 999px;
        background: rgba(20, 20, 24, 0.86);
        color: #f4f4f5;
        font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
        font-size: 13px;
        font-weight: 700;
        letter-spacing: 0.03em;
        cursor: pointer;
        touch-action: manipulation;
        user-select: none;
        -webkit-tap-highlight-color: transparent;
        backdrop-filter: blur(6px);
      }
      .mlt-btn:active {
        transform: scale(0.96);
      }
      .mlt-dot {
        width: 8px;
        height: 8px;
        border-radius: 50%;
        background: #22c55e;
        flex: 0 0 auto;
      }
      .mlt-dot[data-state="hidden"] {
        background: #a1a1aa;
      }
      .mlt-dot[data-state="loading"] {
        background: #f59e0b;
      }
      .mlt-dot[data-state="error"] {
        background: #ef4444;
      }
    `;

    const wrap = document.createElement("div");
    wrap.className = "mlt-wrap";

    const toast = document.createElement("div");
    toast.className = "mlt-toast";
    toast.setAttribute("role", "status");
    toast.setAttribute("aria-live", "polite");

    const button = document.createElement("button");
    button.type = "button";
    button.className = "mlt-btn";
    button.setAttribute("aria-label", "Alternar entre tradução e original");

    const dot = document.createElement("span");
    dot.className = "mlt-dot";
    dot.setAttribute("aria-hidden", "true");

    const label = document.createElement("span");
    label.textContent = "PT";

    button.appendChild(dot);
    button.appendChild(label);

    button.addEventListener("click", (event) => {
      event.stopPropagation();

      if (this.lastErrorCode !== null && this.translationsVisible) {
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
        this.updateToggleVisual();
        this.updateErrorToast();
        this.onRetryRequested?.();
        return;
      }

      this.setVisible(!this.translationsVisible);
    });

    wrap.appendChild(toast);
    wrap.appendChild(button);
    shadow.appendChild(style);
    shadow.appendChild(wrap);

    target.appendChild(host);
    this.toggleHost = host;
    this.toggleButton = button;
    this.toggleDot = dot;
    this.toggleLabel = label;
    this.errorToast = toast;
    this.updateTogglePosition();
  }

  private updateErrorToast(): void {
    if (this.errorToast === null) {
      return;
    }

    if (this.errorToastTimer !== null) {
      clearTimeout(this.errorToastTimer);
      this.errorToastTimer = null;
    }

    if (this.lastErrorMessage === null || !this.translationsVisible) {
      this.errorToast.dataset.visible = "false";
      this.errorToast.textContent = "";
      return;
    }

    this.errorToast.textContent = this.lastErrorMessage;
    this.errorToast.dataset.visible = "true";
    this.errorToastTimer = setTimeout(() => {
      if (this.errorToast !== null) {
        this.errorToast.dataset.visible = "false";
      }
      this.errorToastTimer = null;
    }, 8_000);
  }

  private updateToggleVisual(): void {
    if (
      this.toggleButton === null ||
      this.toggleDot === null ||
      this.toggleLabel === null
    ) {
      return;
    }

    if (!this.translationsVisible) {
      this.toggleDot.dataset.state = "hidden";
      this.toggleLabel.textContent = "ORG";
      this.toggleButton.title = "Mostrando original. Toque para ver tradução PT-BR.";
      this.toggleButton.setAttribute("aria-pressed", "false");
      return;
    }

    this.toggleButton.setAttribute("aria-pressed", "true");

    if (this.pendingCount > 0) {
      this.toggleDot.dataset.state = "loading";
      this.toggleLabel.textContent = "PT…";
      this.toggleButton.title = "Traduzindo página visível…";
      return;
    }

    if (this.lastErrorCode !== null) {
      this.toggleDot.dataset.state = "error";
      this.toggleLabel.textContent = "PT!";
      const detail = this.lastErrorMessage ?? getErrorHint(this.lastErrorCode);
      this.toggleButton.title = `${detail} Toque para tentar novamente.`;
      return;
    }

    this.toggleDot.dataset.state = "active";
    this.toggleLabel.textContent = "PT";
    this.toggleButton.title = "Tradução PT-BR ativa. Toque para ver original.";
  }

  private bindViewportListeners(): void {
    if (this.listenersBound) {
      return;
    }

    this.listenersBound = true;
    window.addEventListener("resize", this.handleViewportChange, { passive: true });
    window.addEventListener("orientationchange", this.handleViewportChange, {
      passive: true,
    });
    window.addEventListener("scroll", this.handleViewportChange, {
      capture: true,
      passive: true,
    });
    document.addEventListener("fullscreenchange", this.handleFullscreenChange);
  }

  private unbindViewportListeners(): void {
    if (!this.listenersBound) {
      return;
    }

    this.listenersBound = false;
    window.removeEventListener("resize", this.handleViewportChange);
    window.removeEventListener("orientationchange", this.handleViewportChange);
    window.removeEventListener("scroll", this.handleViewportChange, true);
    document.removeEventListener("fullscreenchange", this.handleFullscreenChange);
  }

  private syncAll(forceRefit: boolean): void {
    for (const record of this.overlays.values()) {
      this.syncSingle(record, forceRefit);
    }
  }

  private scheduleSyncAll(): void {
    if (this.syncScheduled || this.overlays.size === 0) {
      return;
    }

    this.syncScheduled = true;
    requestAnimationFrame(() => {
      this.syncScheduled = false;
      this.syncAll(false);
    });
  }

  private syncSingle(record: RenderedOverlayRecord, forceRefit: boolean): void {
    if (!record.img.isConnected) {
      this.remove(record.img);
      return;
    }

    if (!this.translationsVisible) {
      record.container.style.display = "none";
      return;
    }

    const rect = record.img.getBoundingClientRect();
    if (rect.width < 10 || rect.height < 10) {
      record.container.style.display = "none";
      return;
    }

    // Usa o retângulo real do overlayRoot para alinhar com precisão tanto no documento quanto em tela cheia (Top Layer).
    const rootRect = this.overlayRoot?.getBoundingClientRect();
    const originLeft = rootRect !== undefined ? rootRect.left : -window.scrollX;
    const originTop = rootRect !== undefined ? rootRect.top : -window.scrollY;

    record.container.style.display = "block";
    record.container.style.left = `${rect.left - originLeft}px`;
    record.container.style.top = `${rect.top - originTop}px`;
    record.container.style.width = `${rect.width}px`;
    record.container.style.height = `${rect.height}px`;

    const sizeChanged =
      Math.abs(record.lastWidth - rect.width) > 2 ||
      Math.abs(record.lastHeight - rect.height) > 2;

    if (forceRefit || sizeChanged) {
      record.lastWidth = rect.width;
      record.lastHeight = rect.height;
      for (const bubbleEl of record.bubbles) {
        fitBubbleText(bubbleEl, rect.width);
      }
    }
  }
}

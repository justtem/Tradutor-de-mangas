export type NormalizedBox2D = readonly [
  ymin: number,
  xmin: number,
  ymax: number,
  xmax: number,
];

export type HexColor = `#${string}`;

export interface TranslatedBubble {
  readonly box_2d: NormalizedBox2D;
  readonly translated_text: string;
  readonly bg_color: HexColor;
  readonly text_color: HexColor;
}

export interface TranslationResult {
  readonly bubbles: readonly TranslatedBubble[];
}

export type ImageTranslationStatus = "pending" | "done" | "error";

export type SourceLanguage = "auto" | "ja" | "en";

export type TargetLanguage = "pt-BR";

export type GeminiModel =
  | "gemini-3.5-flash-lite"
  | "gemini-3.5-flash"
  | "gemini-3.6-flash"
  | "gemini-3.8-flash";

export type ThinkingMode = "fast" | "balanced";

export interface ExtensionSettings {
  readonly apiKey: string;
  readonly enabled: boolean;
  readonly sourceLanguage: SourceLanguage;
  readonly targetLanguage: TargetLanguage;
  readonly model: GeminiModel;
  readonly thinkingMode: ThinkingMode;
}

export const STORAGE_KEY_SETTINGS = "mlt_settings";
export const STORAGE_KEY_CACHE = "mlt_translation_cache";

export const EXTRA_SITES_ORIGIN_PATTERN = "https://*/*";

export const DEFAULT_SETTINGS: Readonly<ExtensionSettings> = Object.freeze({
  apiKey: "",
  enabled: true,
  sourceLanguage: "auto",
  targetLanguage: "pt-BR",
  model: "gemini-3.5-flash-lite",
  thinkingMode: "fast",
});

export type TranslationPriority = "high" | "low";

export interface TranslateImageByUrlRequest {
  readonly type: "TRANSLATE_IMAGE_URL";
  readonly imageUrl: string;
  readonly logicalCacheKey?: string;
  readonly priority?: TranslationPriority;
}

export interface TranslateImageByDataRequest {
  readonly type: "TRANSLATE_IMAGE_DATA";
  readonly cacheKey: string;
  readonly secondaryCacheKey?: string;
  readonly mimeType: string;
  readonly base64Data: string;
  readonly priority?: TranslationPriority;
}

export interface PrefetchMangaDexPagesRequest {
  readonly type: "PREFETCH_MANGADEX_PAGES";
  readonly chapterId: string;
  readonly currentPage: number;
}

export interface GetSettingsRequest {
  readonly type: "GET_SETTINGS";
}

export type RuntimeRequest =
  | TranslateImageByUrlRequest
  | TranslateImageByDataRequest
  | PrefetchMangaDexPagesRequest
  | GetSettingsRequest;

export type TranslationErrorCode =
  | "MISSING_API_KEY"
  | "EXTENSION_DISABLED"
  | "FETCH_FAILED"
  | "INVALID_IMAGE"
  | "API_ERROR"
  | "RATE_LIMITED"
  | "INVALID_RESPONSE"
  | "HOST_PERMISSION_DENIED";

export interface TranslationUsageStats {
  readonly promptTokens?: number;
  readonly thoughtTokens?: number;
  readonly outputTokens?: number;
  readonly apiMs: number;
}

export type TranslateImageResponse =
  | {
      readonly ok: true;
      readonly data: TranslationResult;
      readonly cached: boolean;
      readonly modelUsed?: GeminiModel;
      readonly attempts?: number;
      readonly usage?: TranslationUsageStats;
    }
  | {
      readonly ok: false;
      readonly errorCode: TranslationErrorCode;
      readonly message: string;
    };

export interface GetSettingsResponse {
  readonly ok: true;
  readonly settings: Pick<
    ExtensionSettings,
    "enabled" | "sourceLanguage" | "targetLanguage" | "model" | "thinkingMode"
  > & {
    readonly hasApiKey: boolean;
  };
}

const HEX_COLOR_PATTERN = /^#[0-9A-Fa-f]{6}$/;
const MIN_COORD = 0;
const MAX_COORD = 1000;
const MAX_BUBBLES_PER_PAGE = 80;
const MAX_BUBBLE_TEXT_LENGTH = 600;
const MAX_API_KEY_LENGTH = 256;

export const ALLOWED_IMAGE_MIME_TYPES: ReadonlySet<string> = new Set([
  "image/jpeg",
  "image/png",
  "image/webp",
  "image/gif",
]);

export function normalizeImageMimeType(
  rawContentType: string | null | undefined,
): string | null {
  if (typeof rawContentType !== "string" || rawContentType.length === 0) {
    return null;
  }

  let baseMime = rawContentType.split(";")[0]?.trim().toLowerCase() ?? "";
  if (baseMime === "image/jpg" || baseMime === "image/pjpeg") {
    baseMime = "image/jpeg";
  }

  return ALLOWED_IMAGE_MIME_TYPES.has(baseMime) ? baseMime : null;
}

export function detectImageMimeFromBytes(bytes: Uint8Array): string | null {
  if (bytes.length < 12) {
    return null;
  }

  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    return "image/jpeg";
  }

  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a
  ) {
    return "image/png";
  }

  // WEBP: "RIFF" .... "WEBP"
  if (
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    return "image/webp";
  }

  // GIF: "GIF87a" ou "GIF89a"
  if (
    bytes[0] === 0x47 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x38
  ) {
    return "image/gif";
  }

  return null;
}

const VALID_SOURCE_LANGUAGES: ReadonlySet<string> = new Set(["auto", "ja", "en"]);
const VALID_TARGET_LANGUAGES: ReadonlySet<string> = new Set(["pt-BR"]);
const VALID_MODELS: ReadonlySet<string> = new Set([
  "gemini-3.5-flash-lite",
  "gemini-3.5-flash",
  "gemini-3.6-flash",
  "gemini-3.8-flash",
]);
const VALID_THINKING_MODES: ReadonlySet<string> = new Set(["fast", "balanced"]);

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function isValidHexColor(value: unknown): value is HexColor {
  return typeof value === "string" && HEX_COLOR_PATTERN.test(value);
}

export function isValidNormalizedBox(value: unknown): value is NormalizedBox2D {
  if (!Array.isArray(value) || value.length !== 4) {
    return false;
  }

  const [ymin, xmin, ymax, xmax] = value;

  if (
    typeof ymin !== "number" ||
    typeof xmin !== "number" ||
    typeof ymax !== "number" ||
    typeof xmax !== "number"
  ) {
    return false;
  }

  if (
    !Number.isFinite(ymin) ||
    !Number.isFinite(xmin) ||
    !Number.isFinite(ymax) ||
    !Number.isFinite(xmax)
  ) {
    return false;
  }

  const inRange =
    ymin >= MIN_COORD &&
    xmin >= MIN_COORD &&
    ymax <= MAX_COORD &&
    xmax <= MAX_COORD;

  return inRange && ymin < ymax && xmin < xmax;
}

const NAMED_HTML_ENTITIES: Readonly<Record<string, string>> = {
  amp: "&",
  quot: '"',
  apos: "'",
  lt: "<",
  gt: ">",
  nbsp: " ",
  ordm: "º",
  ordf: "ª",
  hellip: "…",
  mdash: "—",
  ndash: "–",
  aacute: "á",
  eacute: "é",
  iacute: "í",
  oacute: "ó",
  uacute: "ú",
  atilde: "ã",
  otilde: "õ",
  acirc: "â",
  ecirc: "ê",
  ocirc: "ô",
  agrave: "à",
  ccedil: "ç",
  Aacute: "Á",
  Eacute: "É",
  Iacute: "Í",
  Oacute: "Ó",
  Uacute: "Ú",
  Atilde: "Ã",
  Otilde: "Õ",
  Acirc: "Â",
  Ecirc: "Ê",
  Ocirc: "Ô",
  Agrave: "À",
  Ccedil: "Ç",
};

/**
 * Decodifica entidades HTML numéricas/nomeadas (ex.: &#234; -> ê) de forma pura e segura
 * (sem usar innerHTML), pois o texto final continua sendo aplicado apenas via textContent.
 */
export function decodeSafeHtmlEntities(text: string): string {
  if (!text.includes("&")) {
    return text;
  }

  return text
    .replace(/&#(\d{1,7});/g, (match, dec: string) => {
      const code = Number.parseInt(dec, 10);
      if (code >= 0x20 && code <= 0x10ffff && (code < 0xd800 || code > 0xdfff)) {
        return String.fromCodePoint(code);
      }
      return match;
    })
    .replace(/&#x([0-9a-fA-F]{1,6});/g, (match, hex: string) => {
      const code = Number.parseInt(hex, 16);
      if (code >= 0x20 && code <= 0x10ffff && (code < 0xd800 || code > 0xdfff)) {
        return String.fromCodePoint(code);
      }
      return match;
    })
    .replace(/&([a-zA-Z]{2,10});/g, (match, name: string) => {
      return NAMED_HTML_ENTITIES[name] ?? match;
    });
}

export function parseTranslationResult(raw: unknown): TranslationResult | null {
  if (!isRecord(raw)) {
    return null;
  }

  // Aceita tanto o formato canônico (bubbles/box_2d/translated_text) quanto o formato compacto de baixa latência (b/box/t/dark).
  const rawList = Array.isArray(raw.bubbles)
    ? raw.bubbles
    : Array.isArray(raw.b)
      ? raw.b
      : null;

  if (rawList === null) {
    return null;
  }

  const bubbles: TranslatedBubble[] = [];

  for (const item of rawList.slice(0, MAX_BUBBLES_PER_PAGE)) {
    if (!isRecord(item)) {
      continue;
    }

    const rawBox = item.box_2d ?? item.box;
    const rawText = item.translated_text ?? item.t;

    if (!isValidNormalizedBox(rawBox)) {
      continue;
    }

    if (typeof rawText !== "string") {
      continue;
    }

    const normalizedText = decodeSafeHtmlEntities(rawText).trim();
    if (
      normalizedText.length === 0 ||
      normalizedText.length > MAX_BUBBLE_TEXT_LENGTH
    ) {
      continue;
    }

    let bgColor: HexColor;
    let textColor: HexColor;

    if (item.bg_color !== undefined || item.text_color !== undefined) {
      if (!isValidHexColor(item.bg_color) || !isValidHexColor(item.text_color)) {
        continue;
      }
      bgColor = item.bg_color;
      textColor = item.text_color;
    } else {
      const isDark = item.dark === true;
      bgColor = isDark ? "#111111" : "#FFFFFF";
      textColor = isDark ? "#FFFFFF" : "#111111";
    }

    bubbles.push({
      box_2d: [rawBox[0], rawBox[1], rawBox[2], rawBox[3]],
      translated_text: normalizedText,
      bg_color: bgColor,
      text_color: textColor,
    });
  }

  return { bubbles };
}

export function isValidApiKeyInput(value: string): boolean {
  if (value.length === 0) {
    return true;
  }

  if (value.length < 20 || value.length > MAX_API_KEY_LENGTH) {
    return false;
  }

  return !/\s/.test(value);
}

export function sanitizeSettings(raw: unknown): ExtensionSettings {
  if (!isRecord(raw)) {
    return { ...DEFAULT_SETTINGS };
  }

  const apiKey =
    typeof raw.apiKey === "string" ? raw.apiKey.trim().slice(0, MAX_API_KEY_LENGTH) : "";
  const enabled =
    typeof raw.enabled === "boolean" ? raw.enabled : DEFAULT_SETTINGS.enabled;
  const sourceLanguage: SourceLanguage =
    typeof raw.sourceLanguage === "string" &&
    VALID_SOURCE_LANGUAGES.has(raw.sourceLanguage)
      ? (raw.sourceLanguage as SourceLanguage)
      : DEFAULT_SETTINGS.sourceLanguage;
  const targetLanguage: TargetLanguage =
    typeof raw.targetLanguage === "string" &&
    VALID_TARGET_LANGUAGES.has(raw.targetLanguage)
      ? (raw.targetLanguage as TargetLanguage)
      : DEFAULT_SETTINGS.targetLanguage;
  const model: GeminiModel =
    typeof raw.model === "string" && VALID_MODELS.has(raw.model)
      ? (raw.model as GeminiModel)
      : DEFAULT_SETTINGS.model;
  const thinkingMode: ThinkingMode =
    typeof raw.thinkingMode === "string" && VALID_THINKING_MODES.has(raw.thinkingMode)
      ? (raw.thinkingMode as ThinkingMode)
      : DEFAULT_SETTINGS.thinkingMode;

  return {
    apiKey,
    enabled,
    sourceLanguage,
    targetLanguage,
    model,
    thinkingMode,
  };
}

import {
  ALLOWED_IMAGE_MIME_TYPES,
  parseTranslationResult,
  type GeminiModel,
  type SourceLanguage,
  type TargetLanguage,
  type ThinkingMode,
  type TranslationErrorCode,
  type TranslationResult,
  type TranslationUsageStats,
} from "../types/translation";

export { ALLOWED_IMAGE_MIME_TYPES };

const GEMINI_API_BASE_URL =
  "https://generativelanguage.googleapis.com/v1beta/models";
const API_TIMEOUT_MS = 25_000;
const MAX_SAFE_ERROR_DETAIL_LENGTH = 140;
const MODEL_COOLDOWN_MS = 60_000;

export interface TranslateImageParams {
  readonly apiKey: string;
  readonly model: GeminiModel;
  readonly thinkingMode?: ThinkingMode;
  readonly sourceLanguage: SourceLanguage;
  readonly targetLanguage: TargetLanguage;
  readonly mimeType: string;
  readonly base64Data: string;
  readonly fetchImpl?: typeof fetch;
  readonly sleepImpl?: (ms: number) => Promise<void>;
  readonly nowImpl?: () => number;
}

export interface TranslateImageMetadata {
  readonly result: TranslationResult;
  readonly modelUsed: GeminiModel;
  readonly attempts: number;
  readonly usage: TranslationUsageStats;
}

// 429 (cota RPM por modelo) e 5xx (pico de demanda) colocam o modelo em cooldown e caem para outro modelo Flash.
const RETRYABLE_HTTP_STATUSES: ReadonlySet<number> = new Set([429, 500, 502, 503, 504]);
const RETRY_DELAYS_MS = [400, 1_000] as const;
const modelCooldownUntil = new Map<GeminiModel, number>();

export function resetModelCooldowns(): void {
  modelCooldownUntil.clear();
}

function buildModelAttemptOrder(
  primary: GeminiModel,
  nowMs: number,
): readonly GeminiModel[] {
  let baseOrder: readonly GeminiModel[];
  switch (primary) {
    case "gemini-3.5-flash-lite":
      baseOrder = ["gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash"];
      break;
    case "gemini-3.6-flash":
      baseOrder = ["gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash"];
      break;
    case "gemini-3.8-flash":
      baseOrder = ["gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite"];
      break;
    case "gemini-3.5-flash":
    default:
      baseOrder = ["gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite"];
      break;
  }

  // Circuit breaker: joga modelos que acabaram de retornar 503 para o fim da fila por 60s.
  const healthy: GeminiModel[] = [];
  const coolingDown: GeminiModel[] = [];
  for (const model of baseOrder) {
    const until = modelCooldownUntil.get(model) ?? 0;
    if (until > nowMs) {
      coolingDown.push(model);
    } else {
      healthy.push(model);
    }
  }

  return [...healthy, ...coolingDown];
}

function buildThinkingConfig(
  model: GeminiModel,
  thinkingMode: ThinkingMode,
): { readonly thinkingLevel: string } | undefined {
  if (thinkingMode === "balanced") {
    return { thinkingLevel: "low" };
  }

  // Modo rápido: usa minimal nos modelos que suportam e low no 3.8-flash (mínimo aceito).
  switch (model) {
    case "gemini-3.5-flash-lite":
    case "gemini-3.6-flash":
      return { thinkingLevel: "minimal" };
    case "gemini-3.8-flash":
    case "gemini-3.5-flash":
      return { thinkingLevel: "low" };
    default:
      return undefined;
  }
}

export class TranslatorApiError extends Error {
  readonly code: TranslationErrorCode;

  constructor(code: TranslationErrorCode, message: string) {
    super(message);
    this.name = "TranslatorApiError";
    this.code = code;
  }
}

interface GeminiGenerateContentResponse {
  readonly promptFeedback?: {
    readonly blockReason?: string;
  };
  readonly usageMetadata?: {
    readonly promptTokenCount?: number;
    readonly candidatesTokenCount?: number;
    readonly thoughtsTokenCount?: number;
  };
  readonly candidates?: ReadonlyArray<{
    readonly finishReason?: string;
    readonly content?: {
      readonly parts?: ReadonlyArray<{
        readonly text?: string;
        readonly thought?: boolean;
      }>;
    };
  }>;
}

interface GeminiErrorEnvelope {
  readonly error?: {
    readonly status?: string;
    readonly message?: string;
  };
}

const RESPONSE_SCHEMA = {
  type: "OBJECT",
  required: ["bubbles"],
  properties: {
    bubbles: {
      type: "ARRAY",
      items: {
        type: "OBJECT",
        required: ["box_2d", "translated_text", "bg_color", "text_color"],
        properties: {
          box_2d: {
            type: "ARRAY",
            items: { type: "INTEGER" },
          },
          translated_text: { type: "STRING" },
          bg_color: { type: "STRING" },
          text_color: { type: "STRING" },
        },
      },
    },
  },
} as const;

function describeSourceLanguage(sourceLanguage: SourceLanguage): string {
  switch (sourceLanguage) {
    case "ja":
      return "japonês";
    case "en":
      return "inglês";
    case "auto":
    default:
      return "inglês ou japonês";
  }
}

function buildTranslationPrompt(
  sourceLanguage: SourceLanguage,
  targetLanguage: TargetLanguage,
): string {
  const sourceDesc = describeSourceLanguage(sourceLanguage);

  return [
    `Você é um tradutor e letrista profissional de mangás (${sourceDesc} → ${targetLanguage}).`,
    "Detecte todos os balões de fala, balões de pensamento e caixas de narração legíveis.",
    "Ignore onomatopeias desenhadas na arte, sinais soltos (?!) e textos de cenário (placas/telas).",
    "Para cada balão retorne:",
    "- box_2d: [ymin, xmin, ymax, xmax] em escala inteira 0..1000 cobrindo 100% de TODAS as letras e linhas do texto original dentro daquele balão.",
    `- translated_text: tradução completa, natural e concisa em ${targetLanguage} de todo o texto do balão (com acentuação normal em UTF-8, nunca entidades HTML).`,
    "- bg_color: #RRGGBB exato do fundo atrás do texto (#FFFFFF em balão branco ou #111111 em fundo preto).",
    "- text_color: #RRGGBB contrastante (#111111 em fundo claro ou #FFFFFF em fundo escuro).",
    'Se não houver balões: {"bubbles": []}. Responda estritamente JSON válido.',
  ].join("\n");
}

function stripMarkdownJsonFence(text: string): string {
  const trimmed = text.trim();
  const fencedMatch = trimmed.match(/^```(?:json)?\s*([\s\S]*?)\s*```$/i);
  return fencedMatch?.[1] ? fencedMatch[1].trim() : trimmed;
}

function extractResponseText(payload: unknown): {
  readonly text: string | null;
  readonly reason: string | null;
} {
  if (typeof payload !== "object" || payload === null) {
    return { text: null, reason: null };
  }

  const response = payload as GeminiGenerateContentResponse;
  const candidate = response.candidates?.[0];
  const parts = candidate?.content?.parts;
  if (!Array.isArray(parts) || parts.length === 0) {
    const reason =
      response.promptFeedback?.blockReason ?? candidate?.finishReason ?? null;
    return { text: null, reason };
  }

  const combined = parts
    .filter((part) => part.thought !== true)
    .map((part) => (typeof part.text === "string" ? part.text : ""))
    .join("")
    .trim();

  if (combined.length > 0) {
    return { text: combined, reason: null };
  }

  return {
    text: null,
    reason: candidate?.finishReason ?? response.promptFeedback?.blockReason ?? null,
  };
}

function sanitizeErrorDetail(rawMessage: string, apiKey: string): string {
  const redacted = apiKey.length > 0 ? rawMessage.split(apiKey).join("[REDACTED]") : rawMessage;
  const singleLine = redacted.replace(/\s+/g, " ").trim();
  return singleLine.slice(0, MAX_SAFE_ERROR_DETAIL_LENGTH);
}

async function readSafeApiErrorDetail(
  response: Response,
  apiKey: string,
): Promise<string | null> {
  try {
    const parsed = (await response.json()) as GeminiErrorEnvelope;
    const status = typeof parsed?.error?.status === "string" ? parsed.error.status.trim() : "";
    const message = typeof parsed?.error?.message === "string" ? parsed.error.message.trim() : "";
    const combined = [status, message].filter((part) => part.length > 0).join(": ");
    return combined.length > 0 ? sanitizeErrorDetail(combined, apiKey) : null;
  } catch {
    return null;
  }
}

function mapHttpError(status: number, detail: string | null): TranslatorApiError {
  const suffix = detail !== null ? ` (${detail})` : "";

  if (status === 429) {
    return new TranslatorApiError(
      "RATE_LIMITED",
      `Limite da API Gemini atingido (HTTP 429)${suffix}.`,
    );
  }

  if (status === 401 || status === 403) {
    return new TranslatorApiError(
      "API_ERROR",
      `Chave da API Gemini inválida ou sem permissão (HTTP ${status})${suffix}.`,
    );
  }

  return new TranslatorApiError(
    "API_ERROR",
    `A API Gemini retornou erro HTTP ${status}${suffix}.`,
  );
}

function defaultSleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function callSingleGeminiModel(
  params: TranslateImageParams,
  model: GeminiModel,
): Promise<
  | { readonly result: TranslationResult; readonly usage: TranslationUsageStats }
  | { readonly transientError: TranslatorApiError }
> {
  const endpoint = `${GEMINI_API_BASE_URL}/${encodeURIComponent(model)}:generateContent`;
  const mode = params.thinkingMode ?? "fast";
  const thinkingConfig = buildThinkingConfig(model, mode);
  const requestBody = {
    contents: [
      {
        role: "user",
        parts: [
          {
            text: buildTranslationPrompt(
              params.sourceLanguage,
              params.targetLanguage,
            ),
          },
          {
            inlineData: {
              mimeType: params.mimeType,
              data: params.base64Data,
            },
          },
        ],
      },
    ],
    generationConfig: {
      temperature: 0.2,
      responseMimeType: "application/json",
      responseSchema: RESPONSE_SCHEMA,
      ...(thinkingConfig !== undefined ? { thinkingConfig } : {}),
    },
  };

  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), API_TIMEOUT_MS);
  const doFetch = params.fetchImpl ?? fetch;
  const apiStartedAt = Date.now();

  let response: Response;
  try {
    response = await doFetch(endpoint, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": params.apiKey,
      },
      body: JSON.stringify(requestBody),
      signal: controller.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError") {
      throw new TranslatorApiError(
        "API_ERROR",
        "Tempo limite excedido ao aguardar a tradução.",
      );
    }
    throw new TranslatorApiError(
      "API_ERROR",
      "Falha de rede ao consultar a API Gemini (verifique permissões da extensão).",
    );
  } finally {
    clearTimeout(timeoutId);
  }

  const apiMs = Math.max(0, Date.now() - apiStartedAt);

  if (!response.ok) {
    const detail = await readSafeApiErrorDetail(response, params.apiKey);
    const mapped = mapHttpError(response.status, detail);
    if (RETRYABLE_HTTP_STATUSES.has(response.status)) {
      return { transientError: mapped };
    }
    throw mapped;
  }

  let rawResponseJson: unknown;
  try {
    rawResponseJson = await response.json();
  } catch {
    throw new TranslatorApiError(
      "INVALID_RESPONSE",
      "Resposta da API Gemini não pôde ser interpretada como JSON.",
    );
  }

  const { text: textPayload, reason } = extractResponseText(rawResponseJson);
  if (textPayload === null) {
    const reasonText = reason !== null ? ` (${reason})` : "";
    throw new TranslatorApiError(
      "INVALID_RESPONSE",
      `A API Gemini não retornou conteúdo de tradução${reasonText}.`,
    );
  }

  let parsedModelOutput: unknown;
  try {
    parsedModelOutput = JSON.parse(stripMarkdownJsonFence(textPayload));
  } catch {
    throw new TranslatorApiError(
      "INVALID_RESPONSE",
      "O conteúdo retornado pelo modelo não é um JSON válido.",
    );
  }

  const validatedResult = parseTranslationResult(parsedModelOutput);
  if (validatedResult === null) {
    throw new TranslatorApiError(
      "INVALID_RESPONSE",
      "O JSON retornado pelo modelo não segue o contrato esperado.",
    );
  }

  const usageMeta = (rawResponseJson as GeminiGenerateContentResponse)?.usageMetadata;
  const usage: TranslationUsageStats = {
    apiMs,
    ...(typeof usageMeta?.promptTokenCount === "number"
      ? { promptTokens: usageMeta.promptTokenCount }
      : {}),
    ...(typeof usageMeta?.thoughtsTokenCount === "number"
      ? { thoughtTokens: usageMeta.thoughtsTokenCount }
      : {}),
    ...(typeof usageMeta?.candidatesTokenCount === "number"
      ? { outputTokens: usageMeta.candidatesTokenCount }
      : {}),
  };

  return { result: validatedResult, usage };
}

export async function translateMangaImageWithMeta(
  params: TranslateImageParams,
): Promise<TranslateImageMetadata> {
  if (params.apiKey.trim().length === 0) {
    throw new TranslatorApiError(
      "MISSING_API_KEY",
      "Configure sua chave da API Gemini nas opções da extensão.",
    );
  }

  if (!ALLOWED_IMAGE_MIME_TYPES.has(params.mimeType)) {
    throw new TranslatorApiError(
      "INVALID_IMAGE",
      "Formato de imagem não suportado para tradução.",
    );
  }

  const sleep = params.sleepImpl ?? defaultSleep;
  const now = params.nowImpl ?? Date.now;
  const attempts = buildModelAttemptOrder(params.model, now());
  let lastTransientError: TranslatorApiError | null = null;

  for (let i = 0; i < attempts.length; i += 1) {
    const model = attempts[i]!;
    const outcome = await callSingleGeminiModel(params, model);
    if ("result" in outcome) {
      modelCooldownUntil.delete(model);
      return {
        result: outcome.result,
        modelUsed: model,
        attempts: i + 1,
        usage: outcome.usage,
      };
    }

    // Marca modelo sobrecarregado (503) em cooldown para as próximas páginas pularem direto para o modelo saudável.
    modelCooldownUntil.set(model, now() + MODEL_COOLDOWN_MS);
    lastTransientError = outcome.transientError;
    const delayMs = RETRY_DELAYS_MS[i];
    if (delayMs !== undefined && i + 1 < attempts.length) {
      await sleep(delayMs);
    }
  }

  throw (
    lastTransientError ??
    new TranslatorApiError("API_ERROR", "A API Gemini está temporariamente indisponível.")
  );
}

export async function translateMangaImage(
  params: TranslateImageParams,
): Promise<TranslationResult> {
  const { result } = await translateMangaImageWithMeta(params);
  return result;
}

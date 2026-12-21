import fs from 'node:fs';
import {
  PROVIDER_CATALOG,
  type PageTranslationDto,
  type ProviderType,
  type TranslatedBubbleDto,
} from '../../../shared/types';
import type { GlossaryEntry, LocalDatabase, StoredAppSettings } from '../db/localDatabase';
import type { SecureKeyStore } from '../security/secureKeyStore';
import { assertSafeHttpsUrl, redactSecrets, sanitizeHexColor } from '../security/urlSafety';

interface ResolvedProviderSlot {
  type: ProviderType;
  apiKey: string;
  model: string;
  endpoint: string;
}

const SYSTEM_VISION_PROMPT = `Você é um tradutor e letrista profissional de mangás (inglês ou japonês → Português do Brasil PT-BR).
Detecte todos os balões de fala, balões de pensamento e caixas de narração legíveis na imagem.
Ignore onomatopeias desenhadas na arte (ex.: CRASH, BOOM, SFX), sinais soltos (?!) e textos de cenário (placas/telas).
Para cada balão ou caixa de narração retorne:
- box_2d: [ymin, xmin, ymax, xmax] em escala inteira 0..1000 cobrindo 100% de TODAS as letras e linhas do texto original dentro daquele balão/caixa (nunca corte o topo nem o rodapé das letras).
- original_text: transcrição curta do texto original.
- translated_text: tradução completa, natural e concisa em PT-BR de todo o texto daquele balão/caixa (com acentuação UTF-8 normal).
- bg_color: #RRGGBB exato da cor do fundo do balão/caixa atrás do texto (#FFFFFF em balão branco ou #000000/#111111 em caixa preta).
- text_color: #RRGGBB contrastante (#111111 em fundo claro ou #FFFFFF em fundo escuro).
Também pode preencher "glossary" com nomes próprios/termos recorrentes.
Se não houver balões: {"bubbles": [], "glossary": []}. Responda estritamente JSON válido.`;

const GEMINI_RESPONSE_SCHEMA = {
  type: 'OBJECT',
  required: ['bubbles'],
  properties: {
    bubbles: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        required: ['box_2d', 'translated_text', 'bg_color', 'text_color'],
        properties: {
          box_2d: {
            type: 'ARRAY',
            items: { type: 'INTEGER' },
          },
          original_text: { type: 'STRING' },
          translated_text: { type: 'STRING' },
          bg_color: { type: 'STRING' },
          text_color: { type: 'STRING' },
        },
      },
    },
    glossary: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        required: ['term', 'translation'],
        properties: {
          term: { type: 'STRING' },
          translation: { type: 'STRING' },
        },
      },
    },
  },
} as const;

const GEMINI_BATCH_RESPONSE_SCHEMA = {
  type: 'OBJECT',
  required: ['pages'],
  properties: {
    pages: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        required: ['page_index', 'bubbles'],
        properties: {
          page_index: { type: 'INTEGER' },
          bubbles: {
            type: 'ARRAY',
            items: {
              type: 'OBJECT',
              required: ['box_2d', 'translated_text', 'bg_color', 'text_color'],
              properties: {
                box_2d: { type: 'ARRAY', items: { type: 'INTEGER' } },
                original_text: { type: 'STRING' },
                translated_text: { type: 'STRING' },
                bg_color: { type: 'STRING' },
                text_color: { type: 'STRING' },
              },
            },
          },
        },
      },
    },
    glossary: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        required: ['term', 'translation'],
        properties: {
          term: { type: 'STRING' },
          translation: { type: 'STRING' },
        },
      },
    },
  },
} as const;

export function parseBatchVisionJson(
  rawText: string,
  expectedIndices: readonly number[],
): {
  pages: Map<number, TranslatedBubbleDto[]>;
  glossary: GlossaryEntry[];
} {
  let cleaned = rawText.trim();
  const fenceMatch = /```(?:json)?\s*([\s\S]*?)```/i.exec(cleaned);
  if (fenceMatch?.[1]) {
    cleaned = fenceMatch[1].trim();
  }
  const firstBrace = cleaned.indexOf('{');
  const lastBrace = cleaned.lastIndexOf('}');
  if (firstBrace >= 0 && lastBrace > firstBrace) {
    cleaned = cleaned.slice(firstBrace, lastBrace + 1);
  }

  const parsed = JSON.parse(cleaned) as {
    pages?: Array<{
      page_index?: unknown;
      bubbles?: Array<{
        box_2d?: unknown;
        original_text?: unknown;
        translated_text?: unknown;
        bg_color?: unknown;
        text_color?: unknown;
      }>;
    }>;
    glossary?: Array<{ term?: unknown; translation?: unknown }>;
  };

  const allowed = new Set(expectedIndices);
  const pages = new Map<number, TranslatedBubbleDto[]>();
  for (const idx of expectedIndices) {
    pages.set(idx, []);
  }

  for (const p of parsed.pages ?? []) {
    const pageIndex = Math.round(Number(p.page_index));
    if (!Number.isFinite(pageIndex) || !allowed.has(pageIndex)) continue;
    const sub = parseVisionBubblesJson(JSON.stringify({ bubbles: p.bubbles ?? [] }));
    pages.set(pageIndex, sub.bubbles);
  }

  const glossary: GlossaryEntry[] = [];
  for (const g of parsed.glossary ?? []) {
    const term = typeof g.term === 'string' ? g.term.trim() : '';
    const translation = typeof g.translation === 'string' ? g.translation.trim() : '';
    if (term && translation) {
      glossary.push({ term, translation });
    }
  }

  return { pages, glossary };
}

function buildGeminiThinkingConfig(model: string): { thinkingLevel: string } | undefined {
  if (model.includes('3.5-flash-lite') || model.includes('3.6-flash')) {
    return { thinkingLevel: 'minimal' };
  }
  if (model.includes('3.8-flash') || model.includes('3.5-flash')) {
    return { thinkingLevel: 'low' };
  }
  return undefined;
}

export function parseVisionBubblesJson(rawText: string): {
  bubbles: TranslatedBubbleDto[];
  glossary: GlossaryEntry[];
} {
  let cleaned = rawText.trim();
  const fenceMatch = /```(?:json)?\s*([\s\S]*?)```/i.exec(cleaned);
  if (fenceMatch?.[1]) {
    cleaned = fenceMatch[1].trim();
  }
  const firstBrace = cleaned.indexOf('{');
  const lastBrace = cleaned.lastIndexOf('}');
  if (firstBrace >= 0 && lastBrace > firstBrace) {
    cleaned = cleaned.slice(firstBrace, lastBrace + 1);
  }

  const parsed = JSON.parse(cleaned) as {
    bubbles?: Array<{
      box_2d?: unknown;
      original_text?: unknown;
      translated_text?: unknown;
      bg_color?: unknown;
      text_color?: unknown;
    }>;
    glossary?: Array<{ term?: unknown; translation?: unknown }>;
  };

  const bubbles: TranslatedBubbleDto[] = [];
  for (const b of parsed.bubbles ?? []) {
    if (!Array.isArray(b.box_2d) || b.box_2d.length !== 4) continue;
    const [ymin, xmin, ymax, xmax] = b.box_2d.map((n) => Math.round(Number(n)));
    if (
      ymin === undefined ||
      xmin === undefined ||
      ymax === undefined ||
      xmax === undefined ||
      !Number.isFinite(ymin) ||
      !Number.isFinite(xmin) ||
      !Number.isFinite(ymax) ||
      !Number.isFinite(xmax)
    ) {
      continue;
    }
    if (ymin < 0 || xmin < 0 || ymax > 1000 || xmax > 1000 || ymin >= ymax || xmin >= xmax) {
      continue;
    }

    const translatedText = typeof b.translated_text === 'string' ? b.translated_text.trim() : '';
    if (!translatedText) continue;

    bubbles.push({
      box: { ymin, xmin, ymax, xmax },
      originalText: typeof b.original_text === 'string' ? b.original_text.trim() : '',
      translatedText,
      bgColorHex: sanitizeHexColor(b.bg_color, '#FFFFFF'),
      textColorHex: sanitizeHexColor(b.text_color, '#111111'),
    });
  }

  const glossary: GlossaryEntry[] = [];
  for (const g of parsed.glossary ?? []) {
    const term = typeof g.term === 'string' ? g.term.trim() : '';
    const translation = typeof g.translation === 'string' ? g.translation.trim() : '';
    if (term && translation) {
      glossary.push({ term, translation });
    }
  }

  return { bubbles, glossary };
}

export class TranslatorService {
  private readonly cooldownUntil = new Map<string, number>();

  constructor(
    private readonly db: LocalDatabase,
    private readonly keyStore: SecureKeyStore,
  ) {}

  resetCooldowns(): void {
    this.cooldownUntil.clear();
  }

  private resolveOrderedSlots(settings: StoredAppSettings): ResolvedProviderSlot[] {
    const order: ProviderType[] = [
      settings.primaryProviderType,
      ...(['gemini', 'groq', 'openrouter', 'custom_openai'] as ProviderType[]).filter(
        (t) => t !== settings.primaryProviderType,
      ),
    ];

    const now = Date.now();
    const healthy: ResolvedProviderSlot[] = [];
    const cooling: ResolvedProviderSlot[] = [];

    for (const type of order) {
      const cfg = settings.providers[type];
      if (!cfg?.enabled) continue;
      const apiKey = this.keyStore.readKey(type);
      if (!apiKey) continue;

      const model = cfg.model.trim() || PROVIDER_CATALOG[type].defaultModel;
      const endpoint =
        type === 'custom_openai'
          ? cfg.customBaseUrl.trim()
          : PROVIDER_CATALOG[type].defaultBaseUrl;
      if (!model || !endpoint) continue;

      const slot: ResolvedProviderSlot = { type, apiKey, model, endpoint };
      const until = this.cooldownUntil.get(`${type}:${model}`) ?? 0;
      if (until > now) cooling.push(slot);
      else healthy.push(slot);
    }

    return [...healthy, ...cooling];
  }

  async testProvider(input: {
    type: ProviderType;
    apiKey?: string;
    model?: string;
    customBaseUrl?: string;
  }): Promise<{ ok: boolean; message: string }> {
    const settings = this.db.getSettings();
    const storedMeta = settings.providers[input.type];
    const effectiveKey =
      input.apiKey && input.apiKey.trim().length > 0
        ? input.apiKey.trim()
        : this.keyStore.readKey(input.type);

    if (!effectiveKey) {
      return { ok: false, message: 'Informe uma API Key antes de testar.' };
    }

    const model =
      (input.model && input.model.trim()) ||
      storedMeta.model.trim() ||
      PROVIDER_CATALOG[input.type].defaultModel;

    const endpoint =
      input.type === 'custom_openai'
        ? (input.customBaseUrl && input.customBaseUrl.trim()) || storedMeta.customBaseUrl.trim()
        : PROVIDER_CATALOG[input.type].defaultBaseUrl;

    if (!endpoint || !model) {
      return { ok: false, message: 'Informe o endpoint HTTPS e o modelo.' };
    }

    const slot: ResolvedProviderSlot = {
      type: input.type,
      apiKey: effectiveKey,
      model,
      endpoint,
    };

    try {
      const reply = await this.callTextPing(slot);
      return {
        ok: true,
        message: `Conectado (${slot.model}) → "${reply.slice(0, 60)}"`,
      };
    } catch (err) {
      const msg = err instanceof Error ? redactSecrets(err.message) : 'Falha na conexão.';
      return { ok: false, message: msg };
    }
  }

  hasAnyConfiguredKey(): boolean {
    const settings = this.db.getSettings();
    return this.resolveOrderedSlots(settings).length > 0;
  }

  async translatePagesBatch(input: {
    mangaId: string;
    mangaTitle: string;
    chapterId: string;
    pages: Array<{ pageIndex: number; imagePath: string; mime: string }>;
    onAttemptingProvider?: (label: string) => void;
    signal?: AbortSignal;
  }): Promise<{ results: PageTranslationDto[]; providerLabel: string; apiRequestsUsed: number }> {
    if (input.pages.length === 0) {
      return { results: [], providerLabel: 'cache', apiRequestsUsed: 0 };
    }
    if (input.pages.length === 1) {
      const only = input.pages[0]!;
      const single = await this.translatePage({
        mangaId: input.mangaId,
        mangaTitle: input.mangaTitle,
        chapterId: input.chapterId,
        pageIndex: only.pageIndex,
        imagePath: only.imagePath,
        mime: only.mime,
        force: true,
      });
      return { results: [single], providerLabel: single.providerUsed, apiRequestsUsed: 1 };
    }

    const settings = this.db.getSettings();
    const slots = this.resolveOrderedSlots(settings);
    if (slots.length === 0) {
      throw Object.assign(
        new Error(
          'Nenhuma API Key ativa configurada. Abra Configurações para colar sua chave do Gemini, Groq ou OpenRouter.',
        ),
        { statusCode: 400 },
      );
    }

    const glossary = settings.useGlossary ? this.db.getGlossary(input.mangaId, 35) : [];
    const glossaryHint =
      glossary.length > 0
        ? `\nGlossário deste mangá (${input.mangaTitle}):\n${glossary
            .map((g) => `- ${g.term} => ${g.translation}`)
            .join('\n')}`
        : `\nMangá: ${input.mangaTitle}`;

    const encodedPages = input.pages.map((p) => ({
      pageIndex: p.pageIndex,
      mime: p.mime,
      base64: fs.readFileSync(p.imagePath).toString('base64'),
    }));

    const errors: string[] = [];

    // Try true multi-page single-request batch on Gemini slots first
    for (const slot of slots) {
      if (input.signal?.aborted) {
        throw new Error('Tradução cancelada.');
      }
      const providerLabel = `${PROVIDER_CATALOG[slot.type].shortName} (${slot.model})`;
      input.onAttemptingProvider?.(providerLabel);

      if (slot.type === 'gemini') {
        try {
          const raw = await this.callGeminiBatchVision(slot, encodedPages, glossaryHint, input.signal);
          const parsed = parseBatchVisionJson(
            raw,
            encodedPages.map((p) => p.pageIndex),
          );

          if (settings.useGlossary && parsed.glossary.length > 0) {
            this.db.upsertGlossary(input.mangaId, parsed.glossary);
          }

          const results: PageTranslationDto[] = [];
          for (const p of encodedPages) {
            const bubbles = parsed.pages.get(p.pageIndex) ?? [];
            this.db.savePageTranslation({
              chapterId: input.chapterId,
              pageIndex: p.pageIndex,
              providerUsed: providerLabel,
              bubbles,
            });
            results.push({
              chapterId: input.chapterId,
              pageIndex: p.pageIndex,
              bubbles,
              providerUsed: providerLabel,
              fromCache: false,
            });
          }

          return { results, providerLabel, apiRequestsUsed: 1 };
        } catch (err) {
          const msg = err instanceof Error ? redactSecrets(err.message) : 'Erro desconhecido';
          errors.push(`${PROVIDER_CATALOG[slot.type].shortName}: ${msg}`);
          if (msg.includes('429') || msg.includes('503') || msg.includes('502')) {
            this.cooldownUntil.set(`${slot.type}:${slot.model}`, Date.now() + 60_000);
          }
        }
      }
    }

    // Fallback: translate each page sequentially using any healthy provider (including Groq/OpenRouter)
    const fallbackResults: PageTranslationDto[] = [];
    let reqs = 0;
    let lastProvider = '';
    for (const p of input.pages) {
      if (input.signal?.aborted) {
        throw new Error('Tradução cancelada.');
      }
      const tr = await this.translatePage({
        mangaId: input.mangaId,
        mangaTitle: input.mangaTitle,
        chapterId: input.chapterId,
        pageIndex: p.pageIndex,
        imagePath: p.imagePath,
        mime: p.mime,
        force: true,
      });
      fallbackResults.push(tr);
      reqs += 1;
      lastProvider = tr.providerUsed;
    }

    if (fallbackResults.length > 0) {
      return { results: fallbackResults, providerLabel: lastProvider, apiRequestsUsed: reqs };
    }

    throw Object.assign(
      new Error(`Falha em todos os provedores: ${errors.join(' | ')}`),
      { statusCode: 502 },
    );
  }

  private async callGeminiBatchVision(
    slot: ResolvedProviderSlot,
    pages: Array<{ pageIndex: number; mime: string; base64: string }>,
    glossaryHint: string,
    externalSignal?: AbortSignal,
  ): Promise<string> {
    const url = assertSafeHttpsUrl(
      `${slot.endpoint}/${encodeURIComponent(slot.model)}:generateContent`,
    );

    const indexList = pages.map((p) => p.pageIndex).join(', ');
    const batchPrompt = `${SYSTEM_VISION_PROMPT}${glossaryHint}\n\nAbaixo estão ${pages.length} páginas de mangá em sequência, identificadas pelos índices [${indexList}]. Retorne um objeto JSON com "pages": [{ "page_index": <índice exato>, "bubbles": [...] }] preservando exatamente cada page_index.`;

    const parts: Array<Record<string, unknown>> = [{ text: batchPrompt }];
    for (const p of pages) {
      parts.push({ text: `=== PÁGINA page_index=${p.pageIndex} ===` });
      parts.push({ inline_data: { mime_type: p.mime, data: p.base64 } });
    }

    const thinkingConfig = buildGeminiThinkingConfig(slot.model);
    const generationConfig: Record<string, unknown> = {
      temperature: 0.1,
      responseMimeType: 'application/json',
      responseSchema: GEMINI_BATCH_RESPONSE_SCHEMA,
    };
    if (thinkingConfig) {
      generationConfig.thinkingConfig = thinkingConfig;
    }

    const signals = [AbortSignal.timeout(65_000)];
    if (externalSignal) signals.push(externalSignal);

    const res = await fetch(url.toString(), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-goog-api-key': slot.apiKey,
      },
      body: JSON.stringify({
        contents: [{ parts }],
        generationConfig,
      }),
      signal: AbortSignal.any(signals),
    });

    if (!res.ok) {
      const body = redactSecrets(await res.text().catch(() => ''));
      throw new Error(`HTTP ${res.status} ${body}`.trim());
    }

    const data = (await res.json()) as {
      candidates?: Array<{
        content?: { parts?: Array<{ text?: string; thought?: boolean }> };
      }>;
    };
    const resParts = data.candidates?.[0]?.content?.parts ?? [];
    const text = resParts
      .filter((p) => p.thought !== true && typeof p.text === 'string')
      .map((p) => p.text!)
      .join('')
      .trim();
    if (!text) {
      throw new Error('Resposta vazia do Gemini em lote.');
    }
    return text;
  }

  async translatePage(input: {
    mangaId: string;
    mangaTitle: string;
    chapterId: string;
    pageIndex: number;
    imagePath: string;
    mime: string;
    force?: boolean;
  }): Promise<PageTranslationDto> {
    if (!input.force) {
      const cached = this.db.getPageTranslation(input.chapterId, input.pageIndex);
      if (cached) return cached;
    }

    const settings = this.db.getSettings();
    const slots = this.resolveOrderedSlots(settings);
    if (slots.length === 0) {
      throw Object.assign(
        new Error('Nenhuma API Key ativa configurada. Abra as Configurações para adicionar Gemini, Groq ou OpenRouter.'),
        { statusCode: 400 },
      );
    }

    const base64Data = fs.readFileSync(input.imagePath).toString('base64');
    const glossary = settings.useGlossary ? this.db.getGlossary(input.mangaId, 30) : [];
    const glossaryHint =
      glossary.length > 0
        ? `\nGlossário deste mangá (${input.mangaTitle}):\n${glossary
            .map((g) => `- ${g.term} => ${g.translation}`)
            .join('\n')}`
        : `\nMangá: ${input.mangaTitle}`;

    const errors: string[] = [];

    for (const slot of slots) {
      try {
        const raw =
          slot.type === 'gemini'
            ? await this.callGeminiVision(slot, base64Data, input.mime, glossaryHint)
            : await this.callOpenAiVision(slot, base64Data, input.mime, glossaryHint);

        const parsed = parseVisionBubblesJson(raw);
        const providerLabel = `${PROVIDER_CATALOG[slot.type].shortName} (${slot.model})`;

        this.db.savePageTranslation({
          chapterId: input.chapterId,
          pageIndex: input.pageIndex,
          providerUsed: providerLabel,
          bubbles: parsed.bubbles,
        });

        if (settings.useGlossary && parsed.glossary.length > 0) {
          this.db.upsertGlossary(input.mangaId, parsed.glossary);
        }

        return {
          chapterId: input.chapterId,
          pageIndex: input.pageIndex,
          bubbles: parsed.bubbles,
          providerUsed: providerLabel,
          fromCache: false,
        };
      } catch (err) {
        const msg = err instanceof Error ? redactSecrets(err.message) : 'Erro desconhecido';
        errors.push(`${PROVIDER_CATALOG[slot.type].shortName}: ${msg}`);
        if (msg.includes('429') || msg.includes('503') || msg.includes('502')) {
          this.cooldownUntil.set(`${slot.type}:${slot.model}`, Date.now() + 60_000);
        }
      }
    }

    throw Object.assign(
      new Error(`Falha em todos os provedores configurados: ${errors.join(' | ')}`),
      { statusCode: 502 },
    );
  }

  private async callTextPing(slot: ResolvedProviderSlot): Promise<string> {
    if (slot.type === 'gemini') {
      const url = assertSafeHttpsUrl(
        `${slot.endpoint}/${encodeURIComponent(slot.model)}:generateContent`,
      );
      const res = await fetch(url.toString(), {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'x-goog-api-key': slot.apiKey,
        },
        body: JSON.stringify({
          contents: [{ parts: [{ text: 'Traduza "Hello!" para PT-BR em 1 palavra.' }] }],
          generationConfig: { maxOutputTokens: 20, temperature: 0 },
        }),
        signal: AbortSignal.timeout(15_000),
      });
      if (!res.ok) {
        const body = redactSecrets(await res.text().catch(() => ''));
        throw new Error(`HTTP ${res.status} ${body}`.trim());
      }
      const data = (await res.json()) as {
        candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
      };
      return data.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || 'OK';
    }

    const url = assertSafeHttpsUrl(slot.endpoint);
    const res = await fetch(url.toString(), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${slot.apiKey}`,
      },
      body: JSON.stringify({
        model: slot.model,
        messages: [{ role: 'user', content: 'Traduza "Hello!" para PT-BR em 1 palavra.' }],
        max_tokens: 20,
        temperature: 0,
      }),
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok) {
      const body = redactSecrets(await res.text().catch(() => ''));
      throw new Error(`HTTP ${res.status} ${body}`.trim());
    }
    const data = (await res.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };
    return data.choices?.[0]?.message?.content?.trim() || 'OK';
  }

  private async callGeminiVision(
    slot: ResolvedProviderSlot,
    base64Data: string,
    mime: string,
    glossaryHint: string,
  ): Promise<string> {
    const url = assertSafeHttpsUrl(
      `${slot.endpoint}/${encodeURIComponent(slot.model)}:generateContent`,
    );

    const thinkingConfig = buildGeminiThinkingConfig(slot.model);
    const generationConfig: Record<string, unknown> = {
      temperature: 0.1,
      responseMimeType: 'application/json',
      responseSchema: GEMINI_RESPONSE_SCHEMA,
    };
    if (thinkingConfig) {
      generationConfig.thinkingConfig = thinkingConfig;
    }

    const res = await fetch(url.toString(), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-goog-api-key': slot.apiKey,
      },
      body: JSON.stringify({
        contents: [
          {
            parts: [
              { text: `${SYSTEM_VISION_PROMPT}${glossaryHint}` },
              { inline_data: { mime_type: mime, data: base64Data } },
            ],
          },
        ],
        generationConfig,
      }),
      signal: AbortSignal.timeout(40_000),
    });

    if (!res.ok) {
      const body = redactSecrets(await res.text().catch(() => ''));
      throw new Error(`HTTP ${res.status} ${body}`.trim());
    }

    const data = (await res.json()) as {
      candidates?: Array<{
        content?: { parts?: Array<{ text?: string; thought?: boolean }> };
      }>;
    };
    const parts = data.candidates?.[0]?.content?.parts ?? [];
    const text = parts
      .filter((p) => p.thought !== true && typeof p.text === 'string')
      .map((p) => p.text!)
      .join('')
      .trim();
    if (!text) {
      throw new Error('Resposta vazia do Gemini.');
    }
    return text;
  }

  private async callOpenAiVision(
    slot: ResolvedProviderSlot,
    base64Data: string,
    mime: string,
    glossaryHint: string,
  ): Promise<string> {
    const url = assertSafeHttpsUrl(slot.endpoint);
    const res = await fetch(url.toString(), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${slot.apiKey}`,
      },
      body: JSON.stringify({
        model: slot.model,
        temperature: 0.1,
        messages: [
          { role: 'system', content: `${SYSTEM_VISION_PROMPT}${glossaryHint}` },
          {
            role: 'user',
            content: [
              { type: 'text', text: 'Detecte e traduza todos os balões desta página para PT-BR em JSON.' },
              {
                type: 'image_url',
                image_url: { url: `data:${mime};base64,${base64Data}` },
              },
            ],
          },
        ],
      }),
      signal: AbortSignal.timeout(35_000),
    });

    if (!res.ok) {
      const body = redactSecrets(await res.text().catch(() => ''));
      throw new Error(`HTTP ${res.status} ${body}`.trim());
    }

    const data = (await res.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };
    const text = data.choices?.[0]?.message?.content;
    if (!text) {
      throw new Error('Resposta vazia do provedor.');
    }
    return text;
  }
}

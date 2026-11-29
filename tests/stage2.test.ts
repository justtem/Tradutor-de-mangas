import assert from "node:assert/strict";
import test from "node:test";
import { arrayBufferToBase64, isSafeRemoteImageUrl } from "../src/background/index";
import {
  TranslatorApiError,
  resetModelCooldowns,
  translateMangaImage,
} from "../src/background/translatorApi";
import {
  decodeSafeHtmlEntities,
  detectImageMimeFromBytes,
  normalizeImageMimeType,
  parseTranslationResult,
  sanitizeSettings,
} from "../src/types/translation";

test("parseTranslationResult valida balões válidos e descarta entradas malformadas/inseguras", () => {
  const parsed = parseTranslationResult({
    bubbles: [
      {
        box_2d: [120, 450, 260, 620],
        translated_text: "Não pode ser... ele desviou!",
        bg_color: "#FFFFFF",
        text_color: "#111111",
      },
      {
        box_2d: [500, 100, 400, 300], // ymin > ymax (inválido)
        translated_text: "Caixa invertida",
        bg_color: "#FFFFFF",
        text_color: "#000000",
      },
      {
        box_2d: [10, 10, 100, 100],
        translated_text: "Cor maliciosa",
        bg_color: "#FFFFFF; background-image: url(https://evil.example)",
        text_color: "#000000",
      },
      {
        box_2d: [-10, 0, 100, 100], // fora de 0..1000
        translated_text: "Fora do limite",
        bg_color: "#FFFFFF",
        text_color: "#000000",
      },
    ],
  });

  assert.ok(parsed);
  assert.equal(parsed.bubbles.length, 1);
  assert.deepEqual(parsed.bubbles[0], {
    box_2d: [120, 450, 260, 620],
    translated_text: "Não pode ser... ele desviou!",
    bg_color: "#FFFFFF",
    text_color: "#111111",
  });
});

test("parseTranslationResult rejeita payload sem array bubbles", () => {
  assert.equal(parseTranslationResult(null), null);
  assert.equal(parseTranslationResult({}), null);
  assert.equal(parseTranslationResult({ bubbles: "invalido" }), null);
});

test("parseTranslationResult aceita formato compacto (b/box/t/dark) de baixa latência", () => {
  const parsed = parseTranslationResult({
    b: [
      { box: [100, 200, 300, 400], t: "Oi!" },
      { box: [400, 500, 600, 700], t: "Cuidado!", dark: true },
    ],
  });

  assert.ok(parsed);
  assert.equal(parsed.bubbles.length, 2);
  assert.deepEqual(parsed.bubbles[0], {
    box_2d: [100, 200, 300, 400],
    translated_text: "Oi!",
    bg_color: "#FFFFFF",
    text_color: "#111111",
  });
  assert.deepEqual(parsed.bubbles[1], {
    box_2d: [400, 500, 600, 700],
    translated_text: "Cuidado!",
    bg_color: "#111111",
    text_color: "#FFFFFF",
  });
});

test("decodeSafeHtmlEntities decodifica entidades numéricas e nomeadas de PT-BR com segurança", () => {
  assert.equal(
    decodeSafeHtmlEntities("Voc&#234; pode perguntar no 49&#186; andar. J&#225; n&#227;o &#233; cedo!"),
    "Você pode perguntar no 49º andar. Já não é cedo!",
  );
  assert.equal(
    decodeSafeHtmlEntities("Caf&#xE9; &amp; P&atilde;o &mdash; &quot;OK&quot;"),
    'Café & Pão — "OK"',
  );
});

test("isSafeRemoteImageUrl libera HTTPS de CDNs e bloqueia esquemas/hosts locais (anti-SSRF)", () => {
  assert.equal(
    isSafeRemoteImageUrl("https://uploads.mangadex.org/data/abc/1.jpg"),
    true,
  );
  assert.equal(
    isSafeRemoteImageUrl("https://node-01.mangadex.network/data-saver/xyz/2.webp"),
    true,
  );

  assert.equal(isSafeRemoteImageUrl("http://uploads.mangadex.org/1.jpg"), false);
  assert.equal(isSafeRemoteImageUrl("file:///etc/passwd"), false);
  assert.equal(isSafeRemoteImageUrl("javascript:alert(1)"), false);
  assert.equal(isSafeRemoteImageUrl("https://localhost/image.png"), false);
  assert.equal(isSafeRemoteImageUrl("https://127.0.0.1/image.png"), false);
  assert.equal(isSafeRemoteImageUrl("https://192.168.0.10/image.png"), false);
  assert.equal(isSafeRemoteImageUrl("https://169.254.169.254/latest/meta-data"), false);
  assert.equal(isSafeRemoteImageUrl("https://user:pass@mangadex.org/1.png"), false);
});

test("arrayBufferToBase64 converte buffers multi-chunk corretamente", () => {
  const bytes = new Uint8Array(12_000);
  for (let i = 0; i < bytes.length; i += 1) {
    bytes[i] = i % 256;
  }

  const encoded = arrayBufferToBase64(bytes.buffer);
  const decoded = Buffer.from(encoded, "base64");
  assert.equal(decoded.length, bytes.length);
  assert.equal(decoded[0], 0);
  assert.equal(decoded[255], 255);
  assert.equal(decoded[11_999], 11_999 % 256);
});

test("translateMangaImage envia API Key somente via header e valida resposta estruturada", async () => {
  let capturedUrl = "";
  let capturedHeaderKey = "";

  const mockFetch: typeof fetch = async (input, init) => {
    capturedUrl = String(input);
    const headers = init?.headers as Record<string, string>;
    capturedHeaderKey = headers["x-goog-api-key"] ?? "";

    const body = {
      candidates: [
        {
          content: {
            parts: [
              {
                text: JSON.stringify({
                  bubbles: [
                    {
                      box_2d: [100, 200, 300, 500],
                      translated_text: "Espere por mim!",
                      bg_color: "#FFFFFF",
                      text_color: "#111111",
                    },
                  ],
                }),
              },
            ],
          },
        },
      ],
    };

    return new Response(JSON.stringify(body), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };

  const fakeApiKey = "TEST_DUMMY_GEMINI_KEY_UNIT_ONLY_012345";
  const result = await translateMangaImage({
    apiKey: fakeApiKey,
    model: "gemini-3.8-flash",
    sourceLanguage: "auto",
    targetLanguage: "pt-BR",
    mimeType: "image/jpeg",
    base64Data: "AQID",
    fetchImpl: mockFetch,
  });

  assert.equal(capturedUrl.includes(fakeApiKey), false);
  assert.equal(capturedHeaderKey, fakeApiKey);
  assert.equal(result.bubbles.length, 1);
  assert.equal(result.bubbles[0]?.translated_text, "Espere por mim!");
});

test("translateMangaImage mapeia HTTP 429 para RATE_LIMITED sem vazar API Key", async () => {
  resetModelCooldowns();
  const fakeApiKey = "TEST_DUMMY_SECRET_KEY_NEVER_LEAK_98765";
  const mockFetch: typeof fetch = async () =>
    new Response(
      JSON.stringify({
        error: {
          status: "RESOURCE_EXHAUSTED",
          message: `Quota exceeded for key ${fakeApiKey}`,
        },
      }),
      { status: 429, headers: { "Content-Type": "application/json" } },
    );

  await assert.rejects(
    () =>
      translateMangaImage({
        apiKey: fakeApiKey,
        model: "gemini-3.8-flash",
        sourceLanguage: "ja",
        targetLanguage: "pt-BR",
        mimeType: "image/png",
        base64Data: "AQID",
        fetchImpl: mockFetch,
        sleepImpl: async () => undefined,
      }),
    (error: unknown) => {
      assert.ok(error instanceof TranslatorApiError);
      assert.equal(error.code, "RATE_LIMITED");
      assert.equal(error.message.includes(fakeApiKey), false);
      assert.equal(error.message.includes("RESOURCE_EXHAUSTED"), true);
      return true;
    },
  );
  resetModelCooldowns();
});

test("sanitizeSettings migra modelos descontinuados para gemini-3.5-flash-lite", () => {
  const migrated = sanitizeSettings({
    apiKey: "TEST_DUMMY_GEMINI_KEY_UNIT_ONLY_012345",
    enabled: true,
    sourceLanguage: "auto",
    targetLanguage: "pt-BR",
    model: "gemini-2.5-flash",
  });
  assert.equal(migrated.model, "gemini-3.5-flash-lite");
});

test("translateMangaImage faz fallback automático para outro modelo Flash em erro HTTP 503", async () => {
  resetModelCooldowns();
  const attemptedUrls: string[] = [];
  const mockFetch: typeof fetch = async (input) => {
    const url = String(input);
    attemptedUrls.push(url);

    if (attemptedUrls.length === 1) {
      return new Response(
        JSON.stringify({
          error: { status: "UNAVAILABLE", message: "High demand" },
        }),
        { status: 503, headers: { "Content-Type": "application/json" } },
      );
    }

    return new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [
                {
                  text: JSON.stringify({
                    bubbles: [
                      {
                        box_2d: [50, 50, 150, 200],
                        translated_text: "Funcionou no fallback!",
                        bg_color: "#FFFFFF",
                        text_color: "#111111",
                      },
                    ],
                  }),
                },
              ],
            },
          },
        ],
      }),
      { status: 200, headers: { "Content-Type": "application/json" } },
    );
  };

  let fakeNow = 10_000;
  const result = await translateMangaImage({
    apiKey: "TEST_DUMMY_GEMINI_KEY_UNIT_ONLY_012345",
    model: "gemini-3.5-flash-lite",
    sourceLanguage: "en",
    targetLanguage: "pt-BR",
    mimeType: "image/jpeg",
    base64Data: "AQID",
    fetchImpl: mockFetch,
    sleepImpl: async () => undefined,
    nowImpl: () => fakeNow,
  });

  assert.equal(attemptedUrls.length, 2);
  assert.equal(attemptedUrls[0]?.includes("gemini-3.5-flash-lite"), true);
  assert.equal(attemptedUrls[1]?.includes("gemini-3.6-flash"), true);
  assert.equal(result.bubbles[0]?.translated_text, "Funcionou no fallback!");

  // Na página seguinte (dentro de 60s), o circuit breaker deve pular direto para o modelo saudável (3.6-flash)!
  fakeNow += 5_000;
  attemptedUrls.length = 0;
  await translateMangaImage({
    apiKey: "TEST_DUMMY_GEMINI_KEY_UNIT_ONLY_012345",
    model: "gemini-3.5-flash-lite",
    sourceLanguage: "en",
    targetLanguage: "pt-BR",
    mimeType: "image/jpeg",
    base64Data: "AQID",
    fetchImpl: mockFetch,
    sleepImpl: async () => undefined,
    nowImpl: () => fakeNow,
  });
  assert.equal(attemptedUrls[0]?.includes("gemini-3.6-flash"), true);
  resetModelCooldowns();
});

test("normalizeImageMimeType e detectImageMimeFromBytes reconhecem formatos de mangá", () => {
  assert.equal(normalizeImageMimeType("image/jpg; charset=utf-8"), "image/jpeg");
  assert.equal(normalizeImageMimeType("application/octet-stream"), null);

  assert.equal(
    detectImageMimeFromBytes(
      new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 0, 0, 0, 0, 0, 0, 0]),
    ),
    "image/jpeg",
  );
  assert.equal(
    detectImageMimeFromBytes(
      new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0]),
    ),
    "image/png",
  );
  assert.equal(
    detectImageMimeFromBytes(
      new Uint8Array([
        0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50,
      ]),
    ),
    "image/webp",
  );
});

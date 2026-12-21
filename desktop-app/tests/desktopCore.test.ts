import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import type { AddressInfo } from 'node:net';
import { createApp } from '../server/src/app';
import { LocalDatabase } from '../server/src/db/localDatabase';
import { SecureKeyStore } from '../server/src/security/secureKeyStore';
import { assertSafeHttpsUrl, redactSecrets } from '../server/src/security/urlSafety';
import { shouldTriggerNextChapterPrefetch } from '../server/src/services/chapterPipeline';
import {
  parseBatchVisionJson,
  parseVisionBubblesJson,
} from '../server/src/services/translatorService';

test('UrlSafety bloqueia HTTP, IPs privados/loopback, credenciais e redige chaves', () => {
  assert.doesNotThrow(() => assertSafeHttpsUrl('https://api.mangadex.org/manga'));
  assert.throws(() => assertSafeHttpsUrl('http://api.mangadex.org/manga'));
  assert.throws(() => assertSafeHttpsUrl('https://127.0.0.1/secret'));
  assert.throws(() => assertSafeHttpsUrl('https://169.254.169.254/latest/meta-data'));
  assert.throws(() => assertSafeHttpsUrl('https://192.168.1.1/admin'));
  assert.throws(() => assertSafeHttpsUrl('https://user:pass@api.mangadex.org/manga'));

  const redacted = redactSecrets('Erro Bearer sk-or-v1-abcdefghijklmnopqrstuvwxyz123456 e AIzaSyD1234567890abcdefghijk');
  assert.equal(redacted.includes('sk-or-v1'), false);
  assert.equal(redacted.includes('AIzaSyD'), false);
});

test('SecureKeyStore criptografa chaves em AES-256-GCM e mascara exibição', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mlt-vault-'));
  try {
    const store = new SecureKeyStore(tmpDir, false);
    const fakeKey = 'gsk_test_fake_secret_value_998877';
    store.saveKey('groq', fakeKey);

    // O arquivo em disco NÃO pode conter a chave em texto claro
    const rawFile = fs.readFileSync(path.join(tmpDir, 'keys.vault.json'), 'utf8');
    assert.equal(rawFile.includes(fakeKey), false);

    assert.equal(store.readKey('groq'), fakeKey);
    assert.equal(SecureKeyStore.maskKey(fakeKey), '••••8877');

    store.saveKey('groq', '');
    assert.equal(store.readKey('groq'), '');
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('parseVisionBubblesJson valida box_2d e cores hex e descarta inválidos', () => {
  const raw = JSON.stringify({
    bubbles: [
      {
        box_2d: [100, 200, 300, 500],
        original_text: 'Hello!',
        translated_text: 'Olá!',
        bg_color: '#FFFFFF',
        text_color: '#111111',
      },
      {
        box_2d: [900, 500, 200, 600], // inválido: ymin > ymax
        translated_text: 'Invalido',
      },
    ],
    glossary: [{ term: 'Sensei', translation: 'Mestre' }],
  });

  const parsed = parseVisionBubblesJson(raw);
  assert.equal(parsed.bubbles.length, 1);
  assert.equal(parsed.bubbles[0]?.translatedText, 'Olá!');
  assert.equal(parsed.glossary[0]?.translation, 'Mestre');
});

test('shouldTriggerNextChapterPrefetch dispara exatamente a partir de 50% e parseBatchVisionJson separa páginas', () => {
  assert.equal(shouldTriggerNextChapterPrefetch(0, 10), false); // 10%
  assert.equal(shouldTriggerNextChapterPrefetch(3, 10), false); // 40%
  assert.equal(shouldTriggerNextChapterPrefetch(4, 10), true); // 50%
  assert.equal(shouldTriggerNextChapterPrefetch(9, 10), true); // 100%

  const batchRaw = JSON.stringify({
    pages: [
      {
        page_index: 0,
        bubbles: [
          {
            box_2d: [10, 20, 100, 200],
            translated_text: 'Página 1',
            bg_color: '#FFFFFF',
            text_color: '#111111',
          },
        ],
      },
      {
        page_index: 2,
        bubbles: [
          {
            box_2d: [50, 50, 200, 300],
            translated_text: 'Página 3',
            bg_color: '#111111',
            text_color: '#FFFFFF',
          },
        ],
      },
    ],
    glossary: [{ term: 'Nakama', translation: 'Companheiro' }],
  });

  const parsed = parseBatchVisionJson(batchRaw, [0, 1, 2]);
  assert.equal(parsed.pages.get(0)?.[0]?.translatedText, 'Página 1');
  assert.equal(parsed.pages.get(1)?.length, 0);
  assert.equal(parsed.pages.get(2)?.[0]?.translatedText, 'Página 3');
  assert.equal(parsed.glossary[0]?.translation, 'Companheiro');
});

test('API REST local protege Origin, valida Zod strict e nunca retorna API Key em texto claro', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mlt-api-'));
  const ctx = createApp({ dataDir: tmpDir, useDpapi: false });
  const server = http.createServer(ctx.app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
  const port = (server.address() as AddressInfo).port;
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    const health = await fetch(`${baseUrl}/api/health`);
    assert.equal(health.status, 200);

    const evilOrigin = await fetch(`${baseUrl}/api/settings`, {
      headers: { Origin: 'https://evil.example.com' },
    });
    assert.equal(evilOrigin.status, 403);

    const initial = (await (await fetch(`${baseUrl}/api/settings`)).json()) as {
      primaryProviderType: string;
      providers: Record<string, { type: string; enabled: boolean; model: string; customBaseUrl: string; hasApiKey: boolean }>;
      useGlossary: boolean;
      dataSaver: boolean;
      readingMode: string;
      dimLevel: number;
      defaultLanguagesFilter: string[];
    };

    const secret = 'AIzaSyFakeKeyForUnitTestOnly123456';
    const saveRes = await fetch(`${baseUrl}/api/settings`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        primaryProviderType: 'gemini',
        providers: {
          gemini: { type: 'gemini', enabled: true, model: 'gemini-3.5-flash-lite', customBaseUrl: '', apiKey: secret },
          groq: { type: 'groq', enabled: true, model: 'qwen/qwen3.8-27b', customBaseUrl: '' },
          openrouter: { type: 'openrouter', enabled: true, model: 'openrouter/free', customBaseUrl: '' },
          custom_openai: { type: 'custom_openai', enabled: false, model: '', customBaseUrl: '' },
        },
        useGlossary: initial.useGlossary,
        dataSaver: initial.dataSaver,
        readingMode: initial.readingMode,
        dimLevel: 0.2,
        defaultLanguagesFilter: ['en', 'ja'],
      }),
    });
    assert.equal(saveRes.status, 200);
    const savedText = await saveRes.text();
    assert.equal(savedText.includes(secret), false);
    const savedJson = JSON.parse(savedText) as {
      providers: { gemini: { hasApiKey: boolean; maskedKey: string } };
    };
    assert.equal(savedJson.providers.gemini.hasApiKey, true);
    assert.equal(savedJson.providers.gemini.maskedKey, '••••3456');

    const badBody = await fetch(`${baseUrl}/api/settings`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ malicious: true }),
    });
    assert.equal(badBody.status, 400);

    // Verifica persistência SQLite de tradução
    const db = new LocalDatabase(path.join(tmpDir, 'check.db'));
    db.savePageTranslation({
      chapterId: '11111111-1111-1111-1111-111111111111',
      pageIndex: 0,
      providerUsed: 'Gemini',
      bubbles: [],
    });
    assert.equal(db.listTranslatedPageIndices('11111111-1111-1111-1111-111111111111').length, 1);
    db.close();
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    ctx.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

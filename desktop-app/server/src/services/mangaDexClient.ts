import fs from 'node:fs';
import path from 'node:path';
import type { MangaChapterDto, MangaSummaryDto } from '../../../shared/types';
import { assertSafeHttpsUrl, isValidUuid } from '../security/urlSafety';

const API_BASE = 'https://api.mangadex.org';
const USER_AGENT = 'MangaLiveDesktop/0.1.0';
const MAX_IMAGE_BYTES = 25 * 1024 * 1024;

interface RawAtHomeManifest {
  chapterId: string;
  baseUrl: string;
  hash: string;
  qualityPath: string;
  files: string[];
  fetchedAtMs: number;
}

function pickLocalizedText(obj: Record<string, string> | undefined): string {
  if (!obj) return '';
  return (
    obj['pt-br'] ||
    obj.en ||
    obj['ja-ro'] ||
    obj.ja ||
    Object.values(obj).find((v) => typeof v === 'string' && v.trim().length > 0) ||
    ''
  );
}

const COVER_FILE_RE = /^[a-zA-Z0-9._-]{1,120}$/;

export class MangaDexClient {
  readonly pagesCacheDir: string;
  readonly coversCacheDir: string;
  private readonly manifestCache = new Map<string, RawAtHomeManifest>();

  constructor(cacheDir: string) {
    this.pagesCacheDir = path.join(cacheDir, 'pages');
    this.coversCacheDir = path.join(cacheDir, 'covers');
    fs.mkdirSync(this.pagesCacheDir, { recursive: true });
    fs.mkdirSync(this.coversCacheDir, { recursive: true });
  }

  private async fetchJson<T>(rawUrl: string): Promise<T> {
    const safeUrl = assertSafeHttpsUrl(rawUrl);
    const res = await fetch(safeUrl.toString(), {
      headers: {
        Accept: 'application/json',
        'User-Agent': USER_AGENT,
      },
      signal: AbortSignal.timeout(20_000),
    });
    if (!res.ok) {
      throw Object.assign(new Error(`MangaDex respondeu HTTP ${res.status}.`), {
        statusCode: res.status >= 500 ? 502 : 400,
      });
    }
    return (await res.json()) as T;
  }

  async searchManga(params: {
    query: string;
    languages: string[];
    sortByLatest: boolean;
    limit?: number;
  }): Promise<MangaSummaryDto[]> {
    const url = new URL(`${API_BASE}/manga`);
    url.searchParams.set('limit', String(Math.max(1, Math.min(40, params.limit ?? 24))));
    url.searchParams.append('includes[]', 'cover_art');
    url.searchParams.append('contentRating[]', 'safe');
    url.searchParams.append('contentRating[]', 'suggestive');
    url.searchParams.set('hasAvailableChapters', 'true');

    const cleanQuery = params.query.trim();
    if (cleanQuery.length > 0) {
      url.searchParams.set('title', cleanQuery);
      url.searchParams.set('order[relevance]', 'desc');
    } else if (params.sortByLatest) {
      url.searchParams.set('order[latestUploadedChapter]', 'desc');
    } else {
      url.searchParams.set('order[followedCount]', 'desc');
    }

    for (const lang of params.languages) {
      if (lang === 'en' || lang === 'ja') {
        url.searchParams.append('availableTranslatedLanguage[]', lang);
      }
    }

    const payload = await this.fetchJson<{ data?: Array<Record<string, unknown>> }>(url.toString());
    const items = payload.data ?? [];
    return items.map((item) => this.parseMangaSummary(item)).filter((m): m is MangaSummaryDto => m !== null);
  }

  async getChapters(
    mangaId: string,
    languages: string[],
    cachedCounts: Map<string, number>,
  ): Promise<MangaChapterDto[]> {
    if (!isValidUuid(mangaId)) {
      throw Object.assign(new Error('ID de mangá inválido.'), { statusCode: 400 });
    }

    const all: MangaChapterDto[] = [];
    let offset = 0;
    const pageSize = 500;
    const maxChapters = 2500;

    while (offset < maxChapters) {
      const url = new URL(`${API_BASE}/manga/${mangaId}/feed`);
      url.searchParams.set('limit', String(pageSize));
      url.searchParams.set('offset', String(offset));
      url.searchParams.append('includes[]', 'scanlation_group');
      url.searchParams.append('contentRating[]', 'safe');
      url.searchParams.append('contentRating[]', 'suggestive');
      url.searchParams.set('order[chapter]', 'asc');

      for (const lang of languages) {
        if (lang === 'en' || lang === 'ja' || lang === 'pt-br') {
          url.searchParams.append('translatedLanguage[]', lang);
        }
      }

      const payload = await this.fetchJson<{
        data?: Array<Record<string, unknown>>;
        total?: number;
      }>(url.toString());
      const rows = payload.data ?? [];

      for (const row of rows) {
        const parsed = this.parseChapter(row, mangaId, cachedCounts);
        if (parsed) all.push(parsed);
      }

      const total = typeof payload.total === 'number' ? payload.total : rows.length;
      offset += rows.length;
      if (rows.length < pageSize || offset >= total) break;
    }

    return all;
  }

  async getChapterManifest(chapterId: string, dataSaver: boolean): Promise<RawAtHomeManifest> {
    if (!isValidUuid(chapterId)) {
      throw Object.assign(new Error('ID de capítulo inválido.'), { statusCode: 400 });
    }

    const cacheKey = `${chapterId}:${dataSaver ? 'saver' : 'full'}`;
    const existing = this.manifestCache.get(cacheKey);
    // MangaDex At-Home tokens last ~15 min; reuse for 10 min
    if (existing && Date.now() - existing.fetchedAtMs < 10 * 60_000) {
      return existing;
    }

    const payload = await this.fetchJson<{
      baseUrl?: string;
      chapter?: { hash?: string; data?: string[]; dataSaver?: string[] };
    }>(`${API_BASE}/at-home/server/${chapterId}`);

    const baseUrl = payload.baseUrl ?? '';
    assertSafeHttpsUrl(baseUrl);

    const hash = payload.chapter?.hash ?? '';
    const files = dataSaver
      ? payload.chapter?.dataSaver ?? payload.chapter?.data ?? []
      : payload.chapter?.data ?? [];
    const qualityPath = dataSaver && (payload.chapter?.dataSaver?.length ?? 0) > 0 ? 'data-saver' : 'data';

    const manifest: RawAtHomeManifest = {
      chapterId,
      baseUrl: baseUrl.replace(/\/+$/, ''),
      hash,
      qualityPath,
      files,
      fetchedAtMs: Date.now(),
    };
    this.manifestCache.set(cacheKey, manifest);
    return manifest;
  }

  async getOrDownloadPage(
    chapterId: string,
    pageIndex: number,
    dataSaver: boolean,
  ): Promise<{ filePath: string; mime: string }> {
    if (!isValidUuid(chapterId)) {
      throw Object.assign(new Error('ID de capítulo inválido.'), { statusCode: 400 });
    }

    const chDir = path.join(this.pagesCacheDir, chapterId);
    fs.mkdirSync(chDir, { recursive: true });

    for (const ext of ['jpg', 'png', 'webp', 'gif']) {
      const existing = path.join(chDir, `${String(pageIndex + 1).padStart(4, '0')}.${ext}`);
      if (fs.existsSync(existing) && fs.statSync(existing).size > 0) {
        return { filePath: existing, mime: this.mimeFromExt(ext) };
      }
    }

    const manifest = await this.getChapterManifest(chapterId, dataSaver);
    const remoteFile = manifest.files[pageIndex];
    if (!remoteFile) {
      throw Object.assign(new Error('Página não encontrada neste capítulo.'), { statusCode: 404 });
    }

    const pageUrl = `${manifest.baseUrl}/${manifest.qualityPath}/${manifest.hash}/${encodeURIComponent(remoteFile)}`;
    const safeUrl = assertSafeHttpsUrl(pageUrl);
    const res = await fetch(safeUrl.toString(), {
      headers: { 'User-Agent': USER_AGENT },
      signal: AbortSignal.timeout(25_000),
    });
    if (!res.ok) {
      throw Object.assign(new Error(`Falha ao baixar página do MangaDex (HTTP ${res.status}).`), {
        statusCode: 502,
      });
    }

    const contentType = (res.headers.get('content-type') || 'image/jpeg').split(';')[0]!.trim().toLowerCase();
    const buf = Buffer.from(await res.arrayBuffer());
    if (buf.length === 0 || buf.length > MAX_IMAGE_BYTES) {
      throw Object.assign(new Error('Imagem da página inválida ou muito grande.'), { statusCode: 502 });
    }

    const ext = this.extFromMime(contentType);
    const dest = path.join(chDir, `${String(pageIndex + 1).padStart(4, '0')}.${ext}`);
    fs.writeFileSync(dest, buf);
    return { filePath: dest, mime: this.mimeFromExt(ext) };
  }

  async getOrDownloadCover(
    mangaId: string,
    fileName: string,
  ): Promise<{ filePath: string; mime: string }> {
    if (!isValidUuid(mangaId) || !COVER_FILE_RE.test(fileName) || fileName.includes('..')) {
      throw Object.assign(new Error('Capa inválida.'), { statusCode: 400 });
    }

    const cacheFile = path.join(this.coversCacheDir, `${mangaId}_${fileName}`);
    if (fs.existsSync(cacheFile) && fs.statSync(cacheFile).size > 0) {
      return { filePath: cacheFile, mime: this.mimeFromExt(path.extname(fileName).slice(1)) };
    }

    // Try .512.jpg thumbnail first, fall back to original cover if 404
    const candidates = [
      `https://uploads.mangadex.org/covers/${mangaId}/${encodeURIComponent(fileName)}.512.jpg`,
      `https://uploads.mangadex.org/covers/${mangaId}/${encodeURIComponent(fileName)}`,
    ];

    for (const remoteUrl of candidates) {
      const safeUrl = assertSafeHttpsUrl(remoteUrl);
      const res = await fetch(safeUrl.toString(), {
        headers: { 'User-Agent': USER_AGENT },
        signal: AbortSignal.timeout(15_000),
      });
      if (!res.ok) continue;

      const contentType = (res.headers.get('content-type') || 'image/jpeg').split(';')[0]!.trim().toLowerCase();
      const buf = Buffer.from(await res.arrayBuffer());
      if (buf.length > 0 && buf.length <= MAX_IMAGE_BYTES) {
        fs.writeFileSync(cacheFile, buf);
        return { filePath: cacheFile, mime: contentType.startsWith('image/') ? contentType : 'image/jpeg' };
      }
    }

    throw Object.assign(new Error('Capa não encontrada no MangaDex.'), { statusCode: 404 });
  }

  getDiskCacheStats(): { imageCacheBytes: number; imageCachedPages: number } {
    if (!fs.existsSync(this.pagesCacheDir)) {
      return { imageCacheBytes: 0, imageCachedPages: 0 };
    }
    let bytes = 0;
    let count = 0;
    const stack = [this.pagesCacheDir];
    while (stack.length > 0) {
      const dir = stack.pop()!;
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) stack.push(full);
        else if (entry.isFile()) {
          try {
            bytes += fs.statSync(full).size;
            count += 1;
          } catch {
            // ignore
          }
        }
      }
    }
    return { imageCacheBytes: bytes, imageCachedPages: count };
  }

  clearDiskImageCache(): void {
    fs.rmSync(this.pagesCacheDir, { recursive: true, force: true });
    fs.mkdirSync(this.pagesCacheDir, { recursive: true });
    fs.rmSync(this.coversCacheDir, { recursive: true, force: true });
    fs.mkdirSync(this.coversCacheDir, { recursive: true });
  }

  private extFromMime(mime: string): string {
    switch (mime) {
      case 'image/png':
        return 'png';
      case 'image/webp':
        return 'webp';
      case 'image/gif':
        return 'gif';
      default:
        return 'jpg';
    }
  }

  private mimeFromExt(ext: string): string {
    switch (ext) {
      case 'png':
        return 'image/png';
      case 'webp':
        return 'image/webp';
      case 'gif':
        return 'image/gif';
      default:
        return 'image/jpeg';
    }
  }

  private parseMangaSummary(raw: Record<string, unknown>): MangaSummaryDto | null {
    const id = typeof raw.id === 'string' ? raw.id : '';
    if (!isValidUuid(id)) return null;

    const attrs = (raw.attributes ?? {}) as Record<string, unknown>;
    const title = pickLocalizedText(attrs.title as Record<string, string> | undefined) || 'Sem título';
    const description = pickLocalizedText(attrs.description as Record<string, string> | undefined);
    const originalLanguage = typeof attrs.originalLanguage === 'string' ? attrs.originalLanguage : 'ja';
    const availableLanguages = Array.isArray(attrs.availableTranslatedLanguages)
      ? attrs.availableTranslatedLanguages.filter((x): x is string => typeof x === 'string')
      : [];
    const status = typeof attrs.status === 'string' ? attrs.status : '';

    let coverFileName: string | null = null;
    const rels = Array.isArray(raw.relationships) ? raw.relationships : [];
    for (const rel of rels) {
      const r = rel as Record<string, unknown>;
      if (r.type === 'cover_art') {
        const rAttrs = (r.attributes ?? {}) as Record<string, unknown>;
        if (typeof rAttrs.fileName === 'string' && rAttrs.fileName.trim()) {
          coverFileName = rAttrs.fileName.trim();
          break;
        }
      }
    }

    const coverUrl =
      coverFileName && COVER_FILE_RE.test(coverFileName)
        ? `/api/manga/${id}/cover/${encodeURIComponent(coverFileName)}`
        : null;

    return {
      id,
      title,
      description,
      coverUrl,
      originalLanguage,
      availableLanguages,
      status,
    };
  }

  private parseChapter(
    raw: Record<string, unknown>,
    mangaId: string,
    cachedCounts: Map<string, number>,
  ): MangaChapterDto | null {
    const id = typeof raw.id === 'string' ? raw.id : '';
    if (!isValidUuid(id)) return null;

    const attrs = (raw.attributes ?? {}) as Record<string, unknown>;
    // Ignore external chapters that have no MangaDex pages
    if (typeof attrs.externalUrl === 'string' && attrs.externalUrl.trim().length > 0) {
      return null;
    }
    const pages = typeof attrs.pages === 'number' ? attrs.pages : 0;
    if (pages <= 0) return null;

    const volume = typeof attrs.volume === 'string' && attrs.volume.trim() ? attrs.volume.trim() : null;
    const chapter = typeof attrs.chapter === 'string' && attrs.chapter.trim() ? attrs.chapter.trim() : null;
    const title = typeof attrs.title === 'string' && attrs.title.trim() ? attrs.title.trim() : null;
    const language = typeof attrs.translatedLanguage === 'string' ? attrs.translatedLanguage : 'en';
    const publishedAt = typeof attrs.publishAt === 'string' ? attrs.publishAt : null;

    let scanlationGroup: string | null = null;
    const rels = Array.isArray(raw.relationships) ? raw.relationships : [];
    for (const rel of rels) {
      const r = rel as Record<string, unknown>;
      if (r.type === 'scanlation_group') {
        const rAttrs = (r.attributes ?? {}) as Record<string, unknown>;
        if (typeof rAttrs.name === 'string' && rAttrs.name.trim()) {
          scanlationGroup = rAttrs.name.trim();
          break;
        }
      }
    }

    const chPart = chapter ? `Cap. ${chapter}` : 'One-shot';
    const titlePart = title ? ` — ${title}` : '';

    return {
      id,
      mangaId,
      volume,
      chapter,
      title,
      language,
      pages,
      scanlationGroup,
      publishedAt,
      displayLabel: `${chPart}${titlePart}`,
      cachedPages: cachedCounts.get(id) ?? 0,
    };
  }
}

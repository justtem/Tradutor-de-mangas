import { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Languages,
  Maximize,
  Menu,
  Minimize,
  Moon,
  RefreshCw,
  Settings,
  X,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import type {
  AppSettingsPublicDto,
  ChapterManifestDto,
  ChapterProgressStatusDto,
  MangaChapterDto,
  MangaSummaryDto,
  PageTranslationDto,
} from '@shared/types';
import { api } from '../api/client';
import { TranslatedPageView } from '../components/TranslatedPageView';

interface ReaderScreenProps {
  manga: MangaSummaryDto;
  chapter: MangaChapterDto;
  allChapters: MangaChapterDto[];
  initialPageIndex: number;
  settings: AppSettingsPublicDto;
  onUpdateDimmer: (dimLevel: number) => void;
  onSelectChapter: (chapter: MangaChapterDto) => void;
  onOpenSettings: () => void;
  onBack: () => void;
}

/**
 * Resolve capítulo anterior e próximo priorizando o mesmo idioma e pulando uploads
 * duplicados com o mesmo número de capítulo (espelho do ReaderScreen.kt do APK).
 */
function resolveAdjacentChapters(
  current: MangaChapterDto,
  chaptersAsc: MangaChapterDto[],
): { prev: MangaChapterDto | null; next: MangaChapterDto | null } {
  if (chaptersAsc.length <= 1) return { prev: null, next: null };

  const sameLang = chaptersAsc.filter((c) => c.language === current.language);
  const pool = sameLang.some((c) => c.id === current.id) ? sameLang : chaptersAsc;
  const idx = pool.findIndex((c) => c.id === current.id);
  if (idx < 0) return { prev: null, next: null };

  let prev: MangaChapterDto | null = null;
  for (let i = idx - 1; i >= 0; i -= 1) {
    const candidate = pool[i]!;
    if (current.chapter && candidate.chapter === current.chapter) continue;
    prev = candidate;
    break;
  }

  let next: MangaChapterDto | null = null;
  for (let i = idx + 1; i < pool.length; i += 1) {
    const candidate = pool[i]!;
    if (current.chapter && candidate.chapter === current.chapter) continue;
    next = candidate;
    break;
  }

  return { prev, next };
}

export function ReaderScreen({
  manga,
  chapter,
  allChapters,
  initialPageIndex,
  settings,
  onUpdateDimmer,
  onSelectChapter,
  onOpenSettings,
  onBack,
}: ReaderScreenProps) {
  const [resolvedChapters, setResolvedChapters] = useState<MangaChapterDto[]>(allChapters);
  const [manifest, setManifest] = useState<ChapterManifestDto | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [currentPage, setCurrentPage] = useState(initialPageIndex);
  const [readingMode, setReadingMode] = useState<'vertical' | 'single'>(settings.readingMode);
  const [showTranslated, setShowTranslated] = useState(true);
  const [showChrome, setShowChrome] = useState(true);
  const [showDimmer, setShowDimmer] = useState(false);
  const [showDrawer, setShowDrawer] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [isFullscreen, setIsFullscreen] = useState(Boolean(document.fullscreenElement));

  const [translations, setTranslations] = useState<Record<number, PageTranslationDto>>({});
  const [retranslateTrigger, setRetranslateTrigger] = useState(0);
  const [pipelineStatus, setPipelineStatus] = useState<ChapterProgressStatusDto>({
    chapterId: chapter.id,
    phaseLabel: 'Carregando capítulo...',
    translatedPages: 0,
    totalPages: chapter.pages,
    totalBubbles: 0,
    apiRequestsUsed: 0,
    isRunning: true,
    providerLabel: null,
    errorMessage: null,
  });
  const [showStatusPill, setShowStatusPill] = useState(true);
  const [nextPrefetchState, setNextPrefetchState] = useState<'idle' | 'running' | 'ready'>('idle');
  const nextPrefetchTriggeredRef = useRef(false);

  const stageRef = useRef<HTMLDivElement | null>(null);
  const itemRefs = useRef<Map<number, HTMLDivElement>>(new Map());

  // Keep resolvedChapters updated when prop changes, and auto-fetch full list if entered from "Continuar lendo"
  useEffect(() => {
    setResolvedChapters(allChapters);
  }, [allChapters]);

  useEffect(() => {
    if (resolvedChapters.length > 1) return;
    let active = true;
    void api
      .getChapters(manga.id, 'both')
      .then((res) => {
        if (active && res.chapters.length > 0) {
          setResolvedChapters(res.chapters);
        }
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [manga.id, resolvedChapters.length]);

  const { prev: prevChapter, next: nextChapter } = useMemo(
    () => resolveAdjacentChapters(chapter, resolvedChapters),
    [chapter, resolvedChapters],
  );

  const totalPages = manifest?.pageCount ?? 0;

  useEffect(() => {
    const onFs = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener('fullscreenchange', onFs);
    return () => document.removeEventListener('fullscreenchange', onFs);
  }, []);

  // 1. Fetch chapter manifest
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);
    setManifest(null);
    setTranslations({});
    setRetranslateTrigger(0);
    setNextPrefetchState('idle');
    nextPrefetchTriggeredRef.current = false;

    void api
      .getChapterManifest(chapter.id)
      .then((data) => {
        if (!active) return;
        setManifest(data);
        const startPage =
          data.pageCount > 0 ? Math.min(initialPageIndex, data.pageCount - 1) : 0;
        setCurrentPage(startPage);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Erro ao abrir capítulo.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [chapter.id, initialPageIndex, settings.dataSaver]);

  // 2. Connect to full-chapter batch translation pipeline via SSE (exact mirror of Android ChapterPipeline.kt!)
  useEffect(() => {
    if (!manifest) return;
    const force = retranslateTrigger > 0;
    if (force) {
      setTranslations({});
    }
    setShowStatusPill(true);

    const streamUrl = api.chapterStreamUrl(chapter.id, {
      mangaId: manga.id,
      mangaTitle: manga.title,
      lang: chapter.language,
      force,
    });
    const source = new EventSource(streamUrl);

    const onPage = (ev: MessageEvent) => {
      try {
        const pageTr = JSON.parse(ev.data) as PageTranslationDto;
        setTranslations((prev) => ({ ...prev, [pageTr.pageIndex]: pageTr }));
      } catch {
        // ignore
      }
    };

    const onStatus = (ev: MessageEvent) => {
      try {
        const status = JSON.parse(ev.data) as ChapterProgressStatusDto;
        setPipelineStatus(status);
        if (!status.isRunning) {
          source.close();
        }
      } catch {
        // ignore
      }
    };

    source.addEventListener('page', onPage);
    source.addEventListener('status', onStatus);

    return () => {
      source.removeEventListener('page', onPage);
      source.removeEventListener('status', onStatus);
      source.close();
    };
  }, [manifest, chapter.id, chapter.language, manga.id, manga.title, retranslateTrigger]);

  // 3. Auto-hide "Pronto!" pill after 4.5s (exact mirror of Android ReaderScreen.kt)
  useEffect(() => {
    if (pipelineStatus.isRunning || pipelineStatus.errorMessage) {
      setShowStatusPill(true);
      return;
    }
    setShowStatusPill(true);
    const timer = window.setTimeout(() => setShowStatusPill(false), 4500);
    return () => window.clearTimeout(timer);
  }, [pipelineStatus.isRunning, pipelineStatus.errorMessage, pipelineStatus.phaseLabel]);

  // 4. Silent 50% Next-Chapter Prefetch (exact mirror of Android ReaderScreen.kt!)
  useEffect(() => {
    if (!nextChapter || totalPages <= 0) return;
    if (!settings.prefetchNextChapter || nextPrefetchTriggeredRef.current) return;
    if (pipelineStatus.isRunning || pipelineStatus.errorMessage) return;

    const progress = (currentPage + 1) / totalPages;
    if (progress < 0.5) return;

    nextPrefetchTriggeredRef.current = true;
    setNextPrefetchState('running');

    let cancelled = false;
    void api
      .prefetchChapter(nextChapter.id, {
        mangaId: manga.id,
        mangaTitle: manga.title,
        chapterLanguage: nextChapter.language,
      })
      .then((res) => {
        if (cancelled) return;
        if (res.state === 'disabled') {
          setNextPrefetchState('idle');
          return;
        }
        const poll = window.setInterval(() => {
          void api
            .getPrefetchStatus(nextChapter.id)
            .then((st) => {
              if (cancelled) {
                window.clearInterval(poll);
                return;
              }
              setNextPrefetchState(st.state);
              if (st.state !== 'running') {
                window.clearInterval(poll);
              }
            })
            .catch(() => window.clearInterval(poll));
        }, 3000);
      })
      .catch(() => {
        if (!cancelled) setNextPrefetchState('idle');
      });

    return () => {
      cancelled = true;
    };
  }, [
    nextChapter,
    totalPages,
    currentPage,
    settings.prefetchNextChapter,
    pipelineStatus.isRunning,
    pipelineStatus.errorMessage,
    manga.id,
    manga.title,
  ]);

  // 5. Save reading history ("Continuar lendo")
  useEffect(() => {
    if (totalPages <= 0) return;
    const timer = window.setTimeout(() => {
      void api
        .saveHistory({
          mangaId: manga.id,
          title: manga.title,
          coverUrl: manga.coverUrl,
          lastChapterId: chapter.id,
          lastChapterLabel: chapter.displayLabel,
          lastPageIndex: currentPage,
          totalPages,
        })
        .catch(() => undefined);
    }, 500);
    return () => window.clearTimeout(timer);
  }, [manga, chapter, currentPage, totalPages]);

  // 6. Observe visible page in vertical mode
  useEffect(() => {
    if (loading || readingMode !== 'vertical' || totalPages <= 0) return;
    const root = stageRef.current;
    if (!root) return;
    const observer = new IntersectionObserver(
      (entries) => {
        let bestIdx: number | null = null;
        let bestRatio = 0;
        for (const entry of entries) {
          if (entry.isIntersecting && entry.intersectionRatio > bestRatio) {
            const raw = (entry.target as HTMLElement).dataset.pageIndex;
            if (raw !== undefined) {
              bestRatio = entry.intersectionRatio;
              bestIdx = Number(raw);
            }
          }
        }
        if (bestIdx !== null) setCurrentPage(bestIdx);
      },
      { root, threshold: [0.25, 0.5, 0.75] },
    );
    for (const el of itemRefs.current.values()) observer.observe(el);
    return () => observer.disconnect();
  }, [loading, readingMode, totalPages, chapter.id]);

  // 7. Keyboard shortcuts
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.target instanceof HTMLInputElement) return;
      if (e.key === 'ArrowRight' || e.key === 'd' || e.key === 'D') {
        if (readingMode === 'single' && currentPage < totalPages - 1) {
          setCurrentPage((p) => p + 1);
        }
      } else if (e.key === 'ArrowLeft' || e.key === 'a' || e.key === 'A') {
        if (readingMode === 'single' && currentPage > 0) {
          setCurrentPage((p) => p - 1);
        }
      } else if (e.key === '[') {
        if (prevChapter) onSelectChapter(prevChapter);
      } else if (e.key === ']') {
        if (nextChapter) onSelectChapter(nextChapter);
      } else if (e.key === 't' || e.key === 'T') {
        setShowTranslated((p) => !p);
      } else if (e.key === 'h' || e.key === 'H') {
        setShowChrome((p) => !p);
      } else if (e.key === 'f' || e.key === 'F') {
        if (document.fullscreenElement) void document.exitFullscreen();
        else void document.documentElement.requestFullscreen().catch(() => undefined);
      } else if (e.key === '+' || e.key === '=') {
        setZoom((z) => Math.min(2.5, Number((z + 0.15).toFixed(2))));
      } else if (e.key === '-') {
        setZoom((z) => Math.max(0.5, Number((z - 0.15).toFixed(2))));
      } else if (e.key === '0') {
        setZoom(1);
      } else if (e.key === 'Escape') {
        if (showDrawer) setShowDrawer(false);
        else if (showDimmer) setShowDimmer(false);
        else onBack();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [readingMode, currentPage, totalPages, prevChapter, nextChapter, onSelectChapter, showDrawer, showDimmer, onBack]);

  const widthPx = Math.round(860 * zoom);
  const translatedCount = Object.keys(translations).length;

  return (
    <div className="reader-root">
      <header className={`reader-topbar ${showChrome ? '' : 'hidden'}`}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, minWidth: 0, flex: 1 }}>
          <button type="button" className="btn-icon" aria-label="Voltar" onClick={onBack}>
            <ArrowLeft size={18} />
          </button>
          <div style={{ minWidth: 0 }}>
            <div
              style={{
                fontSize: 11,
                color: 'var(--accent-bright)',
                fontWeight: 700,
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                whiteSpace: 'nowrap',
              }}
            >
              {manga.title}
            </div>
            <div
              style={{
                fontSize: 14,
                fontWeight: 700,
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                whiteSpace: 'nowrap',
              }}
            >
              {chapter.displayLabel}{' '}
              {totalPages > 0 ? `· Pág. ${currentPage + 1}/${totalPages} (${translatedCount} PT)` : ''}
            </div>
          </div>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
          <button
            type="button"
            className={`btn ${showTranslated ? 'btn-primary' : 'btn-secondary'}`}
            title="Alternar Traduzido / Original (T)"
            onClick={() => setShowTranslated((p) => !p)}
          >
            <Languages size={15} />
            <span>{showTranslated ? 'PT-BR' : 'ORG'}</span>
          </button>

          <button
            type="button"
            className="btn btn-secondary"
            disabled={pipelineStatus.isRunning}
            title="Retraduzir o capítulo inteiro do zero"
            onClick={() => setRetranslateTrigger((n) => n + 1)}
          >
            <RefreshCw size={14} />
            <span>Retraduzir</span>
          </button>

          <button
            type="button"
            className="btn btn-secondary"
            onClick={() => setReadingMode((m) => (m === 'vertical' ? 'single' : 'vertical'))}
          >
            {readingMode === 'vertical' ? 'Contínuo' : 'Única'}
          </button>

          <button
            type="button"
            className="btn-icon"
            aria-label="Zoom -"
            onClick={() => setZoom((z) => Math.max(0.5, Number((z - 0.15).toFixed(2))))}
          >
            <ZoomOut size={16} />
          </button>
          <button
            type="button"
            className="btn-icon"
            aria-label="Zoom +"
            onClick={() => setZoom((z) => Math.min(2.5, Number((z + 0.15).toFixed(2))))}
          >
            <ZoomIn size={16} />
          </button>

          <button
            type="button"
            className={`btn-icon ${showDimmer || settings.dimLevel > 0 ? 'active' : ''}`}
            aria-label="Dimmer noturno"
            onClick={() => setShowDimmer((p) => !p)}
          >
            <Moon size={16} />
          </button>

          <button
            type="button"
            className="btn-icon"
            aria-label="Tela cheia"
            onClick={() => {
              if (document.fullscreenElement) void document.exitFullscreen();
              else void document.documentElement.requestFullscreen().catch(() => undefined);
            }}
          >
            {isFullscreen ? <Minimize size={16} /> : <Maximize size={16} />}
          </button>

          <button
            type="button"
            className="btn-icon"
            aria-label="Configurações"
            onClick={onOpenSettings}
          >
            <Settings size={16} />
          </button>
        </div>
      </header>

      {/* Live pipeline progress pill (auto-hides 4.5s after completion, just like Android APK) */}
      {(showStatusPill || pipelineStatus.errorMessage) && (
        <div
          style={{
            position: 'fixed',
            top: showChrome ? 64 : 14,
            left: '50%',
            transform: 'translateX(-50%)',
            zIndex: 44,
            background: pipelineStatus.errorMessage
              ? 'rgba(127, 29, 29, 0.94)'
              : 'rgba(23, 23, 30, 0.94)',
            border: `1px solid ${
              pipelineStatus.errorMessage
                ? 'var(--danger)'
                : pipelineStatus.isRunning
                  ? 'var(--accent-bright)'
                  : 'var(--success)'
            }`,
            borderRadius: 999,
            padding: '6px 14px',
            fontSize: 12,
            fontWeight: 600,
            color: '#fff',
            maxWidth: '92vw',
            whiteSpace: 'nowrap',
            overflow: 'hidden',
            textOverflow: 'ellipsis',
            display: 'flex',
            alignItems: 'center',
            gap: 8,
            transition: 'top 0.2s ease',
          }}
        >
          <span>{pipelineStatus.errorMessage || pipelineStatus.phaseLabel}</span>
          {pipelineStatus.errorMessage && (
            <button
              type="button"
              style={{
                background: 'rgba(255,255,255,0.16)',
                borderRadius: 999,
                padding: '2px 8px',
                fontSize: 11,
                fontWeight: 700,
              }}
              onClick={() => setRetranslateTrigger((n) => n + 1)}
            >
              Tentar de novo
            </button>
          )}
        </div>
      )}

      {/* Subtle 50% Next-Chapter Prefetch Badge */}
      {nextPrefetchState !== 'idle' && (
        <div
          style={{
            position: 'fixed',
            bottom: showChrome ? 72 : 16,
            right: 16,
            zIndex: 42,
            background: 'rgba(23, 23, 30, 0.92)',
            border: `1px solid ${
              nextPrefetchState === 'ready' ? 'var(--success)' : 'var(--accent-bright)'
            }`,
            borderRadius: 999,
            padding: '5px 12px',
            fontSize: 11,
            fontWeight: 700,
            color: nextPrefetchState === 'ready' ? '#86efac' : '#ffb09c',
            display: 'inline-flex',
            alignItems: 'center',
            gap: 6,
            pointerEvents: 'none',
          }}
        >
          {nextPrefetchState === 'ready' && <CheckCircle2 size={13} />}
          <span>
            {nextPrefetchState === 'ready'
              ? 'Próx. cap. pronto em cache'
              : 'Pré-traduzindo próx. cap...'}
          </span>
        </div>
      )}

      {showChrome && showDimmer && (
        <div className="dimmer-popover">
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 13 }}>
            <strong>Escurecimento noturno</strong>
            <span style={{ color: 'var(--accent-bright)', fontWeight: 700 }}>
              {Math.round(settings.dimLevel * 100)}%
            </span>
          </div>
          <input
            type="range"
            min={0}
            max={75}
            value={Math.round(settings.dimLevel * 100)}
            onChange={(e) => onUpdateDimmer(Number(e.target.value) / 100)}
            style={{ accentColor: 'var(--accent-bright)' }}
          />
        </div>
      )}

      <div
        ref={stageRef}
        className="reader-stage"
        onClick={(e) => {
          if (readingMode === 'single') {
            const rect = e.currentTarget.getBoundingClientRect();
            const relX = (e.clientX - rect.left) / Math.max(1, rect.width);
            if (relX < 0.25 && currentPage > 0) {
              setCurrentPage((p) => p - 1);
              return;
            }
            if (relX > 0.75 && currentPage < totalPages - 1) {
              setCurrentPage((p) => p + 1);
              return;
            }
          }
          setShowChrome((p) => !p);
          setShowDimmer(false);
        }}
      >
        {loading ? (
          <div className="center-box" style={{ height: '100%', justifyContent: 'center' }}>
            <div className="spinner" />
            <span>Carregando páginas do MangaDex...</span>
          </div>
        ) : error ? (
          <div className="center-box" style={{ height: '100%', justifyContent: 'center' }}>
            <span style={{ color: '#fca5a5' }}>{error}</span>
          </div>
        ) : readingMode === 'vertical' ? (
          <div className="reader-vertical-list">
            {Array.from({ length: totalPages }, (_, idx) => (
              <TranslatedPageView
                key={`${chapter.id}_${idx}`}
                imageSrc={api.pageUrl(chapter.id, idx)}
                pageIndex={idx}
                widthPx={widthPx}
                zoom={zoom}
                translation={translations[idx]}
                showTranslated={showTranslated}
                isTranslating={pipelineStatus.isRunning && !translations[idx] && idx === currentPage}
                lazy={true}
                registerRef={(el) => {
                  if (el) itemRefs.current.set(idx, el);
                  else itemRefs.current.delete(idx);
                }}
              />
            ))}
          </div>
        ) : (
          <div className="reader-vertical-list" style={{ justifyContent: 'center', minHeight: '100%' }}>
            {totalPages > 0 && (
              <TranslatedPageView
                key={`${chapter.id}_${currentPage}`}
                imageSrc={api.pageUrl(chapter.id, currentPage)}
                pageIndex={currentPage}
                widthPx={widthPx}
                zoom={zoom}
                translation={translations[currentPage]}
                showTranslated={showTranslated}
                isTranslating={pipelineStatus.isRunning && !translations[currentPage]}
                lazy={false}
                registerRef={(el) => {
                  if (el) itemRefs.current.set(currentPage, el);
                  else itemRefs.current.delete(currentPage);
                }}
              />
            )}
          </div>
        )}
      </div>

      {settings.dimLevel > 0 && (
        <div className="reader-dimmer" style={{ opacity: settings.dimLevel }} />
      )}

      <div className={`floating-bar-wrap ${showChrome ? '' : 'hidden'}`}>
        <div className="floating-pill">
          <button
            type="button"
            className="floating-pill-btn"
            disabled={!prevChapter}
            title="Capítulo anterior ([)"
            onClick={() => prevChapter && onSelectChapter(prevChapter)}
          >
            <ChevronLeft size={20} />
          </button>
          <span className="floating-pill-divider" />
          <button
            type="button"
            className="floating-pill-btn"
            title="Lista de capítulos"
            onClick={() => setShowDrawer(true)}
          >
            <Menu size={18} />
          </button>
          <span className="floating-pill-divider" />
          <button
            type="button"
            className="floating-pill-btn"
            disabled={!nextChapter}
            title={
              nextPrefetchState === 'ready'
                ? 'Próximo capítulo (já traduzido em cache!) (])'
                : 'Próximo capítulo (])'
            }
            onClick={() => nextChapter && onSelectChapter(nextChapter)}
          >
            <ChevronRight
              size={20}
              color={nextPrefetchState === 'ready' ? '#22c55e' : undefined}
            />
          </button>
        </div>
      </div>

      {showDrawer && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            zIndex: 50,
            background: 'rgba(0,0,0,0.72)',
            display: 'flex',
            justifyContent: 'flex-end',
          }}
          onClick={() => setShowDrawer(false)}
        >
          <aside
            style={{
              width: 350,
              maxWidth: '92vw',
              height: '100%',
              background: 'var(--bg-base)',
              borderLeft: '1px solid var(--border-strong)',
              display: 'flex',
              flexDirection: 'column',
            }}
            onClick={(e) => e.stopPropagation()}
          >
            <div
              style={{
                padding: 14,
                borderBottom: '1px solid var(--border-subtle)',
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
              }}
            >
              <strong>Capítulos ({resolvedChapters.length})</strong>
              <button type="button" className="btn-icon" onClick={() => setShowDrawer(false)}>
                <X size={16} />
              </button>
            </div>
            <div
              style={{
                flex: 1,
                overflowY: 'auto',
                padding: 10,
                display: 'flex',
                flexDirection: 'column',
                gap: 6,
              }}
            >
              {resolvedChapters.map((c) => (
                <button
                  key={c.id}
                  type="button"
                  className="chapter-row"
                  style={
                    c.id === chapter.id
                      ? { background: 'var(--accent-primary)', borderColor: 'var(--accent-bright)' }
                      : undefined
                  }
                  onClick={() => {
                    setShowDrawer(false);
                    if (c.id !== chapter.id) onSelectChapter(c);
                  }}
                >
                  <span style={{ fontSize: 13, fontWeight: 600 }}>{c.displayLabel}</span>
                </button>
              ))}
            </div>
          </aside>
        </div>
      )}
    </div>
  );
}

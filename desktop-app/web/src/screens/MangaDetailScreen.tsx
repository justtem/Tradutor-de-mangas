import { useEffect, useMemo, useState } from 'react';
import { ArrowDownUp, ArrowLeft, Settings } from 'lucide-react';
import type { MangaChapterDto, MangaSummaryDto } from '@shared/types';
import { api } from '../api/client';

interface MangaDetailScreenProps {
  manga: MangaSummaryDto;
  onBack: () => void;
  onOpenSettings: () => void;
  onOpenChapter: (chapter: MangaChapterDto, allChaptersAsc: MangaChapterDto[]) => void;
}

export function MangaDetailScreen({
  manga,
  onBack,
  onOpenSettings,
  onOpenChapter,
}: MangaDetailScreenProps) {
  const [lang, setLang] = useState<'both' | 'en' | 'ja' | 'pt-br'>('both');
  const [ascending, setAscending] = useState(true);
  const [chapters, setChapters] = useState<MangaChapterDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);
    void api
      .getChapters(manga.id, lang)
      .then((res) => {
        if (active) setChapters(res.chapters);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Erro ao carregar capítulos.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [manga.id, lang]);

  const displayed = useMemo(
    () => (ascending ? chapters : [...chapters].reverse()),
    [chapters, ascending],
  );

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <button type="button" className="btn-icon" aria-label="Voltar" onClick={onBack}>
            <ArrowLeft size={18} />
          </button>
          <div>
            <div className="brand-title">{manga.title}</div>
            <div className="brand-subtitle">{chapters.length} capítulos disponíveis</div>
          </div>
        </div>
        <button type="button" className="btn-icon" aria-label="Configurações" onClick={onOpenSettings}>
          <Settings size={17} />
        </button>
      </header>

      <main className="page-container">
        <section className="manga-hero">
          <div className="manga-hero-cover">
            {manga.coverUrl && <img src={manga.coverUrl} alt={manga.title} />}
          </div>
          <div style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column', gap: 10 }}>
            <h1 style={{ margin: 0, fontSize: 24 }}>{manga.title}</h1>
            <div className="chip-row">
              <span className="badge badge-accent">{manga.originalLanguage.toUpperCase()}</span>
              {manga.status && <span className="badge">{manga.status}</span>}
            </div>
            {manga.description && (
              <p
                style={{
                  margin: 0,
                  fontSize: 13,
                  color: 'var(--text-secondary)',
                  lineHeight: 1.5,
                  display: '-webkit-box',
                  WebkitLineClamp: 5,
                  WebkitBoxOrient: 'vertical',
                  overflow: 'hidden',
                }}
              >
                {manga.description}
              </p>
            )}
          </div>
        </section>

        {error && <div className="banner-error">{error}</div>}

        <section>
          <div className="section-header" style={{ flexWrap: 'wrap', gap: 10 }}>
            <div className="chip-row">
              <button
                type="button"
                className={`chip ${lang === 'both' ? 'active' : ''}`}
                onClick={() => setLang('both')}
              >
                EN + JA
              </button>
              <button
                type="button"
                className={`chip ${lang === 'en' ? 'active' : ''}`}
                onClick={() => setLang('en')}
              >
                Inglês
              </button>
              <button
                type="button"
                className={`chip ${lang === 'ja' ? 'active' : ''}`}
                onClick={() => setLang('ja')}
              >
                Japonês
              </button>
              <button
                type="button"
                className={`chip ${lang === 'pt-br' ? 'active' : ''}`}
                onClick={() => setLang('pt-br')}
              >
                PT-BR
              </button>
            </div>

            <button
              type="button"
              className="btn btn-secondary"
              onClick={() => setAscending((p) => !p)}
            >
              <ArrowDownUp size={15} />
              <span>{ascending ? 'Cap. 1 primeiro ↑' : 'Mais recentes ↓'}</span>
            </button>
          </div>

          {loading ? (
            <div className="center-box">
              <div className="spinner" />
              <span>Carregando capítulos...</span>
            </div>
          ) : displayed.length === 0 ? (
            <div className="center-box">
              <span>Nenhum capítulo hospedado no MangaDex neste idioma.</span>
            </div>
          ) : (
            <div className="chapter-list">
              {displayed.map((ch) => (
                <button
                  key={ch.id}
                  type="button"
                  className="chapter-row"
                  onClick={() => onOpenChapter(ch, chapters)}
                >
                  <div style={{ minWidth: 0 }}>
                    <div style={{ fontSize: 14, fontWeight: 700 }}>{ch.displayLabel}</div>
                    <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 4, display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                      <span className="badge">{ch.language.toUpperCase()}</span>
                      <span>{ch.pages} págs.</span>
                      {ch.scanlationGroup && <span>· {ch.scanlationGroup}</span>}
                    </div>
                  </div>
                  {ch.cachedPages > 0 && (
                    <span className="badge badge-success">
                      {ch.cachedPages}/{ch.pages} traduzidas
                    </span>
                  )}
                </button>
              ))}
            </div>
          )}
        </section>
      </main>
    </div>
  );
}

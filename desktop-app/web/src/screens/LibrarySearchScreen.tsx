import { useEffect, useState, type FormEvent } from 'react';
import { AlertTriangle, BookOpen, Search, Settings, X } from 'lucide-react';
import type {
  AppSettingsPublicDto,
  MangaSummaryDto,
  ReadingHistoryDto,
} from '@shared/types';
import { api } from '../api/client';

interface LibrarySearchScreenProps {
  settings: AppSettingsPublicDto;
  history: ReadingHistoryDto[];
  onSelectManga: (manga: MangaSummaryDto) => void;
  onResumeHistory: (item: ReadingHistoryDto) => void;
  onOpenSettings: () => void;
}

export function LibrarySearchScreen({
  settings,
  history,
  onSelectManga,
  onResumeHistory,
  onOpenSettings,
}: LibrarySearchScreenProps) {
  const [query, setQuery] = useState('');
  const [lang, setLang] = useState<'both' | 'en' | 'ja'>('both');
  const [sort, setSort] = useState<'latest' | 'popular'>('latest');
  const [results, setResults] = useState<MangaSummaryDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const hasAnyKey = Object.values(settings.providers).some((p) => p.enabled && p.hasApiKey);

  const runSearch = async (searchText: string, l = lang, s = sort) => {
    setLoading(true);
    setError(null);
    try {
      const res = await api.searchManga(searchText, l, s);
      setResults(res.results);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Erro ao consultar MangaDex.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void runSearch(query, lang, sort);
  }, [lang, sort]);

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    void runSearch(query, lang, sort);
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <img className="brand-icon" src="/icon.svg" alt="Manga Live" />
          <div>
            <div className="brand-title">Manga Live</div>
            <div className="brand-subtitle">MangaDex + Tradução ao vivo em PT-BR</div>
          </div>
        </div>

        <form className="topbar-search" onSubmit={handleSubmit}>
          <Search size={16} className="topbar-search-icon" />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Buscar mangá no MangaDex (Enter)..."
            aria-label="Buscar mangá no MangaDex"
          />
          {query && (
            <button
              type="button"
              className="topbar-search-clear"
              aria-label="Limpar busca"
              onClick={() => {
                setQuery('');
                void runSearch('', lang, sort);
              }}
            >
              <X size={15} />
            </button>
          )}
        </form>

        <div className="topbar-actions">
          <button
            type="button"
            className="btn-icon"
            title="Configurações e API Keys"
            aria-label="Configurações"
            onClick={onOpenSettings}
          >
            <Settings size={17} />
          </button>
        </div>
      </header>

      <main className="page-container">
        {!hasAnyKey && (
          <div className="banner-warn">
            <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
              <AlertTriangle size={18} />
              <span>
                Nenhuma API Key ativa configurada ainda. Adicione uma chave (Gemini, Groq ou
                OpenRouter) nas Configurações para traduzir balões ao vivo.
              </span>
            </div>
            <button type="button" className="btn btn-primary" onClick={onOpenSettings}>
              Configurar chaves
            </button>
          </div>
        )}

        {error && <div className="banner-error">{error}</div>}

        {history.length > 0 && !query.trim() && (
          <section>
            <div className="section-header">
              <h2 className="section-title">Continuar lendo</h2>
              <span className="section-meta">{history.length} recentes</span>
            </div>
            <div className="history-strip">
              {history.map((item) => (
                <button
                  key={item.mangaId}
                  type="button"
                  className="history-card"
                  onClick={() => onResumeHistory(item)}
                >
                  <div className="history-cover">
                    {item.coverUrl ? (
                      <img src={item.coverUrl} alt={item.title} loading="lazy" />
                    ) : (
                      <div className="center-box" style={{ padding: 8 }}>
                        <BookOpen size={20} />
                      </div>
                    )}
                  </div>
                  <div style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column', justifyContent: 'space-between' }}>
                    <div>
                      <div style={{ fontSize: 13, fontWeight: 700, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                        {item.title}
                      </div>
                      <div style={{ fontSize: 12, color: 'var(--accent-bright)', marginTop: 3 }}>
                        {item.lastChapterLabel}
                      </div>
                    </div>
                    <div style={{ fontSize: 11, color: 'var(--text-secondary)' }}>
                      Pág. {item.lastPageIndex + 1}
                      {item.totalPages > 0 ? ` / ${item.totalPages}` : ''}
                    </div>
                  </div>
                </button>
              ))}
            </div>
          </section>
        )}

        <section>
          <div className="section-header" style={{ flexWrap: 'wrap', gap: 10 }}>
            <h2 className="section-title">
              {query.trim() ? `Resultados para "${query.trim()}"` : 'Catálogo MangaDex'}
            </h2>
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
                className={`chip ${sort === 'latest' ? 'active' : ''}`}
                onClick={() => setSort('latest')}
              >
                Recentes
              </button>
              <button
                type="button"
                className={`chip ${sort === 'popular' ? 'active' : ''}`}
                onClick={() => setSort('popular')}
              >
                Populares
              </button>
            </div>
          </div>

          {loading ? (
            <div className="center-box">
              <div className="spinner" />
              <span>Consultando MangaDex...</span>
            </div>
          ) : results.length === 0 ? (
            <div className="center-box">
              <span>Nenhum mangá encontrado com esses filtros.</span>
            </div>
          ) : (
            <div className="manga-grid">
              {results.map((manga) => (
                <button
                  key={manga.id}
                  type="button"
                  className="manga-card"
                  onClick={() => onSelectManga(manga)}
                >
                  <div className="manga-cover-wrap">
                    {manga.coverUrl ? (
                      <img src={manga.coverUrl} alt={manga.title} loading="lazy" />
                    ) : (
                      <div className="center-box">
                        <BookOpen size={28} />
                      </div>
                    )}
                  </div>
                  <div className="manga-card-body">
                    <div className="manga-card-title">{manga.title}</div>
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                      <span className="badge">{manga.originalLanguage.toUpperCase()}</span>
                      {manga.status && <span className="badge">{manga.status}</span>}
                    </div>
                  </div>
                </button>
              ))}
            </div>
          )}
        </section>
      </main>
    </div>
  );
}

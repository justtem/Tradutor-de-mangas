import { useEffect, useState } from 'react';
import {
  ArrowLeft,
  CheckCircle2,
  HardDrive,
  KeyRound,
  Save,
  ShieldCheck,
  Trash2,
  Wifi,
} from 'lucide-react';
import {
  PROVIDER_CATALOG,
  type AppSettingsPublicDto,
  type AppSettingsUpdateDto,
  type CacheStatsDto,
  type ProviderType,
} from '@shared/types';
import { api } from '../api/client';

interface SettingsScreenProps {
  settings: AppSettingsPublicDto;
  onSaved: (updated: AppSettingsPublicDto) => void;
  onBack: () => void;
}

const PROVIDERS: ProviderType[] = ['gemini', 'groq', 'openrouter', 'custom_openai'];

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function SettingsScreen({ settings, onSaved, onBack }: SettingsScreenProps) {
  const [draft, setDraft] = useState<AppSettingsPublicDto>(settings);
  const [keyEdits, setKeyEdits] = useState<Partial<Record<ProviderType, string>>>({});
  const [testing, setTesting] = useState<Partial<Record<ProviderType, boolean>>>({});
  const [testResults, setTestResults] = useState<
    Partial<Record<ProviderType, { ok: boolean; message: string }>>
  >({});
  const [saving, setSaving] = useState(false);
  const [saveMessage, setSaveMessage] = useState<string | null>(null);
  const [stats, setStats] = useState<CacheStatsDto | null>(null);

  useEffect(() => {
    void api.getCacheStats().then(setStats).catch(() => undefined);
  }, []);

  const handleSave = async () => {
    setSaving(true);
    setSaveMessage(null);
    try {
      const payload: AppSettingsUpdateDto = {
        primaryProviderType: draft.primaryProviderType,
        providers: {
          gemini: {
            type: 'gemini',
            enabled: draft.providers.gemini.enabled,
            model: draft.providers.gemini.model,
            customBaseUrl: draft.providers.gemini.customBaseUrl,
            ...(keyEdits.gemini !== undefined ? { apiKey: keyEdits.gemini } : {}),
          },
          groq: {
            type: 'groq',
            enabled: draft.providers.groq.enabled,
            model: draft.providers.groq.model,
            customBaseUrl: draft.providers.groq.customBaseUrl,
            ...(keyEdits.groq !== undefined ? { apiKey: keyEdits.groq } : {}),
          },
          openrouter: {
            type: 'openrouter',
            enabled: draft.providers.openrouter.enabled,
            model: draft.providers.openrouter.model,
            customBaseUrl: draft.providers.openrouter.customBaseUrl,
            ...(keyEdits.openrouter !== undefined ? { apiKey: keyEdits.openrouter } : {}),
          },
          custom_openai: {
            type: 'custom_openai',
            enabled: draft.providers.custom_openai.enabled,
            model: draft.providers.custom_openai.model,
            customBaseUrl: draft.providers.custom_openai.customBaseUrl,
            ...(keyEdits.custom_openai !== undefined ? { apiKey: keyEdits.custom_openai } : {}),
          },
        },
        batchSizePages: draft.batchSizePages,
        useGlossary: draft.useGlossary,
        prefetchNextChapter: draft.prefetchNextChapter,
        dataSaver: draft.dataSaver,
        readingMode: draft.readingMode,
        dimLevel: draft.dimLevel,
        defaultLanguagesFilter: draft.defaultLanguagesFilter,
      };
      const updated = await api.saveSettings(payload);
      setDraft(updated);
      setKeyEdits({});
      onSaved(updated);
      setSaveMessage('Configurações e chaves salvas com criptografia local (Windows DPAPI + AES-256-GCM).');
    } catch (err) {
      setSaveMessage(err instanceof Error ? err.message : 'Erro ao salvar.');
    } finally {
      setSaving(false);
    }
  };

  const handleTest = async (type: ProviderType) => {
    setTesting((p) => ({ ...p, [type]: true }));
    setTestResults((p) => ({ ...p, [type]: undefined }));
    try {
      const slot = draft.providers[type];
      const res = await api.testProvider({
        type,
        apiKey: keyEdits[type]?.trim() || undefined,
        model: slot.model,
        customBaseUrl: slot.customBaseUrl,
      });
      setTestResults((p) => ({ ...p, [type]: res }));
    } catch (err) {
      setTestResults((p) => ({
        ...p,
        [type]: { ok: false, message: err instanceof Error ? err.message : 'Falha no teste.' },
      }));
    } finally {
      setTesting((p) => ({ ...p, [type]: false }));
    }
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <button type="button" className="btn-icon" aria-label="Voltar" onClick={onBack}>
            <ArrowLeft size={18} />
          </button>
          <div>
            <div className="brand-title">Configurações — Manga Live</div>
            <div className="brand-subtitle">Provedores de IA, teste de chaves e cache local</div>
          </div>
        </div>
        <button type="button" className="btn btn-primary" disabled={saving} onClick={() => void handleSave()}>
          <Save size={15} />
          <span>{saving ? 'Salvando...' : 'Salvar tudo'}</span>
        </button>
      </header>

      <main className="page-container">
        {saveMessage && <div className="banner-ok">{saveMessage}</div>}

        <section className="settings-card">
          <h2>
            <KeyRound size={18} color="#FF6B4A" />
            <span>Ordem Automática das IAs (Fallback)</span>
          </h2>
          <p style={{ margin: 0, fontSize: 13, color: 'var(--text-secondary)' }}>
            Escolha o provedor principal. Qualquer outro provedor ativado com chave preenchida entra
            automaticamente como fallback caso ocorra erro 429 ou pico de demanda.
          </p>
          <div className="chip-row">
            {PROVIDERS.map((type) => (
              <button
                key={type}
                type="button"
                className={`chip ${draft.primaryProviderType === type ? 'active' : ''}`}
                onClick={() => setDraft((d) => ({ ...d, primaryProviderType: type }))}
              >
                {PROVIDER_CATALOG[type].shortName}
              </button>
            ))}
          </div>
        </section>

        <div className="settings-grid">
          {PROVIDERS.map((type) => {
            const meta = PROVIDER_CATALOG[type];
            const slot = draft.providers[type];
            const isPrimary = draft.primaryProviderType === type;
            const testRes = testResults[type];

            return (
              <section key={type} className="settings-card">
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                  <h2 style={{ fontSize: 15 }}>
                    {meta.displayName}
                    {isPrimary && <span className="badge badge-accent">Principal</span>}
                  </h2>
                  <label className="checkbox-row">
                    <input
                      type="checkbox"
                      checked={slot.enabled}
                      onChange={(e) =>
                        setDraft((d) => ({
                          ...d,
                          providers: {
                            ...d.providers,
                            [type]: { ...slot, enabled: e.target.checked },
                          },
                        }))
                      }
                    />
                    <span>Ativo</span>
                  </label>
                </div>

                <div className="field-row">
                  <label htmlFor={`key-${type}`}>
                    <span>API Key ({meta.shortName})</span>
                    {slot.hasApiKey && (
                      <span style={{ color: 'var(--success)', fontSize: 12 }}>
                        Salva ({slot.maskedKey})
                      </span>
                    )}
                  </label>
                  <input
                    id={`key-${type}`}
                    type="password"
                    className="field-input"
                    placeholder={
                      slot.hasApiKey
                        ? 'Deixe em branco para manter a chave salva (ou cole uma nova)'
                        : `Cole sua API Key do ${meta.shortName}`
                    }
                    value={keyEdits[type] ?? ''}
                    onChange={(e) =>
                      setKeyEdits((prev) => ({ ...prev, [type]: e.target.value }))
                    }
                  />
                </div>

                {type === 'custom_openai' && (
                  <div className="field-row">
                    <label htmlFor="custom-url">Endpoint HTTPS (OpenAI-compatible)</label>
                    <input
                      id="custom-url"
                      type="url"
                      className="field-input"
                      placeholder="https://api.exemplo.com/v1/chat/completions"
                      value={slot.customBaseUrl}
                      onChange={(e) =>
                        setDraft((d) => ({
                          ...d,
                          providers: {
                            ...d.providers,
                            [type]: { ...slot, customBaseUrl: e.target.value },
                          },
                        }))
                      }
                    />
                  </div>
                )}

                <div className="field-row">
                  <label htmlFor={`model-${type}`}>Modelo</label>
                  <input
                    id={`model-${type}`}
                    type="text"
                    className="field-input"
                    value={slot.model}
                    onChange={(e) =>
                      setDraft((d) => ({
                        ...d,
                        providers: {
                          ...d.providers,
                          [type]: { ...slot, model: e.target.value },
                        },
                      }))
                    }
                  />
                  {meta.suggestedModels.length > 0 && (
                    <div className="chip-row" style={{ marginTop: 4 }}>
                      {meta.suggestedModels.map((m) => (
                        <button
                          key={m}
                          type="button"
                          className={`chip ${slot.model === m ? 'active' : ''}`}
                          onClick={() =>
                            setDraft((d) => ({
                              ...d,
                              providers: {
                                ...d.providers,
                                [type]: { ...slot, model: m },
                              },
                            }))
                          }
                        >
                          {m}
                        </button>
                      ))}
                    </div>
                  )}
                </div>

                <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                  <button
                    type="button"
                    className="btn btn-secondary"
                    disabled={Boolean(testing[type])}
                    onClick={() => void handleTest(type)}
                  >
                    <Wifi size={14} />
                    <span>{testing[type] ? 'Testando...' : 'Testar conexão'}</span>
                  </button>
                  {slot.hasApiKey && (
                    <button
                      type="button"
                      className="btn btn-danger"
                      onClick={() => setKeyEdits((prev) => ({ ...prev, [type]: '' }))}
                    >
                      Remover chave ao salvar
                    </button>
                  )}
                </div>

                {testRes && (
                  <div className={testRes.ok ? 'banner-ok' : 'banner-error'} style={{ padding: '8px 12px', fontSize: 12 }}>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                      {testRes.ok && <CheckCircle2 size={14} />}
                      {testRes.message}
                    </span>
                  </div>
                )}
              </section>
            );
          })}
        </div>

        <div className="settings-grid">
          <section className="settings-card">
            <h2>
              <ShieldCheck size={18} color="#FF6B4A" />
              <span>Lotes, Pré-tradução e Economia</span>
            </h2>
            <div className="field-row">
              <label>Páginas por requisição (lote)</label>
              <div className="chip-row">
                {[1, 3, 5, 8].map((size) => (
                  <button
                    key={size}
                    type="button"
                    className={`chip ${draft.batchSizePages === size ? 'active' : ''}`}
                    onClick={() => setDraft((d) => ({ ...d, batchSizePages: size }))}
                  >
                    {size} {size === 1 ? 'pág / req' : 'págs / req'}
                  </button>
                ))}
              </div>
            </div>
            <label className="checkbox-row">
              <input
                type="checkbox"
                checked={draft.prefetchNextChapter}
                onChange={(e) =>
                  setDraft((d) => ({ ...d, prefetchNextChapter: e.target.checked }))
                }
              />
              <span>
                Pré-traduzir próximo capítulo (ao passar de 50% do atual, já prepara o próximo em
                segundo plano)
              </span>
            </label>
            <label className="checkbox-row">
              <input
                type="checkbox"
                checked={draft.useGlossary}
                onChange={(e) => setDraft((d) => ({ ...d, useGlossary: e.target.checked }))}
              />
              <span>Mini-glossário automático por mangá (mantém nomes consistentes)</span>
            </label>
            <label className="checkbox-row">
              <input
                type="checkbox"
                checked={draft.dataSaver}
                onChange={(e) => setDraft((d) => ({ ...d, dataSaver: e.target.checked }))}
              />
              <span>MangaDex Data Saver (páginas mais leves e rápidas)</span>
            </label>
          </section>

          <section className="settings-card">
            <h2>
              <HardDrive size={18} color="#FF6B4A" />
              <span>Cache Local</span>
            </h2>
            <p style={{ margin: 0, fontSize: 13, color: 'var(--text-secondary)', lineHeight: 1.6 }}>
              Imagens em cache: <strong>{stats ? formatBytes(stats.imageCacheBytes) : '...'}</strong> ({stats?.imageCachedPages ?? 0} págs.)
              <br />
              Traduções salvas (SQLite): <strong>{stats ? formatBytes(stats.dbBytes) : '...'}</strong> ({stats?.translatedPages ?? 0} págs. / {stats?.translatedChapters ?? 0} caps.)
            </p>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              <button
                type="button"
                className="btn btn-secondary"
                onClick={() => void api.clearCache('images').then((r) => setStats(r.stats))}
              >
                <Trash2 size={14} />
                <span>Limpar imagens</span>
              </button>
              <button
                type="button"
                className="btn btn-danger"
                onClick={() => void api.clearCache('all').then((r) => setStats(r.stats))}
              >
                <Trash2 size={14} />
                <span>Limpar imagens + traduções</span>
              </button>
            </div>
          </section>
        </div>
      </main>
    </div>
  );
}

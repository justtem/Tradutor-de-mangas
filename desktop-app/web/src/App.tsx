import { useCallback, useEffect, useState } from 'react';
import {
  PROVIDER_CATALOG,
  type AppSettingsPublicDto,
  type MangaChapterDto,
  type MangaSummaryDto,
  type ReadingHistoryDto,
} from '@shared/types';
import { api } from './api/client';
import { LibrarySearchScreen } from './screens/LibrarySearchScreen';
import { MangaDetailScreen } from './screens/MangaDetailScreen';
import { ReaderScreen } from './screens/ReaderScreen';
import { SettingsScreen } from './screens/SettingsScreen';

type ViewState =
  | { name: 'library' }
  | { name: 'detail'; manga: MangaSummaryDto }
  | {
      name: 'reader';
      manga: MangaSummaryDto;
      chapter: MangaChapterDto;
      allChapters: MangaChapterDto[];
      initialPageIndex: number;
    }
  | { name: 'settings'; returnTo: ViewState };

const DEFAULT_SETTINGS: AppSettingsPublicDto = {
  primaryProviderType: 'gemini',
  providers: {
    gemini: {
      type: 'gemini',
      enabled: true,
      model: PROVIDER_CATALOG.gemini.defaultModel,
      customBaseUrl: '',
      hasApiKey: false,
      maskedKey: '',
    },
    groq: {
      type: 'groq',
      enabled: true,
      model: PROVIDER_CATALOG.groq.defaultModel,
      customBaseUrl: '',
      hasApiKey: false,
      maskedKey: '',
    },
    openrouter: {
      type: 'openrouter',
      enabled: true,
      model: PROVIDER_CATALOG.openrouter.defaultModel,
      customBaseUrl: '',
      hasApiKey: false,
      maskedKey: '',
    },
    custom_openai: {
      type: 'custom_openai',
      enabled: false,
      model: '',
      customBaseUrl: '',
      hasApiKey: false,
      maskedKey: '',
    },
  },
  batchSizePages: 3,
  useGlossary: true,
  prefetchNextChapter: true,
  dataSaver: false,
  readingMode: 'vertical',
  dimLevel: 0,
  defaultLanguagesFilter: ['en', 'ja'],
};

export function App() {
  const [view, setView] = useState<ViewState>({ name: 'library' });
  const [settings, setSettings] = useState<AppSettingsPublicDto>(DEFAULT_SETTINGS);
  const [history, setHistory] = useState<ReadingHistoryDto[]>([]);

  const refreshHistory = useCallback(() => {
    void api
      .getHistory()
      .then((res) => setHistory(res.history))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    void api.getSettings().then(setSettings).catch(() => undefined);
    refreshHistory();
  }, [refreshHistory]);

  const handleUpdateDimmer = useCallback(
    (dimLevel: number) => {
      setSettings((prev) => ({ ...prev, dimLevel }));
      void api
        .saveSettings({
          primaryProviderType: settings.primaryProviderType,
          providers: {
            gemini: {
              type: 'gemini',
              enabled: settings.providers.gemini.enabled,
              model: settings.providers.gemini.model,
              customBaseUrl: settings.providers.gemini.customBaseUrl,
            },
            groq: {
              type: 'groq',
              enabled: settings.providers.groq.enabled,
              model: settings.providers.groq.model,
              customBaseUrl: settings.providers.groq.customBaseUrl,
            },
            openrouter: {
              type: 'openrouter',
              enabled: settings.providers.openrouter.enabled,
              model: settings.providers.openrouter.model,
              customBaseUrl: settings.providers.openrouter.customBaseUrl,
            },
            custom_openai: {
              type: 'custom_openai',
              enabled: settings.providers.custom_openai.enabled,
              model: settings.providers.custom_openai.model,
              customBaseUrl: settings.providers.custom_openai.customBaseUrl,
            },
          },
          batchSizePages: settings.batchSizePages,
          useGlossary: settings.useGlossary,
          prefetchNextChapter: settings.prefetchNextChapter,
          dataSaver: settings.dataSaver,
          readingMode: settings.readingMode,
          dimLevel,
          defaultLanguagesFilter: settings.defaultLanguagesFilter,
        })
        .catch(() => undefined);
    },
    [settings],
  );

  if (view.name === 'settings') {
    return (
      <SettingsScreen
        settings={settings}
        onSaved={(updated) => setSettings(updated)}
        onBack={() => {
          refreshHistory();
          setView(view.returnTo);
        }}
      />
    );
  }

  if (view.name === 'reader') {
    return (
      <ReaderScreen
        manga={view.manga}
        chapter={view.chapter}
        allChapters={view.allChapters}
        initialPageIndex={view.initialPageIndex}
        settings={settings}
        onUpdateDimmer={handleUpdateDimmer}
        onSelectChapter={(nextChapter) =>
          setView({
            ...view,
            chapter: nextChapter,
            initialPageIndex: 0,
          })
        }
        onOpenSettings={() => setView({ name: 'settings', returnTo: view })}
        onBack={() => {
          refreshHistory();
          setView({ name: 'detail', manga: view.manga });
        }}
      />
    );
  }

  if (view.name === 'detail') {
    return (
      <MangaDetailScreen
        manga={view.manga}
        onBack={() => {
          refreshHistory();
          setView({ name: 'library' });
        }}
        onOpenSettings={() => setView({ name: 'settings', returnTo: view })}
        onOpenChapter={(chapter, allChapters) =>
          setView({
            name: 'reader',
            manga: view.manga,
            chapter,
            allChapters,
            initialPageIndex: 0,
          })
        }
      />
    );
  }

  return (
    <LibrarySearchScreen
      settings={settings}
      history={history}
      onSelectManga={(manga) => setView({ name: 'detail', manga })}
      onResumeHistory={(item) => {
        const manga: MangaSummaryDto = {
          id: item.mangaId,
          title: item.title,
          description: '',
          coverUrl: item.coverUrl,
          originalLanguage: 'ja',
          availableLanguages: ['en', 'ja'],
          status: '',
        };
        const chapter: MangaChapterDto = {
          id: item.lastChapterId,
          mangaId: item.mangaId,
          volume: null,
          chapter: null,
          title: null,
          language: 'en',
          pages: item.totalPages,
          scanlationGroup: null,
          publishedAt: null,
          displayLabel: item.lastChapterLabel,
          cachedPages: 0,
        };
        setView({
          name: 'reader',
          manga,
          chapter,
          allChapters: [chapter],
          initialPageIndex: item.lastPageIndex,
        });
      }}
      onOpenSettings={() => setView({ name: 'settings', returnTo: { name: 'library' } })}
    />
  );
}

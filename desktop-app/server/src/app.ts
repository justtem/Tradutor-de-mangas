import fs from 'node:fs';
import path from 'node:path';
import express, { type Express } from 'express';
import helmet from 'helmet';
import { LocalDatabase } from './db/localDatabase';
import { apiErrorHandler, localOriginAndHostGuard } from './middlewares/securityGuard';
import { createApiRouter } from './routes/apiRouter';
import { SecureKeyStore } from './security/secureKeyStore';
import { ChapterPipeline } from './services/chapterPipeline';
import { MangaDexClient } from './services/mangaDexClient';
import { TranslatorService } from './services/translatorService';

export interface AppContext {
  app: Express;
  db: LocalDatabase;
  keyStore: SecureKeyStore;
  mangaDex: MangaDexClient;
  translator: TranslatorService;
  pipeline: ChapterPipeline;
  close: () => void;
}

function resolveProjectRoot(startDir: string): string {
  let current = startDir;
  for (let i = 0; i < 6; i += 1) {
    if (fs.existsSync(path.join(current, 'package.json'))) {
      return current;
    }
    const parent = path.dirname(current);
    if (parent === current) break;
    current = parent;
  }
  return process.cwd();
}

export function createApp(options?: {
  dataDir?: string;
  webDistDir?: string;
  useDpapi?: boolean;
}): AppContext {
  const resolvedRoot = resolveProjectRoot(__dirname);
  const dataDir = options?.dataDir ?? path.join(resolvedRoot, 'data');
  const webDistDir = options?.webDistDir ?? path.join(resolvedRoot, 'web', 'dist');

  fs.mkdirSync(dataDir, { recursive: true });
  const db = new LocalDatabase(path.join(dataDir, 'manga-live.db'));
  const keyStore = new SecureKeyStore(dataDir, options?.useDpapi);
  const mangaDex = new MangaDexClient(path.join(dataDir, 'cache'));
  const translator = new TranslatorService(db, keyStore);
  const pipeline = new ChapterPipeline(db, mangaDex, translator);

  const app = express();
  app.disable('x-powered-by');

  app.use(
    helmet({
      contentSecurityPolicy: {
        useDefaults: false,
        directives: {
          defaultSrc: ["'self'"],
          scriptSrc: ["'self'"],
          styleSrc: ["'self'", "'unsafe-inline'"],
          imgSrc: ["'self'", 'https://uploads.mangadex.org', 'blob:', 'data:'],
          connectSrc: ["'self'"],
          fontSrc: ["'self'", 'data:'],
          objectSrc: ["'none'"],
          frameAncestors: ["'none'"],
          baseUri: ["'self'"],
          formAction: ["'self'"],
        },
      },
      crossOriginEmbedderPolicy: false,
      frameguard: { action: 'deny' },
      noSniff: true,
    }),
  );

  app.use(localOriginAndHostGuard);
  app.use(express.json({ limit: '100kb' }));

  app.use(
    '/api',
    createApiRouter({
      db,
      keyStore,
      mangaDex,
      translator,
      pipeline,
    }),
  );

  if (fs.existsSync(path.join(webDistDir, 'index.html'))) {
    app.use(express.static(webDistDir, { index: 'index.html' }));
    app.get('*', (req, res, next) => {
      if (req.path.startsWith('/api/')) {
        next();
        return;
      }
      res.sendFile(path.join(webDistDir, 'index.html'));
    });
  }

  app.use((_req, res) => {
    res.status(404).json({ error: 'Rota não encontrada.' });
  });

  app.use(apiErrorHandler);

  return {
    app,
    db,
    keyStore,
    mangaDex,
    translator,
    pipeline,
    close: () => {
      pipeline.close();
      db.close();
    },
  };
}

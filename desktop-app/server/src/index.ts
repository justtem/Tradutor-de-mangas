import http from 'node:http';
import { createApp } from './app';

const HOST = '127.0.0.1';
const DEFAULT_PORT = 43822;

function resolvePort(): number {
  const raw = process.env.PORT;
  if (!raw) return DEFAULT_PORT;
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isInteger(parsed) || parsed < 1024 || parsed > 65535) {
    return DEFAULT_PORT;
  }
  return parsed;
}

const port = resolvePort();
const ctx = createApp();
const server = http.createServer(ctx.app);

server.listen(port, HOST, () => {
  console.log(`Manga Live Desktop ativo em http://${HOST}:${port}`);
});

function shutdown(signal: string): void {
  console.log(`Encerrando Manga Live Desktop (${signal})...`);
  server.close(() => {
    ctx.close();
    process.exit(0);
  });
  setTimeout(() => {
    ctx.close();
    process.exit(0);
  }, 3000).unref();
}

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));

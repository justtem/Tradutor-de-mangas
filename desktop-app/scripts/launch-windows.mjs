import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PROJECT_ROOT = path.resolve(__dirname, '..');
const SERVER_ENTRY = path.join(PROJECT_ROOT, 'server', 'dist', 'server', 'src', 'index.js');

const HOST = '127.0.0.1';
const PREFERRED_PORT = 43822;

function findAvailablePort(preferred) {
  return new Promise((resolve, reject) => {
    const tester = net.createServer();
    tester.once('error', () => {
      const fallback = net.createServer();
      fallback.once('error', reject);
      fallback.listen(0, HOST, () => {
        const addr = fallback.address();
        const port = typeof addr === 'object' && addr ? addr.port : preferred + 1;
        fallback.close(() => resolve(port));
      });
    });
    tester.listen(preferred, HOST, () => {
      tester.close(() => resolve(preferred));
    });
  });
}

async function waitForHealth(url, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url);
      if (res.ok) return true;
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 200));
  }
  return false;
}

function findDedicatedBrowser() {
  const localAppData = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
  const candidates = [
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    path.join(localAppData, 'Google', 'Chrome', 'Application', 'chrome.exe'),
    'C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe',
  ];
  for (const exe of candidates) {
    if (fs.existsSync(exe)) return exe;
  }
  return null;
}

async function main() {
  if (!fs.existsSync(SERVER_ENTRY)) {
    console.error('Build do servidor não encontrado. Execute "npm.cmd run build" em desktop-app.');
    process.exit(1);
  }

  const port = await findAvailablePort(PREFERRED_PORT);
  const appUrl = `http://${HOST}:${port}`;

  const serverProc = spawn(process.execPath, [SERVER_ENTRY], {
    cwd: PROJECT_ROOT,
    env: { ...process.env, PORT: String(port) },
    stdio: 'inherit',
  });

  let shuttingDown = false;
  const stopServer = () => {
    if (shuttingDown) return;
    shuttingDown = true;
    if (!serverProc.killed) {
      serverProc.kill('SIGTERM');
      setTimeout(() => {
        if (!serverProc.killed) serverProc.kill();
      }, 2000).unref();
    }
  };

  process.on('SIGINT', () => {
    stopServer();
    process.exit(0);
  });
  process.on('SIGTERM', () => {
    stopServer();
    process.exit(0);
  });

  const healthy = await waitForHealth(`${appUrl}/api/health`);
  if (!healthy) {
    console.error('O servidor local do Manga Live não respondeu a tempo.');
    stopServer();
    process.exit(1);
  }

  const browserExe = findDedicatedBrowser();
  if (!browserExe) {
    console.log(`Abra ${appUrl} no seu navegador.`);
    return;
  }

  const localAppData = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
  const profileDir = path.join(localAppData, 'MangaLive', 'edge-profile');
  fs.mkdirSync(profileDir, { recursive: true });

  console.log(`Abrindo janela dedicada do Manga Live em ${appUrl}...`);
  const browserProc = spawn(
    browserExe,
    [
      `--app=${appUrl}`,
      `--user-data-dir=${profileDir}`,
      '--no-first-run',
      '--no-default-browser-check',
      '--window-size=1320,860',
    ],
    { stdio: 'ignore' },
  );

  browserProc.on('exit', () => {
    stopServer();
    process.exit(0);
  });

  serverProc.on('exit', (code) => {
    if (!shuttingDown) process.exit(code ?? 0);
  });
}

void main();

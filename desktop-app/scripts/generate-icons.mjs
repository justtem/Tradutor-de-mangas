import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT = path.resolve(__dirname, '..');

const SVG_PATH = path.join(ROOT, 'web', 'public', 'icon.svg');
const PUBLIC_DIR = path.join(ROOT, 'web', 'public');
const ASSETS_DIR = path.join(ROOT, 'assets');

function findBrowser() {
  const candidates = [
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
  ];
  for (const exe of candidates) {
    if (fs.existsSync(exe)) return exe;
  }
  throw new Error('Microsoft Edge ou Chrome não encontrado para gerar ícones.');
}

function renderSvgToPng(browserExe, svgContent, size, outPngPath, tempDir) {
  const htmlPath = path.join(tempDir, `render_${size}.html`);
  const html = `<!doctype html><html><head><style>
    html,body{margin:0;padding:0;width:${size}px;height:${size}px;overflow:hidden;background:transparent;}
    svg{display:block;width:${size}px;height:${size}px;}
  </style></head><body>${svgContent}</body></html>`;
  fs.writeFileSync(htmlPath, html, 'utf8');

  const profileDir = path.join(tempDir, `prof_${size}`);
  fs.mkdirSync(profileDir, { recursive: true });

  execFileSync(
    browserExe,
    [
      '--headless=new',
      '--disable-gpu',
      '--hide-scrollbars',
      '--default-background-color=00000000',
      '--force-device-scale-factor=1',
      `--user-data-dir=${profileDir}`,
      `--window-size=${size},${size}`,
      `--screenshot=${outPngPath}`,
      `file:///${htmlPath.replace(/\\/g, '/')}`,
    ],
    { stdio: 'ignore', timeout: 30000 },
  );
}

function buildIco(entries) {
  let offset = 6 + 16 * entries.length;
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0);
  header.writeUInt16LE(1, 2);
  header.writeUInt16LE(entries.length, 4);

  const dirs = [];
  const data = [];
  for (const { size, buffer } of entries) {
    const dir = Buffer.alloc(16);
    dir.writeUInt8(size >= 256 ? 0 : size, 0);
    dir.writeUInt8(size >= 256 ? 0 : size, 1);
    dir.writeUInt16LE(1, 4);
    dir.writeUInt16LE(32, 6);
    dir.writeUInt32LE(buffer.length, 8);
    dir.writeUInt32LE(offset, 12);
    offset += buffer.length;
    dirs.push(dir);
    data.push(buffer);
  }
  return Buffer.concat([header, ...dirs, ...data]);
}

function main() {
  const browserExe = findBrowser();
  const svgContent = fs.readFileSync(SVG_PATH, 'utf8');
  fs.mkdirSync(ASSETS_DIR, { recursive: true });

  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mlt-icon-gen-'));
  try {
    renderSvgToPng(browserExe, svgContent, 512, path.join(PUBLIC_DIR, 'icon-512.png'), tempDir);
    renderSvgToPng(browserExe, svgContent, 192, path.join(PUBLIC_DIR, 'icon-192.png'), tempDir);

    const icoEntries = [];
    for (const size of [16, 32, 48, 64, 256]) {
      const pngPath = path.join(tempDir, `ico_${size}.png`);
      renderSvgToPng(browserExe, svgContent, size, pngPath, tempDir);
      icoEntries.push({ size, buffer: fs.readFileSync(pngPath) });
    }

    const ico = buildIco(icoEntries);
    fs.writeFileSync(path.join(ASSETS_DIR, 'manga-live.ico'), ico);
    fs.writeFileSync(path.join(PUBLIC_DIR, 'favicon.ico'), ico);
    console.log('Ícones do Manga Live gerados com sucesso.');
  } finally {
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
}

main();

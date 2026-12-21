import type { NormalizedBox2D } from './bubbleInpainter';

const MAX_FONT_SIZE_PX = 24;
const AUTO_FIT_ITERATIONS = 9;
const SOFT_HYPHEN = '\u00AD';

const VOWELS = 'aeiouáéíóúâêôãõàüAEIOUÁÉÍÓÚÂÊÔÃÕÀÜ';
const INSEPARABLE_CLUSTERS = new Set([
  'bl', 'br', 'cl', 'cr', 'dr', 'fl', 'fr', 'gl', 'gr',
  'pl', 'pr', 'tl', 'tr', 'vr', 'ch', 'lh', 'nh', 'qu', 'gu',
]);

function isVowelChar(ch: string): boolean {
  return ch.length === 1 && VOWELS.includes(ch);
}

function isLetterChar(ch: string): boolean {
  return /[a-zA-ZÀ-ÿ]/.test(ch);
}

export function hyphenatePortugueseWord(word: string): string {
  const match = word.match(/^([^a-zA-ZÀ-ÿ]*)([a-zA-ZÀ-ÿ]+)([^a-zA-ZÀ-ÿ]*)$/);
  if (!match) return word;
  const prefix = match[1] ?? '';
  const core = match[2] ?? '';
  const suffix = match[3] ?? '';
  if (core.length < 8) return word;

  const lower = core.toLowerCase();
  const breakPositions = new Set<number>();

  let i = 0;
  while (i < core.length) {
    if (!isVowelChar(core[i]!)) {
      i += 1;
      continue;
    }
    let vEnd = i;
    while (vEnd + 1 < core.length && isVowelChar(core[vEnd + 1]!)) {
      vEnd += 1;
    }
    const cStart = vEnd + 1;
    let cEnd = cStart;
    while (cEnd < core.length && !isVowelChar(core[cEnd]!) && isLetterChar(core[cEnd]!)) {
      cEnd += 1;
    }
    if (cEnd >= core.length) break;

    const cCount = cEnd - cStart;
    let splitAt = -1;
    if (cCount === 1) {
      splitAt = cStart;
    } else if (cCount === 2) {
      const pair = lower.slice(cStart, cEnd);
      splitAt = INSEPARABLE_CLUSTERS.has(pair) ? cStart : cStart + 1;
    } else if (cCount >= 3) {
      const lastPair = lower.slice(cEnd - 2, cEnd);
      splitAt = INSEPARABLE_CLUSTERS.has(lastPair) ? cEnd - 2 : cEnd - 1;
    }

    if (splitAt >= 2 && splitAt <= core.length - 2) {
      breakPositions.add(splitAt);
    }
    i = cEnd;
  }

  if (breakPositions.size === 0) return word;
  let out = '';
  for (let idx = 0; idx < core.length; idx += 1) {
    if (breakPositions.has(idx)) out += SOFT_HYPHEN;
    out += core[idx]!;
  }
  return `${prefix}${out}${suffix}`;
}

export function hyphenatePortugueseText(text: string): string {
  return text
    .split(/(\s+)/)
    .map((token) => (token.trim().length >= 8 ? hyphenatePortugueseWord(token) : token))
    .join('');
}

export function expandBubbleBox(box: NormalizedBox2D): NormalizedBox2D {
  const [ymin, xmin, ymax, xmax] = box;
  const width = xmax - xmin;
  const height = ymax - ymin;
  const padX = Math.min(22, Math.max(8, Math.round(width * 0.12)));
  const padY = Math.min(26, Math.max(10, Math.round(height * 0.15)));
  return [
    Math.max(0, ymin - padY),
    Math.max(0, xmin - padX),
    Math.min(1000, ymax + padY),
    Math.min(1000, xmax + padX),
  ];
}

export function computeMaxFontSizePx(
  bubbleWidthPx: number,
  bubbleHeightPx: number,
  pageWidthPx: number,
  textLength: number,
): number {
  const smallestAxis = Math.min(bubbleWidthPx, bubbleHeightPx);
  let maxPx = Math.max(8, Math.min(MAX_FONT_SIZE_PX, Math.floor(smallestAxis * 0.34)));

  if (Number.isFinite(pageWidthPx) && pageWidthPx > 0) {
    const isShort = textLength <= 14;
    const pageCap = Math.round(pageWidthPx * (isShort ? 0.025 : 0.019));
    maxPx = Math.min(maxPx, Math.max(11, Math.min(21, pageCap)));
  }
  return Math.max(8, maxPx);
}

export function fitBubbleTextElement(
  containerEl: HTMLDivElement,
  pageWidthPx: number,
  rawTextLength: number,
): void {
  const w = containerEl.clientWidth;
  const h = containerEl.clientHeight;
  if (w < 10 || h < 10) return;

  const maxFont = computeMaxFontSizePx(w, h, pageWidthPx, rawTextLength);
  let low = 7;
  let high = maxFont;
  let best = low;

  for (let i = 0; i < AUTO_FIT_ITERATIONS; i += 1) {
    const mid = (low + high) / 2;
    containerEl.style.fontSize = `${mid.toFixed(1)}px`;
    const fits =
      containerEl.scrollHeight <= containerEl.clientHeight + 1 &&
      containerEl.scrollWidth <= containerEl.clientWidth + 1;
    if (fits) {
      best = mid;
      low = mid;
    } else {
      high = mid;
    }
  }

  containerEl.style.fontSize = `${Math.max(7, Math.floor(best * 10) / 10)}px`;
}

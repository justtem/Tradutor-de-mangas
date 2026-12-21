import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { PageTranslationDto, TranslatedBubbleDto } from '@shared/types';
import {
  inpaintBubblesToCanvas,
  type HexColor,
  type InpaintedBubbleLayout,
  type TranslatedBubble as InpainterBubble,
} from '../lib/bubbleInpainter';
import {
  expandBubbleBox,
  fitBubbleTextElement,
  hyphenatePortugueseText,
} from '../lib/textLayout';

interface TranslatedPageViewProps {
  imageSrc: string;
  pageIndex: number;
  widthPx: number;
  zoom: number;
  translation: PageTranslationDto | undefined;
  showTranslated: boolean;
  isTranslating: boolean;
  lazy: boolean;
  registerRef: (el: HTMLDivElement | null) => void;
}

interface ComputedBoxStyle {
  topPercent: number;
  leftPercent: number;
  widthPercent: number;
  heightPercent: number;
  inpainted: boolean;
}

function toInpainterBubbles(bubbles: readonly TranslatedBubbleDto[]): InpainterBubble[] {
  return bubbles.map((b) => ({
    box_2d: [b.box.ymin, b.box.xmin, b.box.ymax, b.box.xmax] as const,
    translated_text: b.translatedText,
    bg_color: (b.bgColorHex.startsWith('#') ? b.bgColorHex : '#FFFFFF') as HexColor,
    text_color: (b.textColorHex.startsWith('#') ? b.textColorHex : '#111111') as HexColor,
  }));
}

export function TranslatedPageView({
  imageSrc,
  pageIndex,
  widthPx,
  zoom,
  translation,
  showTranslated,
  isTranslating,
  lazy,
  registerRef,
}: TranslatedPageViewProps) {
  const frameRef = useRef<HTMLDivElement | null>(null);
  const imgRef = useRef<HTMLImageElement | null>(null);
  const canvasHostRef = useRef<HTMLDivElement | null>(null);
  const bubbleElsRef = useRef<Map<number, HTMLDivElement>>(new Map());

  const [imgLoaded, setImgLoaded] = useState(false);
  const [inpaintLayouts, setInpaintLayouts] = useState<ReadonlyMap<number, InpaintedBubbleLayout>>(
    new Map(),
  );
  const [pageDisplayWidth, setPageDisplayWidth] = useState(widthPx);

  const bubbles = translation?.bubbles ?? [];

  // Run pixel-by-pixel flood-fill BubbleInpainter when image + translation are ready
  useEffect(() => {
    const host = canvasHostRef.current;
    if (host) {
      host.replaceChildren();
    }
    setInpaintLayouts(new Map());

    const img = imgRef.current;
    if (!imgLoaded || !img || bubbles.length === 0 || !host) {
      return;
    }

    const result = inpaintBubblesToCanvas(img, toInpainterBubbles(bubbles));
    if (!result) {
      return;
    }

    result.canvas.style.width = '100%';
    result.canvas.style.height = '100%';
    result.canvas.style.display = 'block';
    result.canvas.style.pointerEvents = 'none';
    host.appendChild(result.canvas);
    setInpaintLayouts(result.layouts);
  }, [imgLoaded, translation]);

  // Observe frame width changes (zoom / window resize) to refit bubble text accurately
  useEffect(() => {
    const frame = frameRef.current;
    if (!frame) return;
    const ro = new ResizeObserver((entries) => {
      const w = entries[0]?.contentRect.width;
      if (w && w > 0) setPageDisplayWidth(w);
    });
    ro.observe(frame);
    return () => ro.disconnect();
  }, []);

  const computedBoxes = useMemo<ComputedBoxStyle[]>(() => {
    return bubbles.map((b, idx) => {
      const inpainted = inpaintLayouts.get(idx);
      if (inpainted) {
        return inpainted;
      }
      const [ymin, xmin, ymax, xmax] = expandBubbleBox([
        b.box.ymin,
        b.box.xmin,
        b.box.ymax,
        b.box.xmax,
      ]);
      return {
        topPercent: ymin / 10,
        leftPercent: xmin / 10,
        widthPercent: (xmax - xmin) / 10,
        heightPercent: (ymax - ymin) / 10,
        inpainted: false,
      };
    });
  }, [bubbles, inpaintLayouts]);

  // Exact binary-search font fitting for every bubble whenever layout or zoom changes
  useLayoutEffect(() => {
    if (!showTranslated || bubbles.length === 0) return;
    for (let i = 0; i < bubbles.length; i += 1) {
      const el = bubbleElsRef.current.get(i);
      const b = bubbles[i];
      if (el && b) {
        fitBubbleTextElement(el, pageDisplayWidth, b.translatedText.length);
      }
    }
  }, [showTranslated, bubbles, computedBoxes, pageDisplayWidth]);

  return (
    <div
      data-page-index={pageIndex}
      ref={(el) => {
        frameRef.current = el;
        registerRef(el);
      }}
      className="reader-page-frame"
      style={{ width: `${widthPx}px`, maxWidth: zoom <= 1 ? '100%' : 'none' }}
    >
      <img
        ref={imgRef}
        src={imageSrc}
        alt={`Página ${pageIndex + 1}`}
        className="reader-page-img"
        style={{ width: '100%', height: 'auto' }}
        loading={lazy ? 'lazy' : 'eager'}
        onLoad={() => setImgLoaded(true)}
      />

      {/* Pixel-by-pixel flood-fill inpainted mask canvas (preserves hand-drawn outlines!) */}
      <div
        ref={canvasHostRef}
        style={{
          position: 'absolute',
          inset: 0,
          pointerEvents: 'none',
          display: showTranslated ? 'block' : 'none',
        }}
      />

      {/* Translated PT-BR lettering layer inside Largest Inscribed Rectangle */}
      {showTranslated &&
        bubbles.map((b, bIdx) => {
          const layout = computedBoxes[bIdx]!;
          const hyphenated = hyphenatePortugueseText(b.translatedText);
          return (
            <div
              key={bIdx}
              ref={(el) => {
                if (el) bubbleElsRef.current.set(bIdx, el);
                else bubbleElsRef.current.delete(bIdx);
              }}
              className="bubble-overlay"
              style={{
                top: `${layout.topPercent}%`,
                left: `${layout.leftPercent}%`,
                width: `${layout.widthPercent}%`,
                height: `${layout.heightPercent}%`,
                backgroundColor: layout.inpainted ? 'transparent' : b.bgColorHex,
                color: b.textColorHex,
                boxShadow: layout.inpainted ? 'none' : '0 2px 8px rgba(0,0,0,0.28)',
                borderRadius: layout.inpainted ? 0 : '12px',
                padding: layout.inpainted ? '1px 2px' : '4px 6px',
                hyphens: 'manual',
                fontFamily: '"Comic Neue", "Segoe UI", system-ui, sans-serif',
              }}
            >
              {hyphenated}
            </div>
          );
        })}

      {isTranslating && (
        <div
          style={{
            position: 'absolute',
            top: 12,
            right: 12,
            background: 'rgba(14,14,18,0.88)',
            border: '1px solid var(--accent-bright)',
            borderRadius: 999,
            padding: '6px 12px',
            fontSize: 12,
            fontWeight: 600,
            color: '#fff',
          }}
        >
          Traduzindo pág. {pageIndex + 1}...
        </div>
      )}
    </div>
  );
}

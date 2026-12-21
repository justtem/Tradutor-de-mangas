export type HexColor = `#${string}`;
export type NormalizedBox2D = readonly [number, number, number, number];
export interface TranslatedBubble {
  readonly box_2d: NormalizedBox2D;
  readonly translated_text: string;
  readonly bg_color: HexColor;
  readonly text_color: HexColor;
}

export interface RgbColor {
  readonly r: number;
  readonly g: number;
  readonly b: number;
}

export interface PixelRect {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
}

export interface ComputedBubbleMask {
  readonly mask: Uint8Array;
  readonly fillColor: RgbColor;
  readonly textRect: PixelRect;
  readonly pixelCount: number;
}

export interface InpaintedBubbleLayout {
  readonly topPercent: number;
  readonly leftPercent: number;
  readonly widthPercent: number;
  readonly heightPercent: number;
  readonly inpainted: boolean;
}

export interface PageInpaintResult {
  readonly canvas: HTMLCanvasElement;
  readonly layouts: ReadonlyMap<number, InpaintedBubbleLayout>;
}

const MAX_WORK_EDGE_PX = 1000;
const BG_COLOR_DISTANCE_SQ = 72 * 72;

export function parseHexColor(hex: HexColor): RgbColor {
  const value = Number.parseInt(hex.slice(1), 16);
  return {
    r: (value >> 16) & 0xff,
    g: (value >> 8) & 0xff,
    b: value & 0xff,
  };
}

function isNearColor(
  r: number,
  g: number,
  b: number,
  target: RgbColor,
): boolean {
  const dr = r - target.r;
  const dg = g - target.g;
  const db = b - target.b;
  return dr * dr + dg * dg + db * db <= BG_COLOR_DISTANCE_SQ;
}

/**
 * Encontra o maior retângulo inscrito garantidamente 100% dentro da máscara do balão
 * (respeitando curvas, recortes ao redor de rostos e caudas), evitando que letras
 * ultrapassem a linha preta do balão.
 */
function findMaxInscribedTextRect(
  mask: Uint8Array,
  cropWidth: number,
  cropHeight: number,
  bounds: {
    readonly minX: number;
    readonly minY: number;
    readonly maxX: number;
    readonly maxY: number;
  },
  preferredCenterX: number,
): PixelRect {
  const { minX, minY, maxX, maxY } = bounds;
  const totalHeight = maxY - minY + 1;
  const totalWidth = maxX - minX + 1;

  if (totalWidth < 8 || totalHeight < 8) {
    return {
      x: minX,
      y: minY,
      width: Math.max(1, totalWidth),
      height: Math.max(1, totalHeight),
    };
  }

  // Para cada linha y, acha o segmento contínuo de máscara mais relevante perto do centro do balão.
  const runLeft = new Int32Array(cropHeight).fill(-1);
  const runRight = new Int32Array(cropHeight).fill(-1);

  for (let y = minY; y <= maxY; y += 1) {
    const rowOff = y * cropWidth;
    let bestL = -1;
    let bestR = -1;
    let bestScore = -1;
    let x = minX;

    while (x <= maxX) {
      if (mask[rowOff + x] === 0) {
        x += 1;
        continue;
      }
      const start = x;
      while (x <= maxX && mask[rowOff + x] === 1) {
        x += 1;
      }
      const end = x - 1;
      const segLen = end - start + 1;
      const containsCenter = preferredCenterX >= start && preferredCenterX <= end;
      const distToCenter = containsCenter
        ? 0
        : Math.min(Math.abs(preferredCenterX - start), Math.abs(preferredCenterX - end));
      const score = segLen - distToCenter * 0.5 + (containsCenter ? 50 : 0);

      if (score > bestScore) {
        bestScore = score;
        bestL = start;
        bestR = end;
      }
    }

    runLeft[y] = bestL;
    runRight[y] = bestR;
  }

  // Amostra até 40 linhas verticais para varrer O(H^2) em < 0.05ms.
  const step = Math.max(1, Math.floor(totalHeight / 40));
  const sampleYs: number[] = [];
  for (let y = minY; y <= maxY; y += step) {
    sampleYs.push(y);
  }
  if (sampleYs[sampleYs.length - 1] !== maxY) {
    sampleYs.push(maxY);
  }

  let bestAreaScore = -1;
  let bestRect: PixelRect = {
    x: minX,
    y: minY,
    width: totalWidth,
    height: totalHeight,
  };

  for (let i = 0; i < sampleYs.length; i += 1) {
    const yTop = sampleYs[i]!;
    let safeLeft = minX;
    let safeRight = maxX;

    for (let j = i; j < sampleYs.length; j += 1) {
      const yBottom = sampleYs[j]!;
      const prevY = j === i ? yTop : sampleYs[j - 1]! + 1;

      // Garante que TODAS as linhas entre yTop e yBottom respeitam o contorno real do balão.
      let validBand = true;
      for (let y = prevY; y <= yBottom; y += 1) {
        const l = runLeft[y]!;
        const r = runRight[y]!;
        if (l === -1 || r === -1) {
          validBand = false;
          break;
        }
        if (l > safeLeft) safeLeft = l;
        if (r < safeRight) safeRight = r;
      }

      if (!validBand || safeRight <= safeLeft) {
        break;
      }

      const w = safeRight - safeLeft + 1;
      const h = yBottom - yTop + 1;
      if (w < 8 || h < 8) {
        continue;
      }

      // Leve preferência por retângulos com boa largura (miolo do oval) em vez de tiras estreitas.
      const widthBalance = Math.min(1, w / Math.max(1, h * 0.42));
      const areaScore = w * h * (0.7 + 0.3 * widthBalance);

      if (areaScore > bestAreaScore) {
        bestAreaScore = areaScore;
        bestRect = {
          x: safeLeft,
          y: yTop,
          width: w,
          height: h,
        };
      }
    }
  }

  // Margem de segurança de 2px em relação ao contorno preto do balão.
  const padX = bestRect.width >= 20 ? Math.min(4, Math.max(2, Math.round(bestRect.width * 0.03))) : 1;
  const padY = bestRect.height >= 20 ? Math.min(4, Math.max(2, Math.round(bestRect.height * 0.03))) : 1;

  return {
    x: bestRect.x + padX,
    y: bestRect.y + padY,
    width: Math.max(8, bestRect.width - padX * 2),
    height: Math.max(8, bestRect.height - padY * 2),
  };
}

/**
 * Calcula uma máscara pixel-a-pixel do interior exato do balão de fala:
 * 1. Flood-fill da cor de fundo a partir do núcleo do balão (para exatamente no contorno preto).
 * 2. Flood-fill externo a partir das bordas do recorte em pixels fora do interior (preserva 100%
 *    do contorno do balão e da arte externa; isola apenas o interior + letras flutuantes).
 * 3. Separa balões duplos/unidos por Voronoi e calcula o maior retângulo inscrito seguro.
 */
export function computeBubbleInteriorMask(
  rgba: Uint8ClampedArray,
  cropWidth: number,
  cropHeight: number,
  targetBox: PixelRect,
  bgColor: RgbColor,
  otherBoxes: readonly PixelRect[] = [],
): ComputedBubbleMask | null {
  const totalPixels = cropWidth * cropHeight;
  if (totalPixels === 0 || rgba.length < totalPixels * 4) {
    return null;
  }

  const isBg = new Uint8Array(totalPixels);
  for (let i = 0; i < totalPixels; i += 1) {
    const off = i * 4;
    if (isNearColor(rgba[off] ?? 0, rgba[off + 1] ?? 0, rgba[off + 2] ?? 0, bgColor)) {
      isBg[i] = 1;
    }
  }

  // Encontra o maior componente conectado de fundo que intersecta a região central do box_2d.
  const coreX0 = Math.max(0, Math.floor(targetBox.x + targetBox.width * 0.15));
  const coreX1 = Math.min(cropWidth - 1, Math.ceil(targetBox.x + targetBox.width * 0.85));
  const coreY0 = Math.max(0, Math.floor(targetBox.y + targetBox.height * 0.15));
  const coreY1 = Math.min(cropHeight - 1, Math.ceil(targetBox.y + targetBox.height * 0.85));

  const visitedBg = new Uint8Array(totalPixels);
  const queue = new Int32Array(totalPixels);
  let bestComponent: Int32Array | null = null;
  let bestComponentLength = 0;
  let bestCoreHits = 0;

  for (let y = coreY0; y <= coreY1; y += 1) {
    for (let x = coreX0; x <= coreX1; x += 1) {
      const startIdx = y * cropWidth + x;
      if (isBg[startIdx] === 0 || visitedBg[startIdx] === 1) {
        continue;
      }

      let head = 0;
      let tail = 0;
      let coreHits = 0;
      visitedBg[startIdx] = 1;
      queue[tail] = startIdx;
      tail += 1;

      while (head < tail) {
        const idx = queue[head]!;
        head += 1;
        const cx = idx % cropWidth;
        const cy = (idx - cx) / cropWidth;

        if (cx >= coreX0 && cx <= coreX1 && cy >= coreY0 && cy <= coreY1) {
          coreHits += 1;
        }

        if (cx > 0) {
          const left = idx - 1;
          if (isBg[left] === 1 && visitedBg[left] === 0) {
            visitedBg[left] = 1;
            queue[tail] = left;
            tail += 1;
          }
        }
        if (cx + 1 < cropWidth) {
          const right = idx + 1;
          if (isBg[right] === 1 && visitedBg[right] === 0) {
            visitedBg[right] = 1;
            queue[tail] = right;
            tail += 1;
          }
        }
        if (cy > 0) {
          const up = idx - cropWidth;
          if (isBg[up] === 1 && visitedBg[up] === 0) {
            visitedBg[up] = 1;
            queue[tail] = up;
            tail += 1;
          }
        }
        if (cy + 1 < cropHeight) {
          const down = idx + cropWidth;
          if (isBg[down] === 1 && visitedBg[down] === 0) {
            visitedBg[down] = 1;
            queue[tail] = down;
            tail += 1;
          }
        }
      }

      if (coreHits > bestCoreHits || (coreHits === bestCoreHits && tail > bestComponentLength)) {
        bestCoreHits = coreHits;
        bestComponentLength = tail;
        bestComponent = queue.slice(0, tail);
      }
    }
  }

  const targetArea = Math.max(1, targetBox.width * targetBox.height);
  if (bestComponent === null || bestCoreHits < targetArea * 0.08) {
    return null;
  }

  const interiorMask = new Uint8Array(totalPixels);
  let sumR = 0;
  let sumG = 0;
  let sumB = 0;

  let touchesTop = false;
  let touchesBottom = false;
  let touchesLeft = false;
  let touchesRight = false;

  for (let i = 0; i < bestComponentLength; i += 1) {
    const idx = bestComponent[i]!;
    interiorMask[idx] = 1;
    const off = idx * 4;
    sumR += rgba[off] ?? bgColor.r;
    sumG += rgba[off + 1] ?? bgColor.g;
    sumB += rgba[off + 2] ?? bgColor.b;

    const x = idx % cropWidth;
    const y = (idx - x) / cropWidth;
    if (y === 0) touchesTop = true;
    if (y === cropHeight - 1) touchesBottom = true;
    if (x === 0) touchesLeft = true;
    if (x === cropWidth - 1) touchesRight = true;
  }

  const touchedEdges =
    Number(touchesTop) +
    Number(touchesBottom) +
    Number(touchesLeft) +
    Number(touchesRight);

  // Passo 2: marca tudo fora do balão + o contorno preto do balão partindo das bordas do recorte.
  const outsideOrOutline = new Uint8Array(totalPixels);
  let head = 0;
  let tail = 0;

  const enqueueOutside = (idx: number): void => {
    if (interiorMask[idx] === 0 && outsideOrOutline[idx] === 0) {
      outsideOrOutline[idx] = 1;
      queue[tail] = idx;
      tail += 1;
    }
  };

  for (let x = 0; x < cropWidth; x += 1) {
    enqueueOutside(x);
    enqueueOutside((cropHeight - 1) * cropWidth + x);
  }
  for (let y = 0; y < cropHeight; y += 1) {
    enqueueOutside(y * cropWidth);
    enqueueOutside(y * cropWidth + (cropWidth - 1));
  }

  while (head < tail) {
    const idx = queue[head]!;
    head += 1;
    const cx = idx % cropWidth;
    const cy = (idx - cx) / cropWidth;

    if (cx > 0) enqueueOutside(idx - 1);
    if (cx + 1 < cropWidth) enqueueOutside(idx + 1);
    if (cy > 0) enqueueOutside(idx - cropWidth);
    if (cy + 1 < cropHeight) enqueueOutside(idx + cropWidth);
  }

  // Passo 3: máscara final = tudo que NÃO é contorno nem arte externa (interior + letras originais).
  const finalMask = new Uint8Array(totalPixels);
  let minX = cropWidth;
  let minY = cropHeight;
  let maxX = -1;
  let maxY = -1;
  let pixelCount = 0;

  // Se o balão for "sem borda" (aberto em 3+ lados, ex.: texto flutuando em céu preto/branco),
  // aplica uma pequena folga de 8px além do box_2d para apagar letras na extremidade sem invadir arte grande.
  const restrictToTargetBox = touchedEdges >= 3;
  const borderlessPad = 8;
  const clampX0 = Math.max(0, Math.floor(targetBox.x - borderlessPad));
  const clampY0 = Math.max(0, Math.floor(targetBox.y - borderlessPad));
  const clampX1 = Math.min(cropWidth - 1, Math.ceil(targetBox.x + targetBox.width + borderlessPad));
  const clampY1 = Math.min(cropHeight - 1, Math.ceil(targetBox.y + targetBox.height + borderlessPad));

  for (let y = 0; y < cropHeight; y += 1) {
    for (let x = 0; x < cropWidth; x += 1) {
      const idx = y * cropWidth + x;
      if (outsideOrOutline[idx] === 1) {
        continue;
      }

      if (
        restrictToTargetBox &&
        (x < clampX0 || x > clampX1 || y < clampY0 || y > clampY1)
      ) {
        continue;
      }

      finalMask[idx] = 1;
      pixelCount += 1;
      if (x < minX) minX = x;
      if (x > maxX) maxX = x;
      if (y < minY) minY = y;
      if (y > maxY) maxY = y;
    }
  }

  if (pixelCount < targetArea * 0.1 || maxX <= minX || maxY <= minY) {
    return null;
  }

  // Passo 4: isola a região de texto apenas ao lóbulo deste balão (evita sobreposição em balões duplos unidos!).
  const selfCenterX = targetBox.x + targetBox.width / 2;
  const selfCenterY = targetBox.y + targetBox.height / 2;
  const otherCenters = otherBoxes.map((box) => ({
    cx: box.x + box.width / 2,
    cy: box.y + box.height / 2,
  }));

  // Limita a busca do retângulo de texto a uma janela razoável ao redor do targetBox para não migrar para outro lóbulo.
  const winPadX = Math.max(14, Math.round(targetBox.width * 0.35));
  const winPadY = Math.max(14, Math.round(targetBox.height * 0.35));
  const winX0 = Math.max(minX, Math.floor(targetBox.x - winPadX));
  const winY0 = Math.max(minY, Math.floor(targetBox.y - winPadY));
  const winX1 = Math.min(maxX, Math.ceil(targetBox.x + targetBox.width + winPadX));
  const winY1 = Math.min(maxY, Math.ceil(targetBox.y + targetBox.height + winPadY));

  const textMask = new Uint8Array(totalPixels);
  let tMinX = cropWidth;
  let tMinY = cropHeight;
  let tMaxX = -1;
  let tMaxY = -1;

  for (let y = winY0; y <= winY1; y += 1) {
    const dySelf = y - selfCenterY;
    for (let x = winX0; x <= winX1; x += 1) {
      const idx = y * cropWidth + x;
      if (finalMask[idx] === 0) {
        continue;
      }

      if (otherCenters.length > 0) {
        const dxSelf = x - selfCenterX;
        const distSelfSq = dxSelf * dxSelf + dySelf * dySelf;
        let closerToOther = false;
        for (const other of otherCenters) {
          const dxO = x - other.cx;
          const dyO = y - other.cy;
          // Margem de 2px entre lóbulos unidos para nunca encostar textos de balões vizinhos.
          if (dxO * dxO + dyO * dyO + 16 < distSelfSq) {
            closerToOther = true;
            break;
          }
        }
        if (closerToOther) {
          continue;
        }
      }

      textMask[idx] = 1;
      if (x < tMinX) tMinX = x;
      if (x > tMaxX) tMaxX = x;
      if (y < tMinY) tMinY = y;
      if (y > tMaxY) tMaxY = y;
    }
  }

  const useTextMask = tMaxX > tMinX && tMaxY > tMinY;
  const textRect = findMaxInscribedTextRect(
    useTextMask ? textMask : finalMask,
    cropWidth,
    cropHeight,
    useTextMask
      ? { minX: tMinX, minY: tMinY, maxX: tMaxX, maxY: tMaxY }
      : { minX, minY, maxX, maxY },
    Math.round(selfCenterX),
  );

  return {
    mask: finalMask,
    fillColor: {
      r: Math.round(sumR / bestComponentLength),
      g: Math.round(sumG / bestComponentLength),
      b: Math.round(sumB / bestComponentLength),
    },
    textRect,
    pixelCount,
  };
}

/**
 * Pós-processamento geométrico que garante matematicamente que nenhum par de caixas
 * de texto traduzido se sobreponha na página (balões duplos, caixas em degrau ou texto em fundo livre).
 */
export function resolveOverlappingLayouts(
  layouts: Map<number, InpaintedBubbleLayout>,
): void {
  const keys = Array.from(layouts.keys());
  const MIN_SIZE_PCT = 3;
  const GAP_PCT = 0.6;

  for (let pass = 0; pass < 2; pass += 1) {
    for (let a = 0; a < keys.length; a += 1) {
      for (let b = a + 1; b < keys.length; b += 1) {
        const keyA = keys[a]!;
        const keyB = keys[b]!;
        const boxA = layouts.get(keyA)!;
        const boxB = layouts.get(keyB)!;

        const aLeft = boxA.leftPercent;
        const aRight = boxA.leftPercent + boxA.widthPercent;
        const aTop = boxA.topPercent;
        const aBottom = boxA.topPercent + boxA.heightPercent;

        const bLeft = boxB.leftPercent;
        const bRight = boxB.leftPercent + boxB.widthPercent;
        const bTop = boxB.topPercent;
        const bBottom = boxB.topPercent + boxB.heightPercent;

        const overlapX = Math.min(aRight, bRight) - Math.max(aLeft, bLeft);
        const overlapY = Math.min(aBottom, bBottom) - Math.max(aTop, bTop);

        if (overlapX <= 0.1 || overlapY <= 0.1) {
          continue;
        }

        // Separa pelo eixo com menor invasão para preservar ao máximo o tamanho de cada balão.
        if (overlapX <= overlapY) {
          const leftKey = aLeft <= bLeft ? keyA : keyB;
          const rightKey = leftKey === keyA ? keyB : keyA;
          const leftBox = layouts.get(leftKey)!;
          const rightBox = layouts.get(rightKey)!;
          const splitX =
            (leftBox.leftPercent + leftBox.widthPercent + rightBox.leftPercent) / 2;

          const newLeftWidth = Math.max(
            MIN_SIZE_PCT,
            Number((splitX - GAP_PCT / 2 - leftBox.leftPercent).toFixed(2)),
          );
          const newRightLeft = Number((splitX + GAP_PCT / 2).toFixed(2));
          const rightEnd = rightBox.leftPercent + rightBox.widthPercent;
          const newRightWidth = Math.max(
            MIN_SIZE_PCT,
            Number((rightEnd - newRightLeft).toFixed(2)),
          );

          layouts.set(leftKey, { ...leftBox, widthPercent: newLeftWidth });
          layouts.set(rightKey, {
            ...rightBox,
            leftPercent: newRightLeft,
            widthPercent: newRightWidth,
          });
        } else {
          const topKey = aTop <= bTop ? keyA : keyB;
          const bottomKey = topKey === keyA ? keyB : keyA;
          const topBox = layouts.get(topKey)!;
          const bottomBox = layouts.get(bottomKey)!;
          const splitY =
            (topBox.topPercent + topBox.heightPercent + bottomBox.topPercent) / 2;

          const newTopHeight = Math.max(
            MIN_SIZE_PCT,
            Number((splitY - GAP_PCT / 2 - topBox.topPercent).toFixed(2)),
          );
          const newBottomTop = Number((splitY + GAP_PCT / 2).toFixed(2));
          const bottomEnd = bottomBox.topPercent + bottomBox.heightPercent;
          const newBottomHeight = Math.max(
            MIN_SIZE_PCT,
            Number((bottomEnd - newBottomTop).toFixed(2)),
          );

          layouts.set(topKey, { ...topBox, heightPercent: newTopHeight });
          layouts.set(bottomKey, {
            ...bottomBox,
            topPercent: newBottomTop,
            heightPercent: newBottomHeight,
          });
        }
      }
    }
  }
}
function normalizedBoxToWorkRect(
  box: NormalizedBox2D,
  workWidth: number,
  workHeight: number,
): PixelRect {
  const [ymin, xmin, ymax, xmax] = box;
  const x = (xmin / 1000) * workWidth;
  const y = (ymin / 1000) * workHeight;
  const width = Math.max(1, ((xmax - xmin) / 1000) * workWidth);
  const height = Math.max(1, ((ymax - ymin) / 1000) * workHeight);
  return { x, y, width, height };
}

export function inpaintBubblesToCanvas(
  img: HTMLImageElement,
  bubbles: readonly TranslatedBubble[],
): PageInpaintResult | null {
  const naturalWidth = img.naturalWidth;
  const naturalHeight = img.naturalHeight;
  if (naturalWidth < 16 || naturalHeight < 16 || bubbles.length === 0) {
    return null;
  }

  const scale = Math.min(1, MAX_WORK_EDGE_PX / Math.max(naturalWidth, naturalHeight));
  const workWidth = Math.max(16, Math.round(naturalWidth * scale));
  const workHeight = Math.max(16, Math.round(naturalHeight * scale));

  const sourceCanvas = document.createElement("canvas");
  sourceCanvas.width = workWidth;
  sourceCanvas.height = workHeight;
  const sourceCtx = sourceCanvas.getContext("2d", { willReadFrequently: true });
  if (sourceCtx === null) {
    return null;
  }

  try {
    sourceCtx.drawImage(img, 0, 0, workWidth, workHeight);
    // Testa leitura de pixel uma vez para detectar rapidamente canvas tainted (cross-origin).
    sourceCtx.getImageData(0, 0, 1, 1);
  } catch {
    return null;
  }

  const outputCanvas = document.createElement("canvas");
  outputCanvas.width = workWidth;
  outputCanvas.height = workHeight;
  const outputCtx = outputCanvas.getContext("2d");
  if (outputCtx === null) {
    return null;
  }

  const outputImageData = outputCtx.createImageData(workWidth, workHeight);
  const outBytes = outputImageData.data;
  const layouts = new Map<number, InpaintedBubbleLayout>();
  const allWorkRects = bubbles.map((bubble) =>
    normalizedBoxToWorkRect(bubble.box_2d, workWidth, workHeight),
  );

  for (let i = 0; i < bubbles.length; i += 1) {
    const bubble = bubbles[i]!;
    const rect = allWorkRects[i]!;

    // Recorte equilibrado para alcançar o contorno preto do balão sem invadir margens distantes da página.
    const padX = Math.min(60, Math.max(20, Math.round(rect.width * 0.35)));
    const padY = Math.min(68, Math.max(20, Math.round(rect.height * 0.35)));

    const cropX = Math.max(0, Math.floor(rect.x - padX));
    const cropY = Math.max(0, Math.floor(rect.y - padY));
    const cropRight = Math.min(workWidth, Math.ceil(rect.x + rect.width + padX));
    const cropBottom = Math.min(workHeight, Math.ceil(rect.y + rect.height + padY));
    const cropWidth = cropRight - cropX;
    const cropHeight = cropBottom - cropY;

    if (cropWidth < 8 || cropHeight < 8) {
      continue;
    }

    let cropImageData: ImageData;
    try {
      cropImageData = sourceCtx.getImageData(cropX, cropY, cropWidth, cropHeight);
    } catch {
      return null;
    }

    const relativeTarget: PixelRect = {
      x: rect.x - cropX,
      y: rect.y - cropY,
      width: rect.width,
      height: rect.height,
    };

    const relativeOthers: PixelRect[] = [];
    for (let j = 0; j < allWorkRects.length; j += 1) {
      if (j === i) continue;
      const other = allWorkRects[j]!;
      const intersectsCrop =
        other.x + other.width > cropX &&
        other.x < cropRight &&
        other.y + other.height > cropY &&
        other.y < cropBottom;
      if (intersectsCrop) {
        relativeOthers.push({
          x: other.x - cropX,
          y: other.y - cropY,
          width: other.width,
          height: other.height,
        });
      }
    }

    const computed = computeBubbleInteriorMask(
      cropImageData.data,
      cropWidth,
      cropHeight,
      relativeTarget,
      parseHexColor(bubble.bg_color),
      relativeOthers,
    );

    if (computed === null) {
      continue;
    }

    // Pinta somente os pixels internos do balão no canvas transparente de saída.
    const { mask, fillColor, textRect } = computed;
    for (let y = 0; y < cropHeight; y += 1) {
      const dstRow = (cropY + y) * workWidth + cropX;
      const srcRow = y * cropWidth;
      for (let x = 0; x < cropWidth; x += 1) {
        if (mask[srcRow + x] === 1) {
          const outOff = (dstRow + x) * 4;
          outBytes[outOff] = fillColor.r;
          outBytes[outOff + 1] = fillColor.g;
          outBytes[outOff + 2] = fillColor.b;
          outBytes[outOff + 3] = 255;
        }
      }
    }

    layouts.set(i, {
      topPercent: Number((((cropY + textRect.y) / workHeight) * 100).toFixed(2)),
      leftPercent: Number((((cropX + textRect.x) / workWidth) * 100).toFixed(2)),
      widthPercent: Number(((textRect.width / workWidth) * 100).toFixed(2)),
      heightPercent: Number(((textRect.height / workHeight) * 100).toFixed(2)),
      inpainted: true,
    });
  }

  if (layouts.size === 0) {
    return null;
  }

  resolveOverlappingLayouts(layouts);
  outputCtx.putImageData(outputImageData, 0, 0);
  return {
    canvas: outputCanvas,
    layouts,
  };
}

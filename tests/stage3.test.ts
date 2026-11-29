import assert from "node:assert/strict";
import test from "node:test";
import {
  computeBubbleInteriorMask,
  parseHexColor,
  resolveOverlappingLayouts,
  type InpaintedBubbleLayout,
} from "../src/content/bubbleInpainter";
import { isEligibleDimensions } from "../src/content/observer";
import {
  boxToPercentages,
  computeComfortableMinFontPx,
  computeMaxFontSizePx,
  expandBubbleBox,
  hyphenatePortugueseText,
} from "../src/content/overlayRenderer";

test("isEligibleDimensions filtra ícones/avatares e aceita páginas de mangá >= 400x400", () => {
  assert.equal(isEligibleDimensions(399, 600), false);
  assert.equal(isEligibleDimensions(600, 399), false);
  assert.equal(isEligibleDimensions(128, 128), false);
  assert.equal(isEligibleDimensions(Number.NaN, 800), false);
  assert.equal(isEligibleDimensions(400, 400), true);
  assert.equal(isEligibleDimensions(1200, 1800), true);
});

test("boxToPercentages converte coordenadas normalizadas 0..1000 em porcentagens CSS", () => {
  const coords = boxToPercentages([120, 450, 260, 620]);
  assert.equal(coords.topPercent, 12);
  assert.equal(coords.leftPercent, 45);
  assert.equal(coords.heightPercent, 14);
  assert.equal(coords.widthPercent, 17);
});

test("computeMaxFontSizePx limita tamanho de fonte com segurança para balões mobile", () => {
  assert.equal(computeMaxFontSizePx(10, 10), 7);
  assert.equal(computeMaxFontSizePx(60, 100), 19);
  assert.equal(computeMaxFontSizePx(400, 400), 24);
  assert.equal(computeMaxFontSizePx(200, 200, 700, 40), 13);
  assert.equal(computeMaxFontSizePx(200, 200, 700, 8), 18);
});

test("expandBubbleBox adiciona margem segura sem sair do intervalo 0..1000", () => {
  assert.deepEqual(expandBubbleBox([100, 200, 200, 300]), [86, 190, 214, 310]);
  assert.deepEqual(expandBubbleBox([2, 3, 998, 997]), [0, 0, 1000, 1000]);
});

test("computeBubbleInteriorMask limpa letras internas e preserva contorno preto e arte externa", () => {
  const width = 40;
  const height = 40;
  const rgba = new Uint8ClampedArray(width * height * 4);

  const setPixel = (x: number, y: number, r: number, g: number, b: number): void => {
    const off = (y * width + x) * 4;
    rgba[off] = r;
    rgba[off + 1] = g;
    rgba[off + 2] = b;
    rgba[off + 3] = 255;
  };

  // Fundo externo cinza (arte do mangá fora do balão)
  for (let y = 0; y < height; y += 1) {
    for (let x = 0; x < width; x += 1) {
      setPixel(x, y, 120, 120, 120);
    }
  }

  // Balão com contorno preto em [6..33] x [6..33] e interior branco em [8..31] x [8..31]
  for (let y = 6; y <= 33; y += 1) {
    for (let x = 6; x <= 33; x += 1) {
      const isBorder = x <= 7 || x >= 32 || y <= 7 || y >= 32;
      if (isBorder) {
        setPixel(x, y, 10, 10, 10);
      } else {
        setPixel(x, y, 250, 250, 248);
      }
    }
  }

  // "Letra" preta flutuando dentro do balão em [16..23] x [16..23]
  for (let y = 16; y <= 23; y += 1) {
    for (let x = 16; x <= 23; x += 1) {
      setPixel(x, y, 15, 15, 15);
    }
  }

  // Mesmo com targetBox ligeiramente maior que o balão, o algoritmo deve parar no contorno preto!
  const result = computeBubbleInteriorMask(
    rgba,
    width,
    height,
    { x: 4, y: 4, width: 32, height: 32 },
    parseHexColor("#FFFFFF"),
  );

  assert.ok(result);
  // Letra interna deve ser apagada (mascarada = 1)
  assert.equal(result.mask[20 * width + 20], 1);
  // Interior branco deve ser mascarado (= 1)
  assert.equal(result.mask[10 * width + 10], 1);
  // Contorno preto do balão deve ser PRESERVADO (= 0)
  assert.equal(result.mask[6 * width + 20], 0);
  assert.equal(result.mask[7 * width + 20], 0);
  // Arte externa fora do balão deve ser PRESERVADA (= 0)
  assert.equal(result.mask[2 * width + 2], 0);
  // Cor amostrada deve refletir o papel real (250, 250, 248)
  assert.equal(result.fillColor.r, 250);
  assert.equal(result.fillColor.b, 248);
});

test("computeBubbleInteriorMask mantém textRect 100% dentro de balão com recorte curvo e separa balões duplos", () => {
  // Cena de balão duplo unido horizontalmente: lóbulo esquerdo [4..34] e lóbulo direito [32..64] conectados no meio.
  const width = 70;
  const height = 40;
  const rgba = new Uint8ClampedArray(width * height * 4);

  const setPixel = (x: number, y: number, r: number, g: number, b: number): void => {
    const off = (y * width + x) * 4;
    rgba[off] = r;
    rgba[off + 1] = g;
    rgba[off + 2] = b;
    rgba[off + 3] = 255;
  };

  for (let y = 0; y < height; y += 1) {
    for (let x = 0; x < width; x += 1) {
      setPixel(x, y, 20, 20, 20);
    }
  }

  // Lóbulo esquerdo branco [6..33] x [6..33]
  for (let y = 6; y <= 33; y += 1) {
    for (let x = 6; x <= 33; x += 1) {
      setPixel(x, y, 255, 255, 255);
    }
  }
  // Pescoço branco conectando os dois lóbulos [33..37] x [15..25]
  for (let y = 15; y <= 25; y += 1) {
    for (let x = 33; x <= 37; x += 1) {
      setPixel(x, y, 255, 255, 255);
    }
  }
  // Lóbulo direito branco [37..63] x [8..35]
  for (let y = 8; y <= 35; y += 1) {
    for (let x = 37; x <= 63; x += 1) {
      setPixel(x, y, 255, 255, 255);
    }
  }

  const leftBox = { x: 8, y: 8, width: 22, height: 22 };
  const rightBox = { x: 39, y: 10, width: 22, height: 22 };

  const leftResult = computeBubbleInteriorMask(
    rgba,
    width,
    height,
    leftBox,
    parseHexColor("#FFFFFF"),
    [rightBox],
  );
  const rightResult = computeBubbleInteriorMask(
    rgba,
    width,
    height,
    rightBox,
    parseHexColor("#FFFFFF"),
    [leftBox],
  );

  assert.ok(leftResult);
  assert.ok(rightResult);
  // Os retângulos de texto dos dois lóbulos unidos NÃO podem se sobrepor!
  assert.ok(
    leftResult.textRect.x + leftResult.textRect.width <= rightResult.textRect.x,
    `Esperado separação entre lóbulos: leftEnd=${leftResult.textRect.x + leftResult.textRect.width}, rightStart=${rightResult.textRect.x}`,
  );
});

test("resolveOverlappingLayouts elimina qualquer sobreposição entre caixas vizinhas", () => {
  const layouts = new Map<number, InpaintedBubbleLayout>([
    [
      0,
      {
        topPercent: 20,
        leftPercent: 10,
        widthPercent: 30,
        heightPercent: 20,
        inpainted: true,
      },
    ],
    [
      1,
      {
        topPercent: 22,
        leftPercent: 34,
        widthPercent: 25,
        heightPercent: 18,
        inpainted: true,
      },
    ],
  ]);

  resolveOverlappingLayouts(layouts);

  const a = layouts.get(0)!;
  const b = layouts.get(1)!;
  assert.ok(
    a.leftPercent + a.widthPercent <= b.leftPercent,
    `Caixas ainda sobrepostas: aRight=${a.leftPercent + a.widthPercent}, bLeft=${b.leftPercent}`,
  );
});

test("hyphenatePortugueseText hifeniza palavras longas em sílabas válidas e preserva curtas", () => {
  const sample = hyphenatePortugueseText("Nossas comunicações estão interceptadas!");
  // Palavras curtas não ganham hífen suave
  assert.equal(sample.startsWith("Nossas "), true);
  // Palavras longas recebem hífens suaves (\u00AD) nas fronteiras silábicas
  assert.equal(sample.includes("\u00AD"), true);
  assert.equal(sample.replace(/\u00AD/g, ""), "Nossas comunicações estão interceptadas!");
  assert.equal(
    hyphenatePortugueseText("INTERCEPTADAS.").replace(/\u00AD/g, "-"),
    "IN-TER-CEP-TA-DAS.",
  );
  assert.equal(
    hyphenatePortugueseText("PROFISSIONAL").replace(/\u00AD/g, "-"),
    "PRO-FIS-SIO-NAL",
  );
  assert.equal(computeComfortableMinFontPx(780), 12);
  assert.equal(computeComfortableMinFontPx(380), 10);
});

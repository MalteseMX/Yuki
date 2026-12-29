import { describe, expect, it } from 'vitest';
import { PALETTES, PALETTES_HIGH_CONTRAST, type AppPalette } from '../src/tokens/index.ts';

interface Rgba {
  r: number;
  g: number;
  b: number;
  a: number;
}

function parseColor(input: string): Rgba {
  const s = input.trim().toLowerCase();
  const hex = s.match(/^#([0-9a-f]{6})$/);
  if (hex) {
    const v = parseInt(hex[1], 16);
    return { r: (v >> 16) & 255, g: (v >> 8) & 255, b: v & 255, a: 1 };
  }
  const rgba = s.match(/^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)\s*(?:,\s*([\d.]+)\s*)?\)$/);
  if (rgba) {
    return {
      r: Number(rgba[1]),
      g: Number(rgba[2]),
      b: Number(rgba[3]),
      a: rgba[4] === undefined ? 1 : Number(rgba[4]),
    };
  }
  throw new Error(`Unsupported color: ${input}`);
}

function composite(fg: Rgba, bg: Rgba): Rgba {
  const a = fg.a;
  return {
    r: a * fg.r + (1 - a) * bg.r,
    g: a * fg.g + (1 - a) * bg.g,
    b: a * fg.b + (1 - a) * bg.b,
    a: 1,
  };
}

function channel(c: number): number {
  const v = c / 255;
  return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
}

function luminance(c: Rgba): number {
  return 0.2126 * channel(c.r) + 0.7152 * channel(c.g) + 0.0722 * channel(c.b);
}

function contrastRatio(fgHex: string, bgHex: string, baseHex = '#FFFFFF'): number {
  const base = parseColor(baseHex);
  const bg = composite(parseColor(bgHex), base);
  const fg = composite(parseColor(fgHex), bg);
  const la = luminance(fg);
  const lb = luminance(bg);
  const [hi, lo] = la >= lb ? [la, lb] : [lb, la];
  return (hi + 0.05) / (lo + 0.05);
}

function assertPaletteMeetsAA(label: string, p: AppPalette) {
  const checks: [string, string, string, string?][] = [
    ['text / cardSurface', p.text, p.cardSurface],
    ['text / canvasBase', p.text, p.canvasBase],
    ['textSecondary / cardSurface', p.textSecondary, p.cardSurface],
    ['textSecondary / canvasBase', p.textSecondary, p.canvasBase],
    ['textTertiary / cardSurface', p.textTertiary, p.cardSurface],
    ['textTertiary / canvasBase', p.textTertiary, p.canvasBase],
    ['accent / cardSurface', p.accent, p.cardSurface],
    ['accent / canvasBase', p.accent, p.canvasBase],
    ['accent / accentSoft on cardSurface', p.accent, p.accentSoft, p.cardSurface],
    ['danger / cardSurface', p.danger, p.cardSurface],
    ['danger / canvasBase', p.danger, p.canvasBase],
    ['success / cardSurface', p.success, p.cardSurface],
    ['warning / cardSurface', p.warning, p.cardSurface],
    ['purple / cardSurface', p.purple, p.cardSurface],
    ['textInverse / accentFill', p.textInverse, p.accentFill],
    ['textInverse / dangerFill', p.textInverse, p.dangerFill],
    ['textInverse / successFill', p.textInverse, p.successFill],
    ['textInverse / warningFill', p.textInverse, p.warningFill],
    ['textInverse / purpleFill', p.textInverse, p.purpleFill],
    ['bubbleMineText / bubbleMineBg', p.bubbleMineText, p.bubbleMineBg],
    ['bubblePeerText / bubblePeerBg', p.bubblePeerText, p.bubblePeerBg],
  ];

  for (const [name, fg, bg, base] of checks) {
    const ratio = contrastRatio(fg, bg, base ?? p.cardSurface);
    expect(ratio, `${label} ${name} (${fg} on ${bg})`).toBeGreaterThanOrEqual(4.5);
  }
}

describe('PALETTES WCAG AA contrast', () => {
  it('passes >= 4.5:1 for all standard light and dark pairs', () => {
    assertPaletteMeetsAA('light', PALETTES.light);
    assertPaletteMeetsAA('dark', PALETTES.dark);
  });

  it('passes >= 4.5:1 for all high-contrast light and dark pairs', () => {
    assertPaletteMeetsAA('light-hc', PALETTES_HIGH_CONTRAST.light);
    assertPaletteMeetsAA('dark-hc', PALETTES_HIGH_CONTRAST.dark);
  });
});

import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { packLanguages } from './packLanguages';
import { BRANDING, CONTENT } from './paths';
import { InvalidBrand, parseBrand, parseTokens, tokensCss } from './brand';

const CORE_TOKENS = resolve(__dirname, '../styles/tokens.css');
const CORE_LOCALES = resolve(__dirname, '../i18n/locales');

function json(path: string): Record<string, unknown> {
  return JSON.parse(readFileSync(path, 'utf-8'));
}

/** WCAG 2 contrast ratio of two #rrggbb colours. */
function contrast(a: string, b: string): number {
  const luminance = (hex: string) => {
    const [r, g, b] = [1, 3, 5].map((i) => {
      const c = parseInt(hex.slice(i, i + 2), 16) / 255;
      return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/** A core token's value, read from styles/tokens.css. */
function coreToken(name: string): string {
  const css = readFileSync(CORE_TOKENS, 'utf-8');
  const start = css.indexOf(':root {');
  const block = css.slice(start, css.indexOf('\n}', start));
  const value = block.match(new RegExp(`--${name}:\\s*(#[0-9a-fA-F]{6});`))?.[1];
  if (!value) throw new Error(`no --${name} in the core tokens`);
  return value;
}

describe('brand format v1 is strict', () => {
  // Inline, not the pack's files: these cases test the parser, and must hold
  // for any branding.
  const tokens = () => ({
    version: 1,
    light: { primary: '#0b57c9' },
    dark: { primary: '#8ab4f8' },
    fonts: { body: 'Sora' },
  });
  const brand = (): Record<string, unknown> => ({
    version: 1,
    logo: { light: 'logo-light.svg', dark: 'logo-dark.svg' },
    favicon: 'favicon.svg',
  });

  it('accepts valid tokens and a valid brand', () => {
    expect(() => parseTokens(tokens())).not.toThrow();
    expect(() => parseBrand(brand())).not.toThrow();
  });

  it.each<[string, (t: Record<string, Record<string, unknown>>) => void]>([
    ['a core-only token', (t) => (t.light.danger = '#ff0000')],
    ['CSS instead of a hex colour', (t) => (t.light.primary = 'red; } body { display: none')],
    ['a short hex colour', (t) => (t.dark.primary = '#fff')],
    ['a font name with a quote', (t) => (t.fonts.body = "Sora', serif")],
    ['an unknown font token', (t) => (t.fonts.mono = 'Courier')],
    ['another version', (t) => ((t as Record<string, unknown>).version = 2)],
  ])('refuses tokens with %s', (_, change) => {
    const t = tokens() as unknown as Record<string, Record<string, unknown>>;
    change(t);
    expect(() => parseTokens(t)).toThrow(InvalidBrand);
  });

  it.each<[string, (b: Record<string, unknown>) => void]>([
    ['a logo outside the branding folder', (b) => (b.logo = { light: '../frontend/catalog.json' })],
    ['a logo that is a URL', (b) => (b.logo = { light: 'https://example.com/logo.svg' })],
    ['a favicon that is no image', (b) => (b.favicon = 'favicon.html')],
    ['an unknown key', (b) => (b.script = 'x')],
  ])('refuses a brand with %s', (_, change) => {
    const b = brand();
    change(b);
    expect(() => parseBrand(b)).toThrow(InvalidBrand);
  });

  it('writes only the tokens it was given, under the core selectors', () => {
    const css = tokensCss(parseTokens({ version: 1, dark: { primary: '#123456' } }));
    expect(css).toBe(":root[data-theme='dark'] {\n  --primary: #123456;\n}\n");
  });

  it('puts a brand font in front of the core fallback stack', () => {
    const css = tokensCss(parseTokens({ version: 1, fonts: { body: 'Inter' } }));
    expect(css).toContain("--font-body: 'Inter', 'Segoe UI', system-ui");
  });
});

describe('the pack branding', () => {
  const tokens = parseTokens(json(resolve(BRANDING, 'tokens.json')));
  const brand = parseBrand(json(resolve(BRANDING, 'brand.json')));

  it('has every image brand.json names', () => {
    for (const file of [brand.logo?.light, brand.logo?.dark, brand.favicon]) {
      if (file) expect(existsSync(resolve(BRANDING, file)), file).toBe(true);
    }
  });

  it('has brand texts for exactly the declared languages (the login theme reads them)', () => {
    const langs = packLanguages(CONTENT);
    const dirs = readdirSync(resolve(BRANDING, 'locales'), { withFileTypes: true })
      .filter((d) => d.isDirectory())
      .map((d) => d.name);
    const undeclared = dirs
      .filter((d) => !langs.includes(d))
      .map((d) => `${d}/ is not a declared language`);
    const missing = langs
      .filter((l) => !existsSync(resolve(BRANDING, 'locales', l, 'brand.json')))
      .map((l) => `${l}/brand.json is missing`);
    expect([...undeclared, ...missing], `declared: ${langs.join(', ')}`).toEqual([]);
  });

  it('has the core keys in every brand text', () => {
    const problems: string[] = [];
    for (const lang of packLanguages(CONTENT)) {
      const file = resolve(BRANDING, 'locales', lang, 'brand.json');
      if (!existsSync(file)) continue;
      const core = Object.keys(json(resolve(CORE_LOCALES, lang, 'brand.json')));
      const pack = Object.keys(json(file));
      for (const key of core)
        if (!pack.includes(key)) problems.push(`${lang}/brand.json lacks ${key}`);
      for (const key of pack)
        if (!core.includes(key)) problems.push(`${lang}/brand.json has extra ${key}`);
    }
    expect(problems).toEqual([]);
  });

  // WCAG AA for text: 4.5:1. primary-ink is text on a primary button;
  // primary is link and accent text on the page surface.
  it('meets WCAG AA contrast in the light scheme', () => {
    const primary = tokens.light.primary ?? coreToken('primary');
    const ink = tokens.light['primary-ink'] ?? coreToken('primary-ink');
    expect(contrast(primary, ink)).toBeGreaterThanOrEqual(4.5);
    expect(contrast(primary, coreToken('surface'))).toBeGreaterThanOrEqual(4.5);
    expect(contrast(coreToken('muted'), coreToken('bg'))).toBeGreaterThanOrEqual(4.5);
  });

  // The SPA has no dark scheme; the mobile app still reads the dark primary pair.
  it('meets WCAG AA contrast between the dark primary and its ink', () => {
    const { primary, 'primary-ink': ink } = tokens.dark;
    if (primary && ink) expect(contrast(primary, ink)).toBeGreaterThanOrEqual(4.5);
  });
});

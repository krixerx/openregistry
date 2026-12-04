// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot } from 'react-dom/client';
import i18next, { type i18n as I18n } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import LanguageDetector from 'i18next-browser-languagedetector';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import LanguageSwitcher from '../components/LanguageSwitcher';
import { LANGUAGE_DETECTION, applyPackLanguages, visibleLanguages } from './languages';

const labels = { language: { label: 'Language', en: 'English', ar: 'العربية', es: 'Español' } };

function renderSwitcher(i18n: I18n): HTMLElement {
  const host = document.createElement('div');
  document.body.appendChild(host);
  act(() => {
    createRoot(host).render(
      <I18nextProvider i18n={i18n}>
        <LanguageSwitcher />
      </I18nextProvider>,
    );
  });
  return host;
}

async function instance(lng: string): Promise<I18n> {
  const i18n = i18next.createInstance();
  await i18n.init({
    lng,
    fallbackLng: 'en',
    supportedLngs: ['en', 'ar', 'es'],
    nonExplicitSupportedLngs: true,
    resources: {
      en: { translation: labels },
      ar: { translation: labels },
      es: { translation: labels },
    },
  });
  return i18n;
}

async function detectingInstance(): Promise<I18n> {
  const i18n = i18next.createInstance();
  await i18n.use(LanguageDetector).init({
    fallbackLng: 'en',
    supportedLngs: ['en', 'ar', 'es'],
    nonExplicitSupportedLngs: true,
    detection: LANGUAGE_DETECTION,
    resources: {
      en: { translation: labels },
      ar: { translation: labels },
      es: { translation: labels },
    },
  });
  return i18n;
}

function browserLanguages(...languages: string[]) {
  vi.spyOn(window.navigator, 'languages', 'get').mockReturnValue(languages);
}

beforeEach(() => {
  localStorage.clear();
});

afterEach(async () => {
  vi.restoreAllMocks();
  await applyPackLanguages(await instance('en'), ['en'], []);
  localStorage.clear();
  document.documentElement.lang = '';
  document.documentElement.dir = '';
});

describe('hidden languages', () => {
  it('drops the hidden languages and keeps the pack order', () => {
    expect(visibleLanguages(['en', 'ar', 'es'], ['ar'])).toEqual(['en', 'es']);
  });

  it('makes the next language the default when the first is hidden', () => {
    expect(visibleLanguages(['ar', 'en'], ['ar'])).toEqual(['en']);
  });

  it('keeps the pack languages when every one is hidden', () => {
    expect(visibleLanguages(['en'], ['en'])).toEqual(['en']);
  });

  it('sends a remembered hidden language to the pack default', async () => {
    const i18n = await instance('ar');
    localStorage.setItem('openregistry.lang', 'ar');
    const chosen = await applyPackLanguages(i18n, visibleLanguages(['en', 'ar', 'es'], ['ar']), []);
    expect(chosen).toBe('en');
    expect(document.documentElement.dir).toBe('ltr');
  });
});

describe('the portal language follows the pack', () => {
  it('lists the pack languages only, in the pack order', async () => {
    const i18n = await instance('en');
    await applyPackLanguages(i18n, ['en', 'es'], []);
    const host = renderSwitcher(i18n);
    const buttons = [...host.querySelectorAll('button')].map((b) => b.textContent);
    expect(buttons).toEqual(['English', 'Español']);
  });

  it('replaces a remembered language the pack does not offer with the default', async () => {
    const i18n = await instance('ar');
    localStorage.setItem('openregistry.lang', 'ar');
    document.documentElement.dir = 'rtl';
    const chosen = await applyPackLanguages(i18n, ['en', 'es'], []);
    expect(chosen).toBe('en');
    expect(i18n.resolvedLanguage).toBe('en');
    expect(document.documentElement.lang).toBe('en');
    expect(document.documentElement.dir).toBe('ltr');
    expect(localStorage.getItem('openregistry.lang')).toBe('en');
  });

  it('gives a browser preferring es-MX Spanish', async () => {
    const i18n = await instance('ar');
    const chosen = await applyPackLanguages(i18n, ['en', 'es'], ['fr-FR', 'es-MX']);
    expect(chosen).toBe('es');
    expect(document.documentElement.lang).toBe('es');
    expect(document.documentElement.dir).toBe('ltr');
  });

  it('starts a browser preferring an unsupported language in the pack default', async () => {
    const i18n = await instance('en');
    const chosen = await applyPackLanguages(i18n, ['es', 'en'], ['fr-FR']);
    expect(chosen).toBe('es');
    expect(i18n.resolvedLanguage).toBe('es');
    expect(document.documentElement.lang).toBe('es');
  });

  it('keeps a remembered language the pack offers', async () => {
    const i18n = await instance('en');
    localStorage.setItem('openregistry.lang', 'en');
    expect(await applyPackLanguages(i18n, ['es', 'en'], ['es'])).toBe('en');
  });

  it('uses the first listed language as the default', async () => {
    const i18n = await instance('ar');
    expect(await applyPackLanguages(i18n, ['es', 'en'], ['fr'])).toBe('es');
  });

  it('sets dir rtl only for Arabic', async () => {
    const i18n = await instance('ar');
    localStorage.setItem('openregistry.lang', 'ar');
    await applyPackLanguages(i18n, ['en', 'ar', 'es'], []);
    expect(document.documentElement.dir).toBe('rtl');
    localStorage.setItem('openregistry.lang', 'es');
    await applyPackLanguages(i18n, ['en', 'ar', 'es'], []);
    expect(document.documentElement.dir).toBe('ltr');
  });

  it('opens a pack of [es, en] in es for a browser with no core language', async () => {
    browserLanguages('pt-BR');
    const i18n = await detectingInstance();
    expect(localStorage.getItem('openregistry.lang')).toBeNull();
    expect(await applyPackLanguages(i18n, ['es', 'en'])).toBe('es');
    expect(i18n.resolvedLanguage).toBe('es');
    expect(localStorage.getItem('openregistry.lang')).toBe('es');
  });

  it('gives the pack default, not the browser language, when the remembered one is not offered', async () => {
    browserLanguages('es');
    localStorage.setItem('openregistry.lang', 'ar');
    const i18n = await detectingInstance();
    expect(await applyPackLanguages(i18n, ['en', 'es'])).toBe('en');
    expect(localStorage.getItem('openregistry.lang')).toBe('en');
  });

  it('remembers the language a user switches to', async () => {
    const i18n = await instance('en');
    await applyPackLanguages(i18n, ['en', 'es'], []);
    const host = renderSwitcher(i18n);
    await act(async () => {
      host.querySelectorAll('button')[1].click();
    });
    expect(localStorage.getItem('openregistry.lang')).toBe('es');
    expect(i18n.resolvedLanguage).toBe('es');
  });

  it('shows no switcher when the pack offers one language', async () => {
    const i18n = await instance('en');
    await applyPackLanguages(i18n, ['en'], []);
    expect(renderSwitcher(i18n).innerHTML).toBe('');
  });
});

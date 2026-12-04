// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import i18n from '../i18n';
import { keycloak } from './keycloak';
import SessionExpiryWarning, { clock } from './SessionExpiryWarning';

describe('SessionExpiryWarning', () => {
  let container: HTMLDivElement;
  let root: Root;
  const exp = (secondsFromNow: number) => Math.ceil(Date.now() / 1000) + secondsFromNow;

  beforeEach(() => {
    vi.useFakeTimers();
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
    keycloak.timeSkew = 0;
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
    vi.useRealTimers();
    keycloak.refreshTokenParsed = undefined;
  });

  async function draw() {
    await act(async () => {
      root.render(<SessionExpiryWarning onSignIn={vi.fn()} />);
    });
  }

  it('shows nothing while more than five minutes are left', async () => {
    keycloak.refreshTokenParsed = { exp: exp(1200) };
    await draw();
    expect(container.querySelector('.session-warning')).toBeNull();
  });

  it('counts down in the current language and renews on request', async () => {
    await i18n.changeLanguage('es');
    keycloak.refreshTokenParsed = { exp: exp(299) };
    const renew = vi.spyOn(keycloak, 'updateToken').mockImplementation(async () => {
      keycloak.refreshTokenParsed = { exp: exp(1800) };
      return true;
    });
    await draw();
    expect(container.textContent).toContain('4:59');
    expect(container.textContent).toContain('Continuar sesión');
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2000);
    });
    expect(container.textContent).toContain('4:57');
    const button = container.querySelector('button') as HTMLButtonElement;
    await act(async () => button.click());
    expect(renew).toHaveBeenCalled();
    expect(container.querySelector('.session-warning')).toBeNull();
    await i18n.changeLanguage('en');
  });

  it('formats the clock', () => {
    expect(clock(65)).toBe('1:05');
    expect(clock(-3)).toBe('0:00');
  });
});

import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { displayNameOf } from './displayName';
import { keycloak } from './keycloak';
import SessionExpiryWarning from './SessionExpiryWarning';

/**
 * Keeps the sign-in state. The portal also works without signing in (`check-sso`), so visitors see
 * the services first.
 */
interface AuthContextValue {
  authenticated: boolean;
  username: string;
  /** The account's given name, else the username. */
  displayName: string;
  realmRoles: string[];
  isApplicant: boolean;
  isCivilServant: boolean;
  /** The `statistics-viewer` role, which every civil servant has. */
  canViewStatistics: boolean;
  /** The `openregistry-admin` role. */
  canAdminister: boolean;
  login: () => void;
  register: () => void;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside <AuthProvider>');
  }
  return ctx;
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const { t, i18n } = useTranslation('components');
  const [ready, setReady] = useState(false);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    // StrictMode runs effects twice in development, and a second init throws.
    if (keycloak.didInitialize) {
      setReady(true);
      return;
    }
    keycloak
      .init({
        onLoad: 'check-sso',
        pkceMethod: 'S256',
        checkLoginIframe: false,
      })
      .then(() => {
        // The sign-up link of the MCP sidecar. It cannot lead to Keycloak directly, because only
        // keycloak-js holds the PKCE verifier.
        const wantsRegister =
          new URLSearchParams(window.location.search).get('auth') === 'register';
        if (wantsRegister && !keycloak.authenticated) {
          void keycloak.register({ redirectUri: window.location.origin + '/' });
          return;
        }
        setReady(true);
      })
      .catch((e) => {
        console.warn('Keycloak init failed', e);
        setFailed(true);
      });
  }, []);

  if (failed) {
    return (
      <div className="card">
        <h1 className="card-title">{t('auth.loginFailed')}</h1>
      </div>
    );
  }

  if (!ready) {
    return (
      <div className="card">
        <p className="muted">{t('common:feedback.loading')}</p>
      </div>
    );
  }

  const authenticated = keycloak.authenticated === true;
  const token = keycloak.tokenParsed as
    | {
        preferred_username?: string;
        given_name?: string;
        name?: string;
        sub?: string;
        realm_access?: { roles?: string[] };
      }
    | undefined;

  const username = authenticated ? (token?.preferred_username ?? token?.sub ?? 'unknown') : '';
  const displayName = authenticated ? displayNameOf(token, username) : '';
  const realmRoles = authenticated ? (token?.realm_access?.roles ?? []) : [];
  const isCivilServant = realmRoles.includes('civil-servant');
  const isApplicant = realmRoles.includes('applicant');
  const canViewStatistics = realmRoles.includes('statistics-viewer');
  const canAdminister = realmRoles.includes('openregistry-admin');

  // Keycloak shows its pages in this language when the realm supports it.
  const uiLocale = i18n.resolvedLanguage ?? i18n.language;
  const login = () => {
    keycloak.login({ redirectUri: window.location.href, locale: uiLocale });
  };
  const register = () => {
    keycloak.register({ redirectUri: window.location.href, locale: uiLocale });
  };
  const logout = () => {
    keycloak.logout({ redirectUri: window.location.origin });
  };

  return (
    <AuthContext.Provider
      value={{
        authenticated,
        username,
        displayName,
        realmRoles,
        isApplicant,
        isCivilServant,
        canViewStatistics,
        canAdminister,
        login,
        register,
        logout,
      }}
    >
      {children}
      {authenticated && <SessionExpiryWarning onSignIn={login} />}
    </AuthContext.Provider>
  );
}

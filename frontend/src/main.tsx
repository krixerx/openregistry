import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter, Routes, Route } from 'react-router';
import App from './App';
import { AuthProvider } from './auth/AuthProvider';
import { NotificationsProvider } from './notifications/NotificationsProvider';
import LanguageSwitcher from './components/LanguageSwitcher';
import PublicFrame from './components/PublicFrame';
import ConsentPage from './pages/ConsentPage';
import InvoicePage from './pages/InvoicePage';
import PayPage from './pages/PayPage';
import MockBankPage from './pages/MockBankPage';
import VerifyPage from './pages/VerifyPage';
import i18n from './i18n';
import { applyPackLanguages, visibleLanguages } from './i18n/languages';
import { loadBrand } from './pack/brand';
import { loadPack } from './pack/catalog';
import './styles/tokens.css';
import './styles/base.css';
import './styles/shell.css';
import './styles/landing.css';
import './styles/cases.css';
import './styles/forms.css';
import './styles/backoffice.css';
import './styles/public.css';

/** For the demo bank, which is not a part of the portal: only the language switch. */
function Standalone({ children }: { children: React.ReactNode }) {
  return (
    <>
      <div className="standalone-lang">
        <LanguageSwitcher />
      </div>
      {children}
    </>
  );
}

/**
 * Outside AuthProvider are the pages opened from a link, whose token is the credential
 * (docs/security.md rule 3), and the demo bank.
 */
const root = ReactDOM.createRoot(document.getElementById('root')!);

/**
 * Before the first render, so no text key and no default colour shows. Neither loader throws; the
 * portal then starts with its own texts and look.
 */
async function start(): Promise<void> {
  const languages = await loadPack(i18n);
  await applyPackLanguages(i18n, visibleLanguages(languages));
  await loadBrand(i18n, languages);
}

void start().then(() =>
  root.render(
    <React.StrictMode>
      <BrowserRouter>
        <Routes>
          <Route
            path="/consent/:purpose/:token"
            element={
              <PublicFrame>
                <ConsentPage />
              </PublicFrame>
            }
          />
          <Route
            path="/pay/:token"
            element={
              <PublicFrame>
                <PayPage />
              </PublicFrame>
            }
          />
          <Route
            path="/invoice/:token"
            element={
              <PublicFrame>
                <InvoicePage />
              </PublicFrame>
            }
          />
          <Route
            path="/verify/:token"
            element={
              <PublicFrame>
                <VerifyPage />
              </PublicFrame>
            }
          />
          <Route
            path="/mock-bank/:sessionId"
            element={
              <Standalone>
                <MockBankPage />
              </Standalone>
            }
          />
          <Route
            path="*"
            element={
              <AuthProvider>
                <NotificationsProvider>
                  <App />
                </NotificationsProvider>
              </AuthProvider>
            }
          />
        </Routes>
      </BrowserRouter>
    </React.StrictMode>,
  ),
);

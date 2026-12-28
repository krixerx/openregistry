import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import BrandMark from './BrandMark';
import OfficialBanner from './OfficialBanner';
import LanguageSwitcher from './LanguageSwitcher';
import SiteFooter from './SiteFooter';

/**
 * The frame of the pages opened from an email link or a QR code, without signing in. It has no
 * navigation, because the link opens this one page only.
 */
export default function PublicFrame({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  return (
    <div className="app app-public">
      <OfficialBanner />
      <header className="app-header">
        <div className="shell-wrap">
          <div className="app-bar">
            <span className="brand">
              <BrandMark />
              <span className="brand-text">
                <span className="brand-name">{t('brand:name')}</span>
                <span className="brand-sub">{t('brand:sub')}</span>
              </span>
            </span>
            <div className="app-bar-end">
              <LanguageSwitcher />
            </div>
          </div>
        </div>
      </header>
      <main className="app-main" id="main">
        {children}
      </main>
      <SiteFooter />
    </div>
  );
}

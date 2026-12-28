import { useTranslation } from 'react-i18next';
import { offeredLanguages, rememberLanguage } from '../i18n/languages';

/**
 * Buttons for the offered languages. A switch also sets `<html dir>`, which the logical CSS
 * properties follow.
 */
export default function LanguageSwitcher() {
  const { t, i18n } = useTranslation();
  const current = i18n.resolvedLanguage ?? 'en';
  const languages = offeredLanguages();
  if (languages.length < 2) return null;

  return (
    <span className="lang-switch" role="group" aria-label={t('language.label')}>
      {languages.map((lang) => (
        <button
          key={lang}
          type="button"
          className={`lang-switch-btn${current === lang ? ' active' : ''}`}
          // Each name is in its own language.
          lang={lang}
          onClick={() => {
            rememberLanguage(lang);
            void i18n.changeLanguage(lang);
          }}
          aria-pressed={current === lang}
        >
          {t(`language.${lang}`)}
        </button>
      ))}
    </span>
  );
}

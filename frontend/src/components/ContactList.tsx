import { useTranslation } from 'react-i18next';
import type { Contact } from '../api/personsApi';

/** Read-only list of a person's contacts: kind, value, relation, the other person's name and the primary mark. */
export default function ContactList({ contacts }: { contacts: Contact[] }) {
  const { t } = useTranslation('persons');
  if (contacts.length === 0) return <p className="muted">{t('contacts.none')}</p>;
  return (
    <ul className="contact-list">
      {contacts.map((c, i) => (
        <li key={`${c.kind}:${c.value}:${i}`}>
          <strong>{t(`kind.${c.kind}`)}</strong> <bdi>{c.value}</bdi>
          <span className="muted">
            {' '}
            · {t(`relation.${c.relation}`)}
            {c.name ? ` · ${c.name}` : ''}
            {c.primary ? ` · ${t('contacts.primary')}` : ''}
          </span>
        </li>
      ))}
    </ul>
  );
}

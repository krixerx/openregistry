import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { FormProps } from './types';
import SchemaForm from './schema/SchemaForm';
import { readCamundaForm } from './schema/camundaForm';
import { InvalidDefinition, type FormDefinition } from './schema/definition';
import { ApiError } from '../api/apiError';
import { failureText } from '../i18n/errorText';

type Loaded =
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'invalid'; formId: string }
  | { state: 'failed'; cause: unknown }
  | { state: 'ready'; definition: FormDefinition; key: string };

/**
 * Loads a `.form` with `load`, adds its texts to i18next under the form's name, and draws it.
 * `load` must stay the same between renders. A new `reloadKey` reads a read-only form again.
 */
export default function DeployedForm({
  load,
  formId,
  reloadKey,
  ...props
}: FormProps & {
  load: () => Promise<unknown>;
  /** The form the task names; without it the form's own id counts. */
  formId?: string;
  reloadKey?: string;
}) {
  const { t, i18n } = useTranslation('common');
  const [loaded, setLoaded] = useState<Loaded>({ state: 'loading' });

  useEffect(() => {
    let cancelled = false;
    setLoaded((shown) =>
      shown.state === 'ready' && reloadKey !== undefined ? shown : { state: 'loading' },
    );
    load()
      .then((raw) => {
        if (cancelled) return;
        const id = formId ?? String((raw as { id?: unknown } | null)?.id ?? '');
        try {
          const { definition, texts } = readCamundaForm(raw, id);
          for (const [lang, bundle] of Object.entries(texts)) {
            i18n.addResourceBundle(lang, definition.i18n, bundle, true, true);
          }
          setLoaded({ state: 'ready', definition, key: reloadKey ?? '' });
        } catch (e) {
          if (!(e instanceof InvalidDefinition)) throw e;
          console.warn('Invalid form definition', id, e);
          setLoaded({ state: 'invalid', formId: id });
        }
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (e instanceof ApiError && e.httpStatus === 404) {
          setLoaded({ state: 'missing' });
          return;
        }
        console.warn('Form not loaded', formId, e);
        setLoaded({ state: 'failed', cause: e });
      });
    return () => {
      cancelled = true;
    };
  }, [load, formId, i18n, reloadKey]);

  if (loaded.state === 'ready') {
    return <SchemaForm key={loaded.key} definition={loaded.definition} {...props} />;
  }
  if (loaded.state === 'loading') return <p className="muted">{t('schemaForm.loading')}</p>;
  if (loaded.state === 'invalid') {
    return <p className="form-error">{t('schemaForm.invalid', { formId: loaded.formId })}</p>;
  }
  if (loaded.state === 'failed') {
    return (
      <p className="form-error">{failureText(t, { action: 'loadForm', cause: loaded.cause })}</p>
    );
  }
  return <p className="form-error">{t('schemaForm.missing')}</p>;
}

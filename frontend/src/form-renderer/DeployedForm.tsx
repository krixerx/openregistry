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
 * Draws a Camunda form deployed with the process: `load` fetches the `.form`
 * JSON (the engine for an open task, the backend for a finished case), its
 * texts become the i18next namespace named after the form, and SchemaForm
 * draws it. `load` must be stable across renders, or the form loads again.
 * A read-only form may give `reloadKey`: when it changes the form is read and
 * filled afresh, and the shown one stays until then.
 */
export default function DeployedForm({
  load,
  formId,
  reloadKey,
  ...props
}: FormProps & {
  load: () => Promise<unknown>;
  /** The form the task names; when absent, the form's own id is taken. */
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

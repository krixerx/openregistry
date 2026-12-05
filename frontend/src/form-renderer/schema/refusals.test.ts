import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition } from './definition';

type Raw = Record<string, unknown>;

function raw(): Raw {
  return {
    version: 1,
    form: 'refusals',
    process: 'p',
    i18n: 'refusals',
    intro: { edit: 'i.edit', readOnly: 'i.ro' },
    layout: {
      type: 'tabs',
      sections: [{ id: 'main', title: 'tabs.main', fields: ['a', 'b'] }],
    },
    fields: [
      { name: 'a', label: 'f.a', type: 'text', requiredMessage: 'e.a' },
      { name: 'b', label: 'f.b', type: 'text' },
    ],
    actions: [
      { id: 'print', label: 'a.print', kind: 'print' },
      {
        id: 'submit',
        label: 'a.submit',
        workingLabel: 'a.working',
        complete: { a: { field: 'a', type: 'String' } },
      },
    ],
    printDocument: {
      header: { title: 'h.title', logoLeft: 'logo.png' },
      sections: [{ title: 's.one', rows: [{ cells: [{ value: 'a', caption: 'c.a' }] }] }],
    },
  };
}

const fields = (r: Raw) => r.fields as Raw[];
const header = (r: Raw) => (r.printDocument as { header: Raw }).header;

describe('definitions refused at parse time', () => {
  it('accepts the baseline', () => {
    expect(() => parseDefinition(raw(), 'refusals')).not.toThrow();
  });

  it('refuses actionsWhenComplete when the completing action completes a revealed field', () => {
    const r = raw();
    fields(r)[1].revealedBy = 'submit';
    (r.layout as { sections: Raw[] }).sections[0].fields = ['a'];
    (r.actions as { complete: Raw }[])[1].complete.b = { field: 'b', type: 'String' };
    expect(() => parseDefinition(r, 'refusals')).not.toThrow();
    r.actionsWhenComplete = true;
    expect(() => parseDefinition(r, 'refusals')).toThrow(/completes a field revealed/);
  });

  it.each<[string, (r: Raw) => void]>([
    ['a completeness with an unknown key', (r) => (r.completeness = { incomplete: 'x', no: 'y' })],
    [
      'a completeness whose value is no key',
      (r) => (r.completeness = { incomplete: 'two words', complete: 'c' }),
    ],
    [
      'a titleWhen that is no list',
      (r) => ((r.layout as { sections: Raw[] }).sections[0].titleWhen = 'x'),
    ],
    [
      'a titleWhen entry without a title',
      (r) =>
        ((r.layout as { sections: Raw[] }).sections[0].titleWhen = [
          { when: { field: 'a', in: ['x'] } },
        ]),
    ],
    [
      'a titleWhen entry with an unknown key',
      (r) =>
        ((r.layout as { sections: Raw[] }).sections[0].titleWhen = [
          { when: { field: 'a', in: ['x'] }, title: 't.x', extra: 1 },
        ]),
    ],
    ['a logoLeft with a path', (r) => (header(r).logoLeft = '../logo.png')],
    ['a logoLeft with a URL', (r) => (header(r).logoLeft = 'https://x.test/logo.png')],
    ['a logoLeft that is no image', (r) => (header(r).logoLeft = 'logo.exe')],
  ])('refuses %s', (_name, mutate) => {
    const r = raw();
    mutate(r);
    expect(() => parseDefinition(r, 'refusals')).toThrow(InvalidDefinition);
  });
});

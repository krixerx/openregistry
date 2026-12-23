import { describe, expect, it } from 'vitest';
import { readCamundaForm } from '../form-renderer/schema/camundaForm';
import {
  certificateNameProblems,
  formRefProblems,
  formTextProblems,
  namespaceProblems,
  packForm,
  ruleProblems,
  textKeys,
  uploadProblems,
} from './packForms';

const task = (attributes: string) =>
  `<bpmn:definitions><bpmn:process id="p"><bpmn:userTask id="Task_A" ${attributes} /></bpmn:process></bpmn:definitions>`;
const BOUND = 'camunda:formRef="apply" camunda:formRefBinding="deployment"';

describe('formRefProblems', () => {
  it('accepts a deployment-bound ref to a form of the folder', () => {
    expect(formRefProblems('svc', [task(BOUND)], new Set(['apply']))).toEqual([]);
  });

  it('names a ref without its form file', () => {
    expect(formRefProblems('svc', [task(BOUND)], new Set())).toEqual([
      'svc Task_A: no apply.form in the folder',
    ]);
  });

  it('refuses a form key, a missing ref and another binding', () => {
    expect(
      formRefProblems('svc', [task('camunda:formKey="react:apply"')], new Set(['apply'])),
    ).toEqual([
      'svc Task_A: uses camunda:formKey',
      'svc Task_A: has no camunda:formRef',
      'svc: apply.form is named by no user task',
    ]);
    expect(
      formRefProblems(
        'svc',
        [task('camunda:formRef="apply" camunda:formRefBinding="latest"')],
        new Set(['apply']),
      ),
    ).toEqual(['svc Task_A: formRefBinding is not deployment']);
  });
});

describe('certificateNameProblems', () => {
  const model = (url: string) =>
    `<bpmn:process id="landRegistration" name="x"><camunda:inputParameter name="url">${url}</camunda:inputParameter></bpmn:process>`;
  const issuing = model('${registryBaseUrl}/rpc/issue_certificate');

  it('names the missing text of a service that issues a certificate', () => {
    expect(certificateNameProblems([issuing], 'es', new Set(['services.x.summary']))).toEqual([
      'es/catalog.json lacks certificates.landRegistration',
    ]);
  });

  it('accepts a named certificate and a service without one', () => {
    const keys = new Set(['certificates.landRegistration']);
    expect(certificateNameProblems([issuing], 'en', keys)).toEqual([]);
    expect(
      certificateNameProblems([model('${registryBaseUrl}/rpc/list_x')], 'en', new Set()),
    ).toEqual([]);
  });
});

describe('namespaceProblems', () => {
  it('refuses a core namespace and a form id two services share', () => {
    expect(
      namespaceProblems(
        [
          ['a', 'apply'],
          ['a', 'common'],
          ['b', 'apply'],
        ],
        new Set(['common']),
      ),
    ).toEqual([
      'a: form id common is a core text namespace',
      'b: form id apply is also a form of a',
    ]);
  });
});

describe('formTextProblems', () => {
  const core = () => new Set(['actions.submit']);

  it('names a key missing in one language', () => {
    expect(
      formTextProblems(
        'owner-vehicle',
        { en: { fields: { age: { label: 'Age' } } }, es: { fields: {} } },
        [],
        ['en', 'es'],
        core,
      ),
    ).toEqual(['owner-vehicle: es lacks fields.age.label']);
  });

  it('names a used key no language has, and a missing core key', () => {
    expect(
      formTextProblems('f', { en: {} }, ['fields.age.hint', 'common:actions.cancel'], ['en'], core),
    ).toEqual([
      'f: en has no text for f:fields.age.hint',
      'f: en has no text for common:actions.cancel',
    ]);
  });

  it('refuses texts of an undeclared language and a declared language without texts', () => {
    expect(formTextProblems('f', { en: {}, ar: {} }, [], ['en', 'es'], core)).toEqual([
      'f: texts for undeclared language ar',
      'f: no es texts',
    ]);
  });

  it('compares plural forms by their base key', () => {
    expect(
      formTextProblems(
        'f',
        { en: { n_one: '1', n_other: 'n' }, es: { n_one: '1', n_many: 'n', n_other: 'n' } },
        ['n'],
        ['en', 'es'],
        core,
      ),
    ).toEqual([]);
  });
});

describe('ruleProblems and uploadProblems', () => {
  const ownerVehicle = () => readCamundaForm(packForm('owner-vehicle'), 'owner-vehicle').definition;
  const businessDetails = () =>
    readCamundaForm(packForm('business-details'), 'business-details').definition;

  it('names a rule without an engine if on its field', () => {
    const d = ownerVehicle();
    d.rules = [{ when: { field: 'age', empty: true }, field: 'age', required: true, message: 'm' }];
    expect(ruleProblems(d, { allOf: [] })).toEqual([
      'owner-vehicle: rule on age has no engine if/then',
    ]);
    expect(ruleProblems(d)).toEqual(['owner-vehicle: rules but no engine value schema']);
    expect(ruleProblems(d, { allOf: [{ if: {}, then: { required: ['age'] } }] })).toEqual([]);
  });

  it('names an upload under a category applicants may not use', () => {
    expect(uploadProblems(businessDetails(), ['applicant-id-document'])).toEqual([
      'business-details: pendingAoaDocument uploads under founder-articles-of-association',
    ]);
    expect(textKeys(businessDetails()).length).toBeGreaterThan(0);
  });
});

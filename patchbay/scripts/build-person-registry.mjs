// Builds the person-find, person-create and person-update integrations in a fresh Patchbay 0.1.0
// through its admin API, from the person registry's PostgREST Swagger (GET / with a persons_api token).
// Usage: node build-person-registry.mjs <baseUrl> <user:password> <person-registry swagger.json> [publish]
import fs from 'node:fs';
const [base, login, swagger, publish] = process.argv.slice(2);
const auth = 'Basic ' + Buffer.from(login).toString('base64');
async function call(method, path, body) {
  const r = await fetch(base + path, { method, headers: { Authorization: auth, ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const t = await r.text();
  if (!r.ok) throw new Error(`${method} ${path} -> ${r.status} ${t}`);
  return t ? JSON.parse(t) : null;
}
const f = (id, name, type, required, extra = {}) => ({ id, name, type, required, ...extra });
const contacts = (p, required) => f(p, 'contacts', 'list', required, { items: { id: `${p}-item`, name: 'item', type: 'object', required: false, fields: [
  f(`${p}-kind`, 'kind', 'text', true), f(`${p}-value`, 'value', 'text', true), f(`${p}-relation`, 'relation', 'text', true),
  f(`${p}-name`, 'name', 'text', false), f(`${p}-primary`, 'primary', 'boolean', false)] } });
const defs = [
  { id: 'person-find', name: 'Person find (v1)', fields: [f('pf-code', 'personalCode', 'text', true)] },
  { id: 'person', name: 'Person (v1)', fields: [
    f('p-id', 'id', 'text', false), f('p-code', 'personalCode', 'text', false), f('p-given', 'givenName', 'text', false),
    f('p-family', 'familyName', 'text', false), contacts('pc', false)] },
  { id: 'person-create', name: 'Person create (v1)', fields: [
    f('pcr-code', 'personalCode', 'text', true), f('pcr-given', 'givenName', 'text', true), f('pcr-family', 'familyName', 'text', true),
    contacts('pcrc', true), f('pcr-acting', 'actingUser', 'text', true)] },
  { id: 'person-update', name: 'Person update (v1)', fields: [
    f('pu-id', 'id', 'text', true), f('pu-given', 'givenName', 'text', true), f('pu-family', 'familyName', 'text', true),
    contacts('puc', true), f('pu-acting', 'actingUser', 'text', true)] },
];
const contactLinks = (p) => ['kind', 'value', 'relation', 'name', 'primary'].map((k) => [`${p}-${k}`, `body.contacts[].${k}`]);
const response = [
  ['id', 'p-id'], ['personal_code', 'p-code'], ['given_name', 'p-given'], ['family_name', 'p-family'], ['contacts[]', 'pc'],
  ...['kind', 'value', 'relation', 'name', 'primary'].map((k) => [`contacts[].${k}`, `pc-${k}`]),
];
await call('POST', '/admin/api/contracts', { name: 'person-registry', content: fs.readFileSync(swagger, 'utf8') });
for (const d of defs) await call('PUT', '/admin/api/definitions/' + d.id, d);
const integrations = [
  { slug: 'person-find', input: 'person-find', op: 'POST /rpc/find_person', request: [['pf-code', 'body.personal_code']] },
  { slug: 'person-create', input: 'person-create', op: 'POST /rpc/create_person', request: [
    ['pcr-code', 'body.personal_code'], ['pcr-given', 'body.given_name'], ['pcr-family', 'body.family_name'],
    ['pcrc', 'body.contacts[]'], ...contactLinks('pcrc'), ['pcr-acting', 'body.acting_user']] },
  { slug: 'person-update', input: 'person-update', op: 'POST /rpc/update_person', request: [
    ['pu-id', 'body.person_id'], ['pu-given', 'body.given_name'], ['pu-family', 'body.family_name'],
    ['puc', 'body.contacts[]'], ...contactLinks('puc'), ['pu-acting', 'body.acting_user']] },
];
for (const i of integrations) {
  await call('POST', '/admin/api/integrations', { name: i.slug });
  await call('PUT', `/admin/api/integrations/${i.slug}/payloads`, { input: i.input, output: 'person' });
  await call('PUT', `/admin/api/integrations/${i.slug}/operation`, { contract: 'person-registry', operationId: i.op });
  await call('PUT', `/admin/api/integrations/${i.slug}/links`, {
    request: i.request.map(([from, to]) => ({ from, to })), response: response.map(([from, to]) => ({ from, to })) });
  await call('PUT', `/admin/api/integrations/${i.slug}/settings`, { auth: { type: 'bearer' } });
  if (publish === 'publish') console.log(i.slug, JSON.stringify(await call('POST', `/admin/api/integrations/${i.slug}/publish`)));
}
console.log('built');

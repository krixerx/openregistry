import { expect, test } from '@playwright/test';
import { backofficeURL } from './portals';

/** The engine has no public route: the backend's /api is the only gateway to it. */
test('the public ingress answers the engine paths with 404', async ({ request }) => {
  for (const path of [
    '/engine-rest/process-definition',
    '/engine-rest/task',
    '/engine-rest//task',
    '/engine-rest%2Ftask',
    '/camunda/app/cockpit/',
  ]) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(404);
    expect(await response.text(), path).not.toContain('<div id="root">');
  }
});

test('the back-office ingress answers the engine paths with 404', async ({ playwright }) => {
  const base = backofficeURL();
  test.skip(!base, 'the back office is internal: set E2E_BACKOFFICE_URL');
  const request = await playwright.request.newContext({ baseURL: base });
  for (const path of ['/engine-rest/incident', '/engine-rest//incident', '/camunda/app/cockpit/']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(404);
    expect(await response.text(), path).not.toContain('<div id="root">');
  }
  await request.dispose();
});

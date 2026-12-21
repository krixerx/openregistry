import { expect, test } from '@playwright/test';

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

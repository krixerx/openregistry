import { expect, test } from '@playwright/test';

/**
 * The citizen API's published description: Swagger UI loads under the ingress CSP, signs a
 * person in with authorization code + PKCE, and calls a JWT endpoint as them.
 */
test('Swagger UI signs in and calls the citizen API', async ({ page, context }) => {
  const violations: string[] = [];
  page.on('console', (msg) => {
    if (msg.type() === 'error' && /Content.Security.Policy/i.test(msg.text())) violations.push(msg.text());
  });

  await page.goto('/api/public/docs/index.html');
  await expect(page.getByRole('heading', { name: /OpenRegistry citizen API/ })).toBeVisible();

  await page.locator('button.authorize').first().click();
  const popupPromise = context.waitForEvent('page');
  await page.locator('.auth-container button.authorize').first().click();
  const popup = await popupPromise;
  await popup.locator('#username').fill('bart');
  await popup.locator('#password').fill('bart');
  await popup.locator('#kc-login').click();
  // The popup may close before a close listener added now would hear it; the result is what counts.
  await expect(page.getByRole('button', { name: 'Remove authorization' })).toBeVisible({ timeout: 15_000 });
  await page.getByRole('button', { name: 'Close', exact: true }).click();

  const operation = page.locator('#operations-tasks-tasks, .opblock-get:has([data-path="/api/tasks"])').first();
  await operation.locator('.opblock-summary').click();
  await operation.getByRole('button', { name: 'Try it out' }).click();
  await operation.getByRole('button', { name: 'Execute' }).click();
  await expect(operation.locator('.live-responses-table tr.response .response-col_status')).toHaveText('200');

  expect(violations).toEqual([]);
});

test('the description is public and names no staff or internal path', async ({ request }) => {
  const response = await request.get('/api/public/docs/openapi.json');
  expect(response.status()).toBe(200);
  const paths = Object.keys((await response.json()).paths as Record<string, unknown>);
  expect(paths).toContain('/api/tasks');
  for (const path of paths) {
    expect(path).not.toMatch(/^\/api\/(internal|backoffice|admin|review|statistics)/);
  }
});

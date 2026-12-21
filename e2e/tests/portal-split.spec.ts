import { expect, test, type Page } from '@playwright/test';
import { backofficeURL, isLocalUrl } from './portals';

/**
 * Staff work in the back office; in the citizen portal they are only the applicant they also are.
 * The citizen portal's ingress does not route the staff APIs at all.
 */
async function logIn(page: Page, user: string) {
  await page.goto('/');
  await page.getByRole('button', { name: 'Log in' }).first().click();
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.locator('.app-user-name')).toHaveText(user);
}

test.describe('Portal split', () => {
  test.beforeEach(() => {
    test.skip(!backofficeURL(), 'set E2E_BACKOFFICE_URL, or run against a local stack');
  });

  test('the citizen portal refuses the staff APIs', async ({ request }) => {
    for (const path of ['/api/statistics', '/api/backoffice/persons', '/api/review/cases', '/api/admin/assignment']) {
      const response = await request.get(path, { headers: { 'X-Backoffice-Ingress': 'forged' } });
      expect(response.status(), path).toBe(404);
    }
  });

  test('a civil servant at the citizen portal works as an applicant', async ({ page }) => {
    await logIn(page, 'homer');
    await expect(page.getByRole('link', { name: 'My cases' }).first()).toBeVisible();
    await expect(page.locator('.form-error')).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Tasks' })).toHaveCount(0);
  });

  test('an account that is no applicant is told to use a citizen account', async ({ page }) => {
    await logIn(page, 'admin');
    await expect(page.locator('.form-error')).toHaveText(
      'This account cannot apply for services. Log in with a citizen account.',
    );
  });

  test('an applicant at the back office is sent to the citizen portal', async ({ browser }) => {
    const ctx = await browser.newContext({ baseURL: backofficeURL() });
    const page = await ctx.newPage();
    await logIn(page, 'bart');
    await expect(page.locator('.form-error')).toHaveText(
      'This account has no access to the back office. Use the citizen portal to apply for a service.',
    );
    await ctx.close();
  });

  test('a civil servant works in the back office', async ({ browser }) => {
    const ctx = await browser.newContext({ baseURL: backofficeURL() });
    const page = await ctx.newPage();
    await logIn(page, 'homer');
    await expect(page.getByRole('link', { name: 'Tasks' }).first()).toBeVisible();
    await page.goto('/persons');
    await page.getByLabel('Personal code').fill('39001010001');
    const searched = page.waitForResponse((r) => r.url().includes('/api/backoffice/persons'));
    await page.getByRole('button', { name: 'Search' }).click();
    expect((await searched).status()).toBe(200);
    const incidents = page.waitForResponse((r) => r.url().endsWith('/api/backoffice/incidents'));
    await page.goto('/incidents');
    expect((await incidents).status()).toBe(200);
    await expect(page.locator('.form-error')).toHaveCount(0);
    await ctx.close();
  });
});

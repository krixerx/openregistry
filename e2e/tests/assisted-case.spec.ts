import { expect, test, type Browser, type Page } from '@playwright/test';
import { backofficeURL, isLocalUrl } from './portals';

const vin = 'WP0AB2A91KS123456';
const minimalPdf = Buffer.from(
  '%PDF-1.1\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n' +
    '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%' +
    '%EOF',
);
const bartCode = '39001010001';

async function logIn(page: Page, user: string) {
  await page.goto('/');
  await page.getByRole('button', { name: /^(Log in|Sign in)$/ }).first().click();
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.locator('.app-user-name')).toHaveText(user);
}

async function signedIn(browser: Browser, user: string) {
  const ctx = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const page = await ctx.newPage();
  await logIn(page, user);
  return { ctx, page };
}

/** Starts an assisted vehicle case; answers the task page's URL and the case reference the worklist shows. */
async function startVehicleCase(page: Page, code: string): Promise<{ url: string; caseRef: string }> {
  await page.goto('/start');
  await page.getByLabel('Service').selectOption('vehicleRegistration');
  await page.getByLabel('Personal code').fill(code);
  await page.getByRole('button', { name: 'Find person' }).click();
  await expect(page.locator('.contact-list')).toBeVisible();
  const started = page.waitForResponse(
    (r) => r.url().includes('/api/') && r.request().method() === 'POST' && r.url().endsWith('/api/backoffice/cases'),
  );
  await page.getByRole('button', { name: 'Start case' }).click();
  const response = await started;
  expect(response.status()).toBeLessThan(300);
  const { processInstanceId } = (await response.json()) as { processInstanceId: string };
  await page.waitForURL(/\/tasks\//);
  return { url: page.url(), caseRef: `CASE-${processInstanceId.slice(0, 8)}` };
}

async function submitOwnerForm(page: Page, button: 'Confirm' | 'Resubmit') {
  await page.getByLabel('Age', { exact: true }).fill('30');
  if (button === 'Confirm') {
    await page.locator('input[type="file"]').setInputFiles({
      name: 'id.pdf',
      mimeType: 'application/pdf',
      buffer: minimalPdf,
    });
    await expect(page.getByText('id.pdf')).toBeVisible();
    await page.getByLabel('Vehicle (from registry)').selectOption(vin);
  }
  const completed = page.waitForResponse(
    (r) => /\/api\/forms\/tasks\/[^/]+$/.test(r.url()) && r.request().method() === 'POST',
  );
  await page.getByRole('button', { name: button }).click();
  const response = await completed;
  expect(response.status()).toBeLessThan(300);
}

// The worklist finds the case by its reference: a vehicle application, its owner's name
// included, lives in the case record and not in the case list's data.
async function sendBack(page: Page, caseRef: string, reason: string): Promise<void> {
  const sendBackButton = page.getByRole('button', { name: 'Send back…' });
  await expect(async () => {
    await page.goto('/');
    const row = page.getByRole('button', { name: new RegExp(caseRef) }).first();
    await expect(row).toBeVisible({ timeout: 5_000 });
    await row.click();
    await expect(sendBackButton).toBeVisible({ timeout: 5_000 });
  }).toPass({ timeout: 90_000 });
  await sendBackButton.click();
  await page.getByLabel('Reason to send back').fill(reason);
  const completed = page.waitForResponse(
    (r) => /\/api\/forms\/tasks\/[^/]+$/.test(r.url()) && r.request().method() === 'POST',
  );
  await page.getByRole('button', { name: 'Confirm send back' }).click();
  expect((await completed).status()).toBeLessThan(300);
}

test.describe('Assisted case start', () => {
  // The page fixture is homer's, in the back office; Bart signs in at the citizen portal.
  test.use({ actionTimeout: 20_000, baseURL: backofficeURL() });
  test.beforeEach(async ({ page }) => {
    test.skip(
      process.env.E2E_ALLOW_WRITES !== '1',
      'starts cases and creates persons; set E2E_ALLOW_WRITES=1 against a disposable local stack',
    );
    const baseURL = test.info().project.use.baseURL ?? '';
    test.skip(!isLocalUrl(baseURL), `${baseURL} is not localhost or 127.0.0.1`);
    test.skip(!isLocalUrl(backofficeURL()), `the back office ${backofficeURL()} is not localhost or 127.0.0.1`);
    const services = await (await page.request.get('/api/public/services')).json();
    test.skip(
      !(services as { key: string }[]).some((s) => s.key === 'vehicleRegistration'),
      'vehicleRegistration is hidden on this deployment (HIDDEN_SERVICES)',
    );
    test.setTimeout(180_000);
  });

  test('a civil servant registers a person, starts their case, and the sent-back case shows both contacts', async ({
    page,
  }) => {
    const code = `E${Date.now().toString(36).toUpperCase()}`.padEnd(11, '0').slice(0, 11);
    const given = 'Ada';
    const family = `Test${code.slice(-4)}`;
    const mobile = '+37255501234';
    const email = `${code.toLowerCase()}@example.com`;
    const relativePhone = '+37255599876';
    const relativeName = 'Rita Relative';
    await logIn(page, 'homer');

    await test.step('homer adds the person with three contacts', async () => {
      await page.goto('/persons');
      await page.getByLabel('Personal code').fill(code);
      await page.getByRole('button', { name: 'Search' }).click();
      await expect(page.getByText(`No person with code ${code}`)).toBeVisible();
      await page.getByLabel('Given name').fill(given);
      await page.getByLabel('Family name').fill(family);
      const add = page.getByRole('button', { name: 'Add contact' });
      const rows = page.locator('fieldset.contact-row');
      await add.click();
      await rows.nth(0).getByLabel('Type').selectOption('mobile');
      await rows.nth(0).getByLabel('Value').fill(mobile);
      await rows.nth(0).getByLabel('Primary').check();
      await add.click();
      await rows.nth(1).getByLabel('Type').selectOption('email');
      await rows.nth(1).getByLabel('Value').fill(email);
      await rows.nth(1).getByLabel('Primary').check();
      await add.click();
      await rows.nth(2).getByLabel('Type').selectOption('phone');
      await rows.nth(2).getByLabel('Value').fill(relativePhone);
      await rows.nth(2).getByLabel('Whose').selectOption('relative');
      await rows.nth(2).getByLabel('Name of the other person').fill(relativeName);
      const saved = page.waitForResponse(
        (r) => r.request().method() === 'POST' && r.url().includes('/api/'),
      );
      await page.getByRole('button', { name: 'Add person' }).click();
      expect((await saved).status()).toBeLessThan(300);
      await expect(page.getByText('Saved.')).toBeVisible();
    });

    let caseRef = '';
    await test.step('homer starts the case; the owner form carries the registry snapshot', async () => {
      caseRef = (await startVehicleCase(page, code)).caseRef;
      await expect(page.getByLabel('First name')).toHaveValue(given);
      await expect(page.getByLabel('First name')).toBeDisabled();
      await expect(page.getByLabel('Last name')).toHaveValue(family);
      await expect(page.getByLabel('Last name')).toBeDisabled();
      await expect(page.getByLabel(/^Email/)).toHaveValue(email);
      await expect(page.getByLabel(/^Email/)).toBeDisabled();
      await submitOwnerForm(page, 'Confirm');
    });

    await test.step('the review sends it back', async () => {
      await sendBack(page, caseRef, 'The ID document is unreadable.');
    });

    await test.step('the worklist shows the case in corrections with both contacts', async () => {
      const row = page.getByRole('button', { name: new RegExp(caseRef) });
      await expect(async () => {
        await page.goto('/');
        await expect(row.locator('.status-corrections')).toBeVisible({ timeout: 5_000 });
      }).toPass({ timeout: 60_000 });
      await expect(row.getByText('Assisted', { exact: true })).toBeVisible();
      await row.click();
      const contacts = page.locator('.assisted-contacts');
      await expect(contacts).toBeVisible();
      await expect(contacts).toContainText(mobile);
      await expect(contacts).toContainText(relativePhone);
      await expect(contacts).toContainText(relativeName);
    });
  });

  test("a civil servant starts Bart's case and Bart submits the first form and the correction", async ({
    page,
    browser,
  }) => {
    await logIn(page, 'homer');
    const started = await startVehicleCase(page, bartCode);
    const taskPath = new URL(started.url).pathname;
    await expect(page.getByLabel('First name')).toBeDisabled();
    const given = await page.getByLabel('First name').inputValue();
    const family = await page.getByLabel('Last name').inputValue();
    expect(given).not.toBe('');

    const bart = await signedIn(browser, 'bart');
    const bp = bart.page;
    await test.step("the case is under Bart's My cases and he submits the first form", async () => {
      await bp.goto('/my-processes');
      await expect(bp.getByRole('heading', { name: 'My cases' })).toBeVisible();
      // The applicant task keeps its id when it moves to Bart's account, so this is the new case.
      const card = bp.locator(`a.mp-action[href="${taskPath}"]`);
      await expect(card).toBeVisible({ timeout: 30_000 });
      await card.click();
      await bp.waitForURL(/\/tasks\//);
      await expect(bp.getByLabel('First name')).toHaveValue(given);
      await expect(bp.getByLabel('Last name')).toHaveValue(family);
      await submitOwnerForm(bp, 'Confirm');
    });

    await test.step('homer sends it back', async () => {
      await sendBack(page, started.caseRef, 'Please correct the age.');
    });

    await test.step('Bart submits the correction', async () => {
      await bp.goto('/my-processes');
      const card = bp
        .locator('a.mp-action.sent-back')
        .filter({ hasText: /Vehicle registration/i })
        .first();
      await expect(card).toBeVisible({ timeout: 30_000 });
      await card.click();
      await bp.waitForURL(/\/tasks\//);
      await expect(bp.getByText('Please correct the age.')).toBeVisible();
      await bp.getByLabel('Age', { exact: true }).fill('31');
      await bp.getByRole('button', { name: 'Resubmit' }).click();
      await expect(bp.getByRole('button', { name: 'Resubmit' })).toHaveCount(0);
    });
    await bart.ctx.close();
  });
});

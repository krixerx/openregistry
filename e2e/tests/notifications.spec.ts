import { expect, test, type Browser, type Locator, type Page } from '@playwright/test';
import { backofficeURL, isLocalUrl } from './portals';

const mailpitUrl = process.env.E2E_MAILPIT_URL ?? 'http://localhost:8025';
const minimalPdf = Buffer.from(
  '%PDF-1.1\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n' +
    '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%' +
    '%EOF',
);

interface Journey {
  key: string;
  row: RegExp;
  approve: string;
  mailSubject: string;
  download: RegExp;
  fill: (page: Page) => Promise<void>;
}

const journeys: Journey[] = [
  {
    key: 'vehicleRegistration',
    row: /vehicle/i,
    approve: 'Accept',
    mailSubject: 'Your vehicle registration certificate is ready',
    download: /^Download: .*certificate/i,
    fill: async (page) => {
      await page.getByLabel('Age', { exact: true }).fill('30');
      await page.getByLabel('Vehicle (from registry)').selectOption('WP0AB2A91KS123456');
    },
  },
  {
    key: 'businessRegistration',
    row: /business|company|OÜ/i,
    approve: 'Approve',
    mailSubject: 'Your B-card extract is ready',
    download: /^Download: bcard-extract/,
    fill: async (page) => {
      await page.getByLabel('Company name').fill(`Notify ${Date.now()}`);
      await page.getByPlaceholder('First name', { exact: true }).fill('Bart');
      await page.getByPlaceholder('Last name', { exact: true }).fill('Simpson');
      await page.getByPlaceholder('Personal code (11 digits)').fill('39001010001');
      await page.getByLabel('Your age').fill('30');
    },
  },
];

async function logIn(page: Page, user: string) {
  await page.goto('/');
  await page.getByRole('button', { name: /^(Log in|Sign in)$/ }).first().click();
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.locator('.app-user-name')).toHaveText(user);
}

/** The page loads nothing anew from here on: the mark is lost with the document. */
async function mark(page: Page) {
  await page.evaluate(() => Object.assign(window, { sameDocument: true }));
}

async function expectNoReload(page: Page) {
  expect(await page.evaluate(() => 'sameDocument' in window)).toBe(true);
}

async function submit(page: Page, button: Locator) {
  const completed = page.waitForResponse(
    (r) => /\/api\/forms\/tasks\/[^/]+$/.test(r.url()) && r.request().method() === 'POST',
  );
  await button.click();
  expect((await completed).status()).toBeLessThan(300);
}

/** Opens the case's review task; the engine creates it a moment after the submission. */
async function openReview(page: Page, caseId: string, button: Locator) {
  const row = page.getByRole('button', { name: new RegExp(`CASE-${caseId.slice(0, 8)}`) }).first();
  await expect(async () => {
    await page.goto('/');
    await row.click({ timeout: 5_000 });
    await expect(button).toBeVisible({ timeout: 5_000 });
  }).toPass({ timeout: 90_000 });
}

async function homerIn(browser: Browser) {
  const ctx = await browser.newContext({ baseURL: backofficeURL() });
  const page = await ctx.newPage();
  await logIn(page, 'homer');
  return page;
}

test.describe('Notifications', () => {
  test.use({ actionTimeout: 20_000 });

  for (const j of journeys) {
    test(`${j.key}: an open page tells the applicant from the send-back to the withdrawal`, async ({
      page,
      browser,
    }) => {
      test.skip(
        process.env.E2E_ALLOW_WRITES !== '1',
        'starts and approves a case; set E2E_ALLOW_WRITES=1 against a disposable local stack',
      );
      const baseURL = test.info().project.use.baseURL ?? '';
      test.skip(!isLocalUrl(baseURL), `${baseURL} is not localhost or 127.0.0.1`);
      test.skip(!isLocalUrl(backofficeURL()), `${backofficeURL()} is not localhost or 127.0.0.1`);
      const services = await (await page.request.get('/api/public/services')).json();
      test.skip(
        !(services as { key: string }[]).some((s) => s.key === j.key),
        `${j.key} is hidden on this deployment (HIDDEN_SERVICES)`,
      );
      test.setTimeout(240_000);
      const startedAt = new Date(Date.now() - 5_000);

      await logIn(page, 'bart');
      const started = page.waitForResponse((r) =>
        r.url().includes(`/api/forms/processes/${j.key}/start`),
      );
      await page
        .locator('.svc-row', { hasText: j.row })
        .getByRole('button', { name: 'Start' })
        .click();
      const caseId = ((await (await started).json()) as { id: string }).id;
      await page.waitForURL(/\/tasks\//);
      await j.fill(page);
      await page
        .locator('input[type="file"]')
        .setInputFiles({ name: 'file.pdf', mimeType: 'application/pdf', buffer: minimalPdf });
      await expect(page.getByText('file.pdf')).toBeVisible();
      await submit(page, page.getByRole('button', { name: /^(Confirm|Submit)$/ }));

      const homer = await homerIn(browser);
      await expect(homer.locator('.bell')).toHaveCount(0);

      // Followed by id, because the list may hold entries of earlier cases.
      const entry = page.locator(`a.notification.unread[href="/processes/${caseId}"]`);
      await test.step('a send-back appears in the open list and leads to the form', async () => {
        await page.goto('/notifications');
        await expect(page.getByRole('heading', { name: 'Notifications' })).toBeVisible();
        await mark(page);
        const sendBack = homer.getByRole('button', { name: 'Send back…' });
        await openReview(homer, caseId, sendBack);
        await sendBack.click();
        await homer.getByLabel('Reason to send back').fill('Please check the details.');
        await submit(homer, homer.getByRole('button', { name: 'Confirm send back' }));
        await expect(entry).toContainText('Your application needs corrections');
        await expect(page.locator('.bell')).toHaveAccessibleName(/\d+ unread/);
        await expectNoReload(page);
        await entry.click();
        await page.waitForURL(/\/tasks\//);
        await expect(page.getByText('Please check the details.')).toBeVisible();
        await submit(page, page.getByRole('button', { name: 'Resubmit' }));
      });

      const news = page.locator('.case-news li');
      await test.step('the open case page says that the fee is due', async () => {
        await page.goto(`/processes/${caseId}`);
        await expect(page.locator('.stepper')).toBeVisible();
        await mark(page);
        const approve = homer.getByRole('button', { name: j.approve, exact: true });
        await openReview(homer, caseId, approve);
        await submit(homer, approve);
        await expect(news.filter({ hasText: 'Your state fee is due' })).toBeVisible({
          timeout: 60_000,
        });
      });

      await test.step('and, once it is paid, that the certificate is ready', async () => {
        const payer = await page.context().newPage();
        await payer.goto(`/processes/${caseId}`);
        await payer.getByRole('button', { name: 'Open payment page' }).click();
        await payer.getByRole('button', { name: /^Pay \D*\d/ }).click();
        await payer.getByRole('button', { name: 'Pay', exact: true }).click();
        await expect(payer.getByText('Payment received')).toBeVisible();
        await payer.close();

        await expect(news.filter({ hasText: 'Your certificate is ready' })).toBeVisible({
          timeout: 90_000,
        });
        await expect(page.getByRole('button', { name: j.download })).toBeVisible();
        await expect(page.locator('.case-detail .rosette.sealed')).toBeVisible({
          timeout: 60_000,
        });
      });

      await test.step('the email says so too', async () => {
        await expect
          .poll(
            async () => {
              const res = await page.request.get(`${mailpitUrl}/api/v1/messages?limit=100`);
              const list = (await res.json()) as { messages: { Subject: string; Created: string }[] };
              return list.messages.some(
                (m) => new Date(m.Created) >= startedAt && m.Subject === j.mailSubject,
              );
            },
            { timeout: 60_000 },
          )
          .toBe(true);
      });

      await test.step('a withdrawal reaches the same open page', async () => {
        await homer.goto(`/processes/${caseId}`);
        await homer.getByRole('button', { name: 'Withdraw certificate' }).click();
        await homer.locator('#certificate-reason').fill('Issued in error');
        await homer.getByRole('button', { name: 'Continue' }).click();
        await homer.getByRole('button', { name: 'Withdraw certificate' }).click();
        await expect(homer.locator('.certificate-card.withdrawn')).toBeVisible();
        await expect(
          news.filter({ hasText: 'Your certificate has been withdrawn' }),
        ).toBeVisible();
        await expectNoReload(page);
        await expect(homer.locator('.bell')).toHaveCount(0);
      });
      await homer.context().close();
    });
  }
});

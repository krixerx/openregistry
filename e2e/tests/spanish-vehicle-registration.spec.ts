import { execFileSync } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, test, type Page } from '@playwright/test';
import { backofficeURL } from './portals';

const mailpitUrl = process.env.E2E_MAILPIT_URL ?? 'http://localhost:9901';
const vin = 'WP0AB2A91KS123456';
const minimalPdf = Buffer.from(
  '%PDF-1.1\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n' +
    '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%' +
    '%EOF',
);

function isLocalUrl(url: string): boolean {
  try {
    return ['localhost', '127.0.0.1'].includes(new URL(url).hostname);
  } catch {
    return false;
  }
}

function pdfToText(pdf: string): string {
  try {
    return execFileSync('pdftotext', ['-enc', 'UTF-8', pdf, '-'], { encoding: 'utf8' });
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code === 'ENOENT') {
      throw new Error('pdftotext (poppler-utils) is required on PATH');
    }
    throw e;
  }
}

async function logIn(page: Page, user: string) {
  await page.goto('/');
  await page.getByRole('button', { name: 'Iniciar sesión' }).first().click();
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.locator('.app-user-name')).toHaveText(user);
}

interface MailSummary {
  ID: string;
  Subject: string;
  Created: string;
}

async function waitForMail(page: Page, since: Date, subjectPart: string) {
  let found: MailSummary | undefined;
  await expect
    .poll(
      async () => {
        const res = await page.request.get(`${mailpitUrl}/api/v1/messages?limit=100`);
        expect(res.status()).toBe(200);
        const list = (await res.json()) as { messages: MailSummary[] };
        found = list.messages.find(
          (m) => new Date(m.Created) >= since && m.Subject.includes(subjectPart),
        );
        return found?.Subject;
      },
      { timeout: 90_000, message: `mail with subject containing "${subjectPart}"` },
    )
    .toBeTruthy();
  const res = await page.request.get(`${mailpitUrl}/api/v1/message/${found!.ID}`);
  expect(res.status()).toBe(200);
  return (await res.json()) as { Subject: string; Text: string };
}

test.describe('Spanish portal', () => {
  test.use({ actionTimeout: 20_000 });
  test('an expired consent link shows the Spanish error', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('openregistry.lang', 'es'));
    const response = page.waitForResponse((r) => r.url().includes('/api/public/consent/owner/'));
    await page.goto('/consent/owner/not-a-real-token');
    expect((await response).status()).toBe(404);

    await expect(page.locator('html')).toHaveAttribute('lang', 'es');
    await expect(
      page.getByText('Este enlace de confirmación no existe o ya venció.'),
    ).toBeVisible();
    await expect(page.getByText(/no longer exists|expired|unknown/i)).toHaveCount(0);
  });

  test('a vehicle registration started in Spanish yields a Spanish certificate and email', async ({
    page,
    browser,
  }) => {
    test.skip(
      process.env.E2E_ALLOW_WRITES !== '1',
      'starts and approves a case; set E2E_ALLOW_WRITES=1 against a disposable local stack',
    );
    const baseURL = test.info().project.use.baseURL ?? '';
    test.skip(
      !isLocalUrl(baseURL),
      `starts and approves a case; ${baseURL} is not localhost or 127.0.0.1, and a local port may be a tunnel to a live VM`,
    );
    test.skip(
      !isLocalUrl(backofficeURL()),
      `approves a case in the back office ${backofficeURL()}, which is not localhost or 127.0.0.1`,
    );
    const services = await (await page.request.get('/api/public/services')).json();
    test.skip(
      !(services as { key: string }[]).some((s) => s.key === 'vehicleRegistration'),
      'vehicleRegistration is hidden on this deployment (HIDDEN_SERVICES)',
    );
    test.setTimeout(240_000);
    const startedAt = new Date(Date.now() - 5_000);

    await page.goto('/');
    await page
      .getByRole('group', { name: 'Language' })
      .getByRole('button', { name: 'Español' })
      .click();
    await expect(page.locator('html')).toHaveAttribute('lang', 'es');
    await logIn(page, 'bart');

    const started = page.waitForResponse((r) =>
      r.url().includes('/api/forms/processes/vehicleRegistration/start'),
    );
    await page
      .locator('.svc-row', { hasText: 'vehículo' })
      .getByRole('button', { name: 'Iniciar' })
      .click();
    const caseId = ((await (await started).json()) as { id: string }).id;
    await page.waitForURL(/\/tasks\//);

    await test.step('the owner form is in Spanish', async () => {
      await expect(page.locator('.field-label', { hasText: 'Nombre' })).toBeVisible();
      await expect(page.locator('.field-label', { hasText: 'Apellido' })).toBeVisible();
      await expect(page.getByLabel('Edad')).toBeVisible();
      await expect(page.getByText('Vehículo (del registro)')).toBeVisible();
      await expect(page.getByRole('button', { name: '+ Agregar cotitular' })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Confirmar' })).toBeVisible();
    });

    await page.getByLabel('Edad').fill('30');
    await page.locator('input[type="file"]').setInputFiles({
      name: 'id.pdf',
      mimeType: 'application/pdf',
      buffer: minimalPdf,
    });
    await expect(page.getByText('id.pdf')).toBeVisible();
    await page.getByLabel('Vehículo (del registro)').selectOption(vin);

    await test.step('an engine refusal is shown in Spanish', async () => {
      await page.route('**/api/forms/tasks/*', async (route) => {
        if (route.request().method() !== 'POST') return route.continue();
        const body = route.request().postDataJSON() as { variables: Record<string, unknown> };
        body.variables.caseLanguage = { value: 'en', type: 'String' };
        await route.continue({ postData: JSON.stringify(body) });
      });
      const refused = page.waitForResponse(
        (r) => r.url().includes('/api/forms/tasks/') && r.request().method() === 'POST',
      );
      await page.getByRole('button', { name: 'Confirmar' }).click();
      expect((await refused).status()).toBe(403);

      await expect(page.locator('.form-error')).toContainText(
        'No se pudo completar la tarea: Algunos de los valores enviados no se permiten en este formulario.',
      );
      await expect(page.getByText(/not writable|policy/i)).toHaveCount(0);
      await page.unroute('**/api/forms/tasks/*');
    });

    await page.getByRole('button', { name: 'Confirmar' }).click();

    await test.step('the civil servant approves the case', async () => {
      const ctx = await browser.newContext({ baseURL: backofficeURL() });
      const homer = await ctx.newPage();
      await homer.addInitScript(() => localStorage.setItem('openregistry.lang', 'es'));
      await logIn(homer, 'homer');
      const row = homer.getByRole('button', { name: new RegExp(`CASE-${caseId.slice(0, 8)}`) });
      const approve = homer.getByRole('button', { name: 'Aceptar' });
      // The review task opens a moment after the submission.
      await expect(async () => {
        await homer.reload();
        await row.click({ timeout: 5_000 });
        await expect(approve).toBeVisible({ timeout: 5_000 });
      }).toPass({ timeout: 90_000 });
      await approve.click();
      await ctx.close();
    });

    let payUrl = '';
    let invoiceUrl = '';
    await test.step('the approval email is Spanish', async () => {
      const mail = await waitForMail(
        page,
        startedAt,
        'Se aprobó su registro de vehículo: pague la tarifa estatal',
      );
      expect(mail.Text).toContain('Transpordiamet aprobó su registro de vehículo.');
      expect(mail.Text).toContain('Pague la tarifa estatal aquí:');
      expect(mail.Text).not.toContain('Your vehicle registration is approved');
      payUrl = /https?:\/\/\S+\/pay\/\S+/.exec(mail.Text)![0];
      invoiceUrl = /https?:\/\/\S+\/invoice\/\S+/.exec(mail.Text)![0];
    });

    await test.step('the invoice link opens the invoice', async () => {
      await page.goto(new URL(invoiceUrl).pathname);
      const download = page.getByRole('button', { name: 'Descargar la factura' });
      await expect(download).toBeVisible();
      const [file] = await Promise.all([page.waitForEvent('download'), download.click()]);
      expect(file.suggestedFilename()).toMatch(/\.pdf$/);
    });

    await test.step('the applicant pays in the Spanish mock bank', async () => {
      await page.goto(new URL(payUrl).pathname);
      await page.getByRole('button', { name: /^Pagar / }).click();
      await page.getByRole('button', { name: 'Pagar', exact: true }).click();
      await expect(page.getByText('Pago recibido')).toBeVisible();
    });

    await test.step('the certificate PDF is Spanish first, with English under it', async () => {
      const download = page.getByRole('button', { name: /Descargar: certificado-registro-vehiculo/ }).first();
      // The certificate is stored a moment later.
      await expect(async () => {
        await page.goto(`/processes/${caseId}`);
        await expect(download).toBeVisible({ timeout: 5_000 });
      }).toPass({ timeout: 90_000 });
      const [file] = await Promise.all([page.waitForEvent('download'), download.click()]);
      const pdf = join(mkdtempSync(join(tmpdir(), 'e2e-cert-')), 'certificate.pdf');
      await file.saveAs(pdf);
      const text = pdfToText(pdf);
      expect(text).toContain('Certificado de registro del vehículo');
      expect(text).toContain('Marca y modelo');
      expect(text).toContain('Emitido mediante');
      expect(text.indexOf('Vehicle Registration Certificate')).toBeGreaterThan(
        text.indexOf('Certificado de registro del vehículo'),
      );
    });
  });
});

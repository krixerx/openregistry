import { expect, test, type Page } from "@playwright/test";

const mailpitUrl = process.env.E2E_MAILPIT_URL ?? "http://localhost:8025";
const alert = '[class*="alert-"]';

interface MailSummary {
  ID: string;
  To: { Address: string }[];
}

function uniqueName(prefix: string): string {
  return `${prefix}${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;
}

function isLocalUrl(url: string): boolean {
  try {
    return ["localhost", "127.0.0.1"].includes(new URL(url).hostname);
  } catch {
    return false;
  }
}

async function openLoginPage(page: Page) {
  await page.goto("/");
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.locator("#kc-login")).toBeVisible();
}

async function register(page: Page, username: string, password: string) {
  await openLoginPage(page);
  await page.locator("#kc-registration a").click();
  await page.locator("#username").fill(username);
  await page.locator("#email").fill(`${username}@example.org`);
  await page.locator("#firstName").fill("Reset");
  await page.locator("#lastName").fill("Journey");
  await page.locator("#password").fill(password);
  await page.locator("#password-confirm").fill(password);
  await page.locator('form#kc-register-form [type="submit"]').click();
  await expect(page.locator(".app-user-name")).toHaveText(username);
  await page.context().clearCookies();
}

/** Submits "Forgot password" for the given username or email and returns the confirmation shown. */
async function requestReset(page: Page, usernameOrEmail: string) {
  await openLoginPage(page);
  await page.locator('a[href*="login-actions/reset-credentials"]').click();
  await page.locator("#username").fill(usernameOrEmail);
  await page.locator('#kc-reset-password-form [type="submit"]').click();
  await expect(page.locator(alert)).toBeVisible();
  return (await page.locator(alert).textContent())?.trim() ?? "";
}

async function mailsTo(page: Page, address: string) {
  const res = await page.request.get(`${mailpitUrl}/api/v1/messages?limit=100`);
  expect(res.status()).toBe(200);
  const list = (await res.json()) as { messages: MailSummary[] };
  return list.messages.filter((m) =>
    m.To.some((t) => t.Address.toLowerCase() === address.toLowerCase()),
  );
}

async function resetLink(page: Page, address: string) {
  let found: MailSummary | undefined;
  await expect
    .poll(async () => (found = (await mailsTo(page, address))[0]), {
      timeout: 60_000,
      message: `reset mail to ${address}`,
    })
    .toBeTruthy();
  const res = await page.request.get(`${mailpitUrl}/api/v1/message/${found!.ID}`);
  expect(res.status()).toBe(200);
  const { Text } = (await res.json()) as { Text: string };
  const link = Text.match(/https?:\/\/\S+login-actions\/action-token\S+/)?.[0];
  expect(link, "action-token link in the mail").toBeTruthy();
  return link!;
}

async function signIn(page: Page, username: string, password: string) {
  await openLoginPage(page);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
}

test.describe("password reset", () => {
  test.skip(
    process.env.E2E_ALLOW_WRITES !== "1" ||
      !isLocalUrl(process.env.E2E_BASE_URL ?? ""),
    "registers a real account: set E2E_ALLOW_WRITES=1 and a localhost E2E_BASE_URL",
  );

  test("a user resets a forgotten password by mail, once, and signs in with the new one", async ({
    page,
  }) => {
    const username = uniqueName("e2e");
    const email = `${username}@example.org`;
    const oldPassword = "Reset-old-1-pass";
    const newPassword = "Reset-new-2-pass";
    await register(page, username, oldPassword);

    await requestReset(page, email);
    const link = await resetLink(page, email);

    await page.goto(link);
    await page.locator("#password-new").fill(newPassword);
    await page.locator("#password-confirm").fill(newPassword);
    await page.locator('#kc-passwd-update-form [type="submit"]').click();
    await page.waitForLoadState();
    await page.context().clearCookies();

    await page.goto(link);
    await expect(page.locator("#kc-error-message")).toBeVisible();
    await expect(page.locator("#password-new")).toHaveCount(0);

    await signIn(page, username, oldPassword);
    await expect(page.locator("#input-error")).toBeVisible();
    await expect(page.locator("#kc-login")).toBeVisible();
    await expect(page.locator(".app-user-name")).toHaveCount(0);

    await signIn(page, username, newPassword);
    await expect(page.locator(".app-user-name")).toHaveText(username);
  });

  test("an unknown address gets the same confirmation and no mail", async ({
    page,
  }) => {
    const username = uniqueName("e2e");
    const known = `${username}@example.org`;
    const unknown = `${uniqueName("nobody-")}@example.org`;
    await register(page, username, "Reset-known-1-pass");

    const knownText = await requestReset(page, known);
    await page.context().clearCookies();
    const unknownText = await requestReset(page, unknown);
    expect(unknownText).toBe(knownText);

    await resetLink(page, known);
    expect(await mailsTo(page, unknown)).toHaveLength(0);
  });
});

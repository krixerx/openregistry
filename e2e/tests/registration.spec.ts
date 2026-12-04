import { expect, test, type Page } from "@playwright/test";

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

test.describe("self-registration", () => {
  test.skip(
    process.env.E2E_ALLOW_WRITES !== "1" ||
      !isLocalUrl(process.env.E2E_BASE_URL ?? ""),
    "registers a real account: set E2E_ALLOW_WRITES=1 and a localhost E2E_BASE_URL",
  );

  test("a visitor registers from the login page, is signed in as applicant, signs out and in again", async ({
    page,
  }) => {
    const username = `e2e${Date.now().toString(36)}`;
    const password = "Register-1-pass";

    await openLoginPage(page);
    await page.locator("#kc-registration a").click();
    await page.locator("#username").fill(username);
    await page.locator("#email").fill(`${username}@example.org`);
    await page.locator("#firstName").fill("End");
    await page.locator("#lastName").fill("ToEnd");
    await page.locator("#password").fill(password);
    await page.locator("#password-confirm").fill(password);
    await page.locator('form#kc-register-form [type="submit"]').click();

    await expect(page.locator(".app-user-name")).toHaveText(username);
    const nav = page.getByRole("navigation", { name: "Main" }).first();
    await expect(nav.getByRole("link", { name: /My cases/i })).toBeVisible();
    await expect(
      nav.getByRole("link", { name: /Incidents/i }),
    ).not.toBeVisible();

    await page.getByRole("button", { name: "Log out" }).click();
    await expect(page.getByRole("button", { name: "Log in" })).toBeVisible();
    await expect(page.locator(".app-user-name")).toHaveCount(0);

    await page.getByRole("button", { name: "Log in" }).click();
    await page.locator("#username").fill(username);
    await page.locator("#password").fill(password);
    await page.locator("#kc-login").click();
    await expect(page.locator(".app-user-name")).toHaveText(username);
    await expect(nav.getByRole("link", { name: /My cases/i })).toBeVisible();
  });

  test("a taken username is refused on the form and the account is unchanged", async ({
    page,
  }) => {
    await openLoginPage(page);
    await page.locator("#kc-registration a").click();
    await page.locator("#username").fill("bart");
    await page
      .locator("#email")
      .fill(`bart-${Date.now().toString(36)}@example.org`);
    await page.locator("#firstName").fill("Other");
    await page.locator("#lastName").fill("Bart");
    await page.locator("#password").fill("Register-1-pass");
    await page.locator("#password-confirm").fill("Register-1-pass");
    await page.locator('form#kc-register-form [type="submit"]').click();

    await expect(page.locator("#kc-register-form")).toBeVisible();
    await expect(page.locator(".app-user-name")).toHaveCount(0);

    await openLoginPage(page);
    await page.locator("#username").fill("bart");
    await page.locator("#password").fill("bart");
    await page.locator("#kc-login").click();
    await expect(page.locator(".app-user-name")).toHaveText("bart");
  });
});

test.describe("registration link on the login page", () => {
  const locales = [
    { code: "en", dir: "ltr" },
    { code: "es", dir: "ltr" },
  ];
  const texts = new Map<string, string>();

  for (const { code, dir } of locales) {
    test(`is offered in ${code}`, async ({ page }) => {
      // The theme's menu lists only the locales whose branding ships brand.json; the locale is
      // switched by the menu's own link with the code replaced.
      await openLoginPage(page);
      const menuHref = await page
        .locator('a[href*="kc_locale=es"]')
        .first()
        .getAttribute("href");
      const target = menuHref!.replace("kc_locale=es", `kc_locale=${code}`);
      await page.goto(new URL(target, page.url()).toString());

      await expect(page.locator("html")).toHaveAttribute("lang", code);
      await expect(page.locator("html")).toHaveAttribute("dir", dir);
      const link = page.locator("#kc-registration a");
      await expect(link).toBeVisible();
      await expect(link).toHaveAttribute("href", /login-actions\/registration/);
      const text = (await link.textContent())?.trim() ?? "";
      expect(text).not.toBe("");
      for (const [other, otherText] of texts) {
        expect(text, `${code} link text must differ from ${other}`).not.toBe(
          otherText,
        );
      }
      texts.set(code, text);
    });
  }
});

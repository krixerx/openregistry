import { defineConfig, devices } from '@playwright/test';

/**
 * Runs the journeys in a real browser against a running stack: the public demo by default, another
 * one with E2E_BASE_URL (e2e/README.md).
 */
export default defineConfig({
  testDir: './tests',
  timeout: 60_000,
  retries: 0,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'https://companylab.ai',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});

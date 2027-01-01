import { defineConfig, devices } from '@playwright/test';

// Browser tests against the whole running system: the page, the API and MySQL. How to run them is in the README, under "The web app".
export default defineConfig({
  testDir: 'e2e',
  fullyParallel: true,
  timeout: 60_000,
  expect: { timeout: 15_000 }, // a busy build machine took almost 5 s to answer one payment
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: process.env.FINCORE_URL ?? 'http://localhost:8080',
    contextOptions: { reducedMotion: 'reduce' },
    trace: 'retain-on-failure',
  },
});

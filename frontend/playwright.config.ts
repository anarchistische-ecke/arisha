import { defineConfig } from '@playwright/test'

if (!process.env.E2E_BASE_URL || !process.env.E2E_USERNAME || !process.env.E2E_PASSWORD) {
  throw new Error('Run python3 tools/verification/verify.py from the project root; browser tests require its disposable environment.')
}

export default defineConfig({
  testDir: './e2e',
  outputDir: process.env.E2E_OUTPUT_DIRECTORY ?? 'test-results',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [['list'], ['junit', { outputFile: `${process.env.E2E_OUTPUT_DIRECTORY ?? 'test-results'}/junit.xml` }]],
  use: { baseURL: process.env.E2E_BASE_URL, browserName: 'chromium', trace: 'retain-on-failure', screenshot: 'only-on-failure' },
})

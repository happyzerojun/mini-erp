import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  testIgnore: ['experiments/**'],
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: { baseURL: 'http://localhost:5173', channel: 'chrome', trace: 'off', screenshot: 'off' },
  webServer: [
    { command: 'node mock/server.mjs 4010', url: 'http://localhost:4010/__stats', reuseExistingServer: false, timeout: 30_000 },
    { command: 'npx vite --port 5173 --strictPort', url: 'http://localhost:5173', reuseExistingServer: false, timeout: 60_000 },
  ],
})

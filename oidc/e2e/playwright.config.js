const { defineConfig } = require('@playwright/test');
module.exports = defineConfig({ testDir: '.', reporter: 'list', workers: 1, use: { channel: 'chrome', trace: 'off', screenshot: 'off' },
  webServer: { command: 'python3 -m http.server 3000 --directory ../web', url: 'http://localhost:3000', reuseExistingServer: true } });

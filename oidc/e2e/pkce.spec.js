const { test, expect } = require('@playwright/test');
const fs = require('fs');
const env = Object.fromEntries(fs.readFileSync('../.env', 'utf8').split('\n').filter(l => l.includes('=')).map(l => l.split(/=(.*)/s).slice(0, 2)));

test('Authorization Code + PKCE 로그인부터 게이트웨이 호출까지', async ({ page }) => {
  const reqs = [];
  page.on('request', r => { if (r.url().includes('/openid-connect/')) reqs.push({ url: r.url(), post: r.postData() }); });
  await page.goto('http://localhost:3000/');
  await page.getByRole('button', { name: '로그인' }).click();
  await page.waitForURL(/localhost:8180/);
  const authUrl = new URL(page.url());
  expect(authUrl.searchParams.get('code_challenge_method')).toBe('S256');
  await page.locator('#username').fill('alice');
  await page.locator('#password').fill(env.LAB_USER_PASSWORD);
  await page.locator('#kc-login').click();
  await expect(page.locator('#status')).toContainText('로그인됨: alice', { timeout: 15000 });
  await expect(page.locator('#claims')).toContainText('"erp-api"');
  await expect(page.locator('#out')).toContainText('ROLE_ADMIN');
  await expect(page.locator('#out')).toContainText('"delete_status":200');
  const tokenReq = reqs.find(r => r.url.endsWith('/token'));
  expect(tokenReq.post).toContain('code_verifier=');
  expect(tokenReq.post).toContain('grant_type=authorization_code');
  fs.writeFileSync('../results/pkce_flow.json', JSON.stringify({ code_challenge_method: authUrl.searchParams.get('code_challenge_method'), token_request_has_code_verifier: true, claims_shown: await page.locator('#claims').innerText(), gateway_response: await page.locator('#out').innerText() }, null, 1));
});

test('PKCE 없이 인가 요청하면 Keycloak 이 거부한다', async ({ page }) => {
  await page.goto('http://localhost:8180/realms/erp/protocol/openid-connect/auth?client_id=erp-web&redirect_uri=' + encodeURIComponent('http://localhost:3000/') + '&response_type=code&scope=openid');
  await page.waitForURL(/localhost:3000\/\?.*error=/);
  const u = new URL(page.url());
  expect(u.searchParams.get('error')).toBe('invalid_request');
  expect(u.searchParams.get('error_description')).toMatch(/code_challenge/);
  fs.writeFileSync('../results/pkce_missing_challenge.json', JSON.stringify({ error: u.searchParams.get('error'), error_description: u.searchParams.get('error_description') }, null, 1));
});

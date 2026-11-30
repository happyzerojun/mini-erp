// 사용: node scripts/lighthouse.mjs <label>   (npm run build 후, 목 서버 4010 실행 필요. 프리뷰는 이 스크립트가 띄운다)
// Chrome 을 chrome-launcher 로 띄우고, Playwright 로 로그인해 둔 뒤 같은 Chrome 에 Lighthouse 를 붙인다(저장소를 지우지 않는다).
import { chromium } from '@playwright/test'
import { launch } from 'chrome-launcher'
import lighthouse from 'lighthouse'
import { spawn } from 'node:child_process'
import { writeFileSync } from 'node:fs'

const label = process.argv[2] || 'run'
const BASE = 'http://localhost:4173'
const preview = spawn('npx', ['vite', 'preview', '--port', '4173', '--strictPort'], { stdio: 'ignore' })
await new Promise((r) => setTimeout(r, 2500))
await fetch('http://localhost:4010/__reset', { method: 'POST', body: '{}', headers: { 'content-type': 'application/json' } })
const chrome = await launch({ chromeFlags: ['--headless=new', '--no-sandbox'], chromePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' })
const browser = await chromium.connectOverCDP(`http://localhost:${chrome.port}`)
const ctx = browser.contexts()[0]; const page = ctx.pages()[0] ?? (await ctx.newPage())
await page.goto(`${BASE}/login`)
await page.getByLabel('아이디').fill('admin'); await page.getByLabel('비밀번호').fill('admin-pass')
await page.getByRole('button', { name: '로그인' }).click()
await page.getByRole('heading', { name: '재고 목록' }).waitFor()
await page.goto('about:blank')
const targets = { stocks: '/stocks', detail: '/stocks/ITM-00007', periods: '/periods' }
const out = {}
for (const [name, path] of Object.entries(targets)) {
  const r = await lighthouse(`${BASE}${path}`, { port: chrome.port, output: 'json', logLevel: 'error', onlyCategories: ['performance', 'accessibility', 'best-practices'], disableStorageReset: true })
  const j = r.lhr, a = j.audits
  out[name] = { performance: Math.round(j.categories.performance.score * 100), accessibility: Math.round(j.categories.accessibility.score * 100), bestPractices: Math.round(j.categories['best-practices'].score * 100),
    fcp_ms: Math.round(a['first-contentful-paint'].numericValue), lcp_ms: Math.round(a['largest-contentful-paint'].numericValue), tbt_ms: Math.round(a['total-blocking-time'].numericValue), cls: Number(a['cumulative-layout-shift'].numericValue.toFixed(3)),
    finalUrl: j.finalDisplayedUrl.replace(BASE, ''),
    failed: Object.values(a).filter((x) => x.score === 0 && x.scoreDisplayMode === 'binary').map((x) => x.id) }
}
writeFileSync(`results/lighthouse_${label}.json`, JSON.stringify({ label, tool: 'lighthouse 프로그램 호출, 모바일 에뮬레이션·시뮬레이션 스로틀링 기본값, headless Chrome, 로컬 프리뷰 서버', ...out }, null, 1))
console.log(JSON.stringify(out, null, 1))
await browser.close(); await chrome.kill(); preview.kill()
process.exit(0)

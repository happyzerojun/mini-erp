// 망가뜨리기 2: 서버가 느리거나 오프라인일 때 화면. 결과는 results/degraded.json 에 쌓는다.
import { expect, test, type Page } from '@playwright/test'
import { appendFileSync } from 'node:fs'

const API = 'http://localhost:4010'
const rec = (o: object) => appendFileSync('results/degraded.jsonl', JSON.stringify(o) + '\n')
const delay = (request: import('@playwright/test').APIRequestContext, ms: number) => request.post(`${API}/__delay`, { data: { delayMs: ms } })

test.beforeEach(async ({ request, page }) => {
  await delay(request, 0); await request.post(`${API}/__reset`, { data: {} })
  await page.goto('/login'); await page.evaluate(() => localStorage.clear())
  await page.getByLabel('아이디').fill('admin'); await page.getByLabel('비밀번호').fill('admin-pass'); await page.getByRole('button', { name: '로그인' }).click()
  await expect(page.getByRole('heading', { name: '재고 목록' })).toBeVisible()
})
const setTimeoutMs = (page: Page, ms: number) => page.evaluate((v) => localStorage.setItem('apiTimeoutMs', String(v)), ms)

test('서버가 3초 느릴 때(전): 타임아웃 없음 → 응답이 올 때까지 로딩', async ({ page, request }) => {
  await setTimeoutMs(page, 0); await delay(request, 3000)
  await page.getByRole('link', { name: '월 마감' }).click()
  const t0 = Date.now()
  await expect(page.getByText('불러오는 중…').first()).toBeVisible()
  await page.waitForTimeout(2500)
  const loadingAt2500 = await page.getByText('불러오는 중…').first().isVisible()
  await expect(page.getByText('2026-10')).toBeVisible({ timeout: 8000 })
  rec({ case: 'slow-3s-before(timeout 없음)', still_loading_at_2500ms: loadingAt2500, data_arrived_ms: Date.now() - t0, error_or_retry_shown: false })
})

test('서버가 3초 느릴 때(후): 2초 타임아웃 → 오류와 다시 시도', async ({ page, request }) => {
  await setTimeoutMs(page, 2000); await delay(request, 3000)
  await page.getByRole('link', { name: 'ITM-00001' }).click()
  const t0 = Date.now()
  await expect(page.getByRole('alert')).toContainText('2초 안에 응답하지 않았다', { timeout: 8000 })
  const errorAt = Date.now() - t0
  await expect(page.getByRole('button', { name: '다시 시도' })).toBeVisible()
  await delay(request, 0)
  await page.getByRole('button', { name: '다시 시도' }).click()
  await expect(page.getByTestId('qty')).toBeVisible()
  rec({ case: 'slow-3s-after(timeout 2초)', error_visible_ms: errorAt, retry_button: true, retry_recovers: true })
})

for (const paused of [true, false]) {
  test(`오프라인 쓰기(${paused ? '전: TanStack 기본, 대기' : '후: 즉시 실패'})`, async ({ page, context }) => {
    await page.goto('/stocks/ITM-00011'); await expect(page.getByTestId('qty')).toBeVisible()
    if (paused) await page.evaluate(() => localStorage.setItem('mutationPaused', '1'))
    await page.reload(); await expect(page.getByTestId('qty')).toBeVisible()
    await context.setOffline(true)
    const banner = await page.getByRole('status').filter({ hasText: '오프라인이다' }).isVisible()
    await page.getByLabel('증감 수량').fill('5'); await page.getByLabel('사유').fill('오프라인 시험 사유')
    await page.getByRole('button', { name: '조정 요청' }).click()
    const t0 = Date.now()
    let errMs: number | null = null, msg = ''
    if (paused) {
      await page.waitForTimeout(6000)
      const stuck = await page.getByRole('button', { name: '요청 중…' }).isVisible(), alerts = await page.getByRole('alert').count()
      await context.setOffline(false)                                  // 연결이 돌아오면 대기하던 쓰기가 자동으로 실행된다
      await expect(page.getByTestId('version')).toHaveText('2', { timeout: 10000 })
      rec({ case: 'offline-write-before(대기)', banner_visible: banner, still_pending_after_6s: stuck, alerts_shown: alerts, auto_applied_after_reconnect: true })
    } else {
      await expect(page.getByRole('alert')).toContainText('오프라인이라 요청하지 않았다')
      errMs = Date.now() - t0; msg = await page.getByRole('alert').first().innerText()
      await context.setOffline(false)
      await page.getByRole('button', { name: '조정 요청' }).click()
      await expect(page.getByTestId('version')).toHaveText('2')
      rec({ case: 'offline-write-after(즉시 실패)', banner_visible: banner, error_visible_ms: errMs, message: msg, manual_resubmit_after_online_ok: true })
    }
  })
}

test('오프라인에서 읽기: 대기 안내 후 연결되면 자동으로 불러온다', async ({ page, context }) => {
  await page.getByRole('link', { name: 'ITM-00001' }).click(); await expect(page.getByTestId('qty')).toBeVisible()   // 상세 화면 청크를 미리 받아 둔다
  await page.getByRole('link', { name: '← 목록' }).click()
  await context.setOffline(true)
  await page.getByRole('link', { name: 'ITM-00002' }).click()
  const waiting = await page.getByText('오프라인이라 대기 중이다').waitFor({ timeout: 3000 }).then(() => true, () => false)
  await context.setOffline(false)
  await expect(page.getByTestId('qty')).toBeVisible({ timeout: 10000 })
  rec({ case: 'offline-read', waiting_message_shown: waiting, auto_loaded_after_reconnect: true })
})

for (const boundary of [false, true]) {
  test(`오프라인에서 아직 받지 않은 화면 청크(${boundary ? '후: 오류 경계' : '전: 경계 없음'})`, async ({ page, context }) => {
    if (!boundary) await page.evaluate(() => localStorage.setItem('noBoundary', '1'))
    await context.setOffline(true)
    await page.getByRole('link', { name: '월 마감' }).click()
    await page.waitForTimeout(1500)
    const mainCount = await page.locator('main').count(), navCount = await page.getByRole('navigation', { name: '주 메뉴' }).count()
    const alertText = boundary ? await page.getByRole('alert').first().innerText() : ''
    await context.setOffline(false)
    let recovered = false
    if (boundary) { await page.getByRole('button', { name: '다시 불러오기' }).click(); recovered = await page.getByText('2026-10').waitFor({ timeout: 8000 }).then(() => true, () => false) }
    rec({ case: `offline-lazy-chunk-${boundary ? 'after' : 'before'}`, main_elements: mainCount, nav_elements: navCount, alert: alertText, recovered_after_reload: recovered })
  })
}

test('쓰기 도중 타임아웃: 서버는 반영했는데 화면은 실패. 같은 멱등키로 재제출하면 한 번만 반영', async ({ page, request }) => {
  await page.goto('/stocks/ITM-00013'); const qty = Number(await page.getByTestId('qty').innerText())
  await setTimeoutMs(page, 1000); await delay(request, 2500)
  await page.getByLabel('증감 수량').fill('5'); await page.getByLabel('사유').fill('타임아웃 재제출 시험')
  await page.getByRole('button', { name: '조정 요청' }).click()
  await expect(page.getByRole('alert')).toContainText('1초 안에 응답하지 않았다')
  await delay(request, 0)
  await page.getByRole('button', { name: '조정 요청' }).click()     // 입력을 바꾸지 않았으므로 같은 멱등키
  await expect(page.getByTestId('version')).toHaveText('2')
  const after = Number(await page.getByTestId('qty').innerText())
  const stats = await (await request.get(`${API}/__stats`)).json()
  rec({ case: 'write-timeout-resubmit', qty_before: qty, qty_after: after, applied_delta: after - qty, server_adjust_calls: stats.adjustCalls })
  expect(after - qty).toBe(5)
})

import { expect, test } from '@playwright/test'

const API = 'http://localhost:4010'
test.beforeEach(async ({ request, page }) => {
  await request.post(`${API}/__reset`, { data: {} })
  await page.goto('/')
  await page.evaluate(() => localStorage.clear())
})

async function login(page: import('@playwright/test').Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin')
  await page.getByLabel('비밀번호').fill('admin-pass')
  await page.getByRole('button', { name: '로그인' }).click()
  await expect(page.getByRole('heading', { name: '재고 목록' })).toBeVisible()
}

test('1. 로그인: 틀리면 오류, 맞으면 재고 목록', async ({ page }) => {
  await page.goto('/stocks')
  await expect(page).toHaveURL(/\/login$/)                       // 비로그인은 로그인으로
  await page.getByLabel('아이디').fill('admin')
  await page.getByLabel('비밀번호').fill('wrong')
  await page.getByRole('button', { name: '로그인' }).click()
  await expect(page.getByRole('alert')).toContainText('맞지 않는다')
  await page.getByLabel('비밀번호').fill('admin-pass')
  await page.getByRole('button', { name: '로그인' }).click()
  await expect(page.getByRole('heading', { name: '재고 목록' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'ITM-00001' })).toBeVisible()
  await page.reload()                                              // 새로고침 뒤에도 리프레시 토큰으로 세션 유지
  await expect(page.getByRole('heading', { name: '재고 목록' })).toBeVisible()
})

test('2. 재고 조정 성공: 수량·버전 갱신, 수불 이력에 ADJ', async ({ page }) => {
  await login(page)
  await page.getByLabel('검색').fill('ITM-00007'); await page.getByRole('button', { name: '검색' }).click()
  await page.getByRole('link', { name: 'ITM-00007' }).click()
  const qty = Number(await page.getByTestId('qty').innerText())
  await page.getByLabel('증감 수량').fill('5')
  await page.getByLabel('사유').fill('실사 차이 보정')
  await page.getByRole('button', { name: '조정 요청' }).click()
  await expect(page.getByTestId('qty')).toHaveText(String(qty + 5))
  await expect(page.getByTestId('version')).toHaveText('2')
  await expect(page.getByText(/^ADJ-/)).toBeVisible()
})

test('3. 충돌 409: 안내 → 최신 값으로 갱신 → 재제출 성공', async ({ page, request }) => {
  await login(page)
  await page.goto('/stocks/ITM-00007')
  const qty = Number(await page.getByTestId('qty').innerText())
  await request.post(`${API}/__bump/ITM-00007`, { data: {} })    // 다른 사용자가 먼저 수정
  await page.getByLabel('증감 수량').fill('5')
  await page.getByLabel('사유').fill('실사 차이 보정')
  await page.getByRole('button', { name: '조정 요청' }).click()
  await expect(page.getByText(/다른 사용자가 먼저 수정했다/)).toBeVisible()
  await page.getByRole('button', { name: '최신 값으로 갱신' }).click()
  await expect(page.getByTestId('version')).toHaveText('2')
  await expect(page.getByTestId('qty')).toHaveText(String(qty + 1))
  await page.getByRole('button', { name: '조정 요청' }).click()
  await expect(page.getByTestId('version')).toHaveText('3')
  await expect(page.getByTestId('qty')).toHaveText(String(qty + 6))
})

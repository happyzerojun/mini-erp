// 1만 행 목록: 전부 렌더 vs 가상 스크롤. 클릭부터 두 프레임 뒤까지의 시간(앱이 측정)을 5회씩 모은다.
import { expect, test } from '@playwright/test'
import { writeFileSync } from 'node:fs'

test('1만 행 렌더 시간', async ({ page, request }) => {
  await request.post('http://localhost:4010/__reset', { data: {} })
  await page.goto('/login'); await page.evaluate(() => localStorage.clear())
  await page.getByLabel('아이디').fill('admin'); await page.getByLabel('비밀번호').fill('admin-pass'); await page.getByRole('button', { name: '로그인' }).click()
  await page.getByRole('link', { name: '대량 목록' }).click()
  await expect(page.getByTestId('row-count')).toContainText('전체 10000건', { timeout: 20000 })
  const read = async () => { await expect(page.getByTestId('render-ms')).toHaveText(/렌더 \d+ms/); const t = await page.getByTestId('render-ms').innerText(); return Number(t.match(/\d+/)![0]) }
  const plain: number[] = [], virt: number[] = []
  for (let i = 0; i < 5; i++) {
    await page.getByRole('button', { name: '가상 스크롤' }).click(); virt.push(await read())
    await page.getByRole('button', { name: '전부 렌더' }).click(); plain.push(await read())
  }
  const plainRows = await page.locator('.vrow').count()
  await page.getByRole('button', { name: '가상 스크롤' }).click(); await read()
  const virtRows = await page.locator('.vrow').count()
  await page.locator('.scroll').evaluate((el) => { el.scrollTop = 160000 })
  await page.waitForTimeout(200)
  const virtRowsAfterScroll = await page.locator('.vrow').count()
  const firstVisible = await page.locator('.vrow span').first().innerText()
  const med = (a: number[]) => [...a].sort((x, y) => x - y)[Math.floor(a.length / 2)]
  const res = { rows: 10000, plain_ms: plain, virtual_ms: virt, plain_median_ms: med(plain), virtual_median_ms: med(virt), plain_dom_rows: plainRows, virtual_dom_rows: virtRows, virtual_dom_rows_after_scroll: virtRowsAfterScroll, first_row_after_scroll: firstVisible }
  writeFileSync('results/virtual_scroll.json', JSON.stringify(res, null, 1))
  console.log(JSON.stringify(res))
})

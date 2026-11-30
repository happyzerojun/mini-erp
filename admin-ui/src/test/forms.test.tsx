import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { http, HttpResponse, delay } from 'msw'
import { StockDetailPage } from '../pages/StockDetailPage'
import { validate } from '../components/AdjustForm'
import { loggedIn, renderWith } from './utils'
import { server, state, BASE } from './server'

const page = () => renderWith(<Routes><Route path="/stocks/:code" element={<StockDetailPage />} /></Routes>, '/stocks/ITM-00007')
async function fill(delta: string, reason: string) {
  const u = userEvent.setup()
  await u.type(await screen.findByLabelText('증감 수량'), delta)
  await u.type(screen.getByLabelText('사유'), reason)
  return u
}

describe('validate()', () => {
  it.each([['', '충분한 사유입니다', 'delta'], ['0', '충분한 사유입니다', 'delta'], ['1.5', '충분한 사유입니다', 'delta'], ['1001', '충분한 사유입니다', 'delta'], ['5', '짧음', 'reason']])('delta=%s reason=%s → %s 오류', (d, r, field) => {
    expect(validate(d, r)).toHaveProperty(field)
  })
  it('정상 값은 오류가 없다', () => expect(validate('-5', '실사 차이 보정')).toEqual({}))
})

describe('재고 조정 폼', () => {
  it('입력이 틀리면 요청을 보내지 않고 오류를 보여 준다', async () => {
    await loggedIn(); page()
    const u = await fill('0', '짧음')
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    expect(await screen.findAllByRole('alert')).toHaveLength(2)
    expect(state.stats.adjustCalls).toBe(0)
  })
  it('성공하면 수량과 버전이 갱신되고 수불 이력에 ADJ 가 보인다', async () => {
    await loggedIn(); page()
    const before = Number((await screen.findByTestId('qty')).textContent)
    const u = await fill('5', '실사 차이 보정')
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    await waitFor(() => expect(screen.getByTestId('qty')).toHaveTextContent(String(before + 5)))
    expect(screen.getByTestId('version')).toHaveTextContent('2')
    expect(await screen.findByText(/^ADJ-/)).toBeInTheDocument()
  })
  it('중복 제출 방지: 서버에 도달한 조정 요청은 1건', async () => {
    await loggedIn(); page()
    let hits = 0
    server.use(http.post(`${BASE}/stocks/:code/adjustments`, async () => { hits++; await delay(150); return HttpResponse.json({ code: 'ITM-00007', name: 'x', qty: 1, version: 2, updatedAt: '2026-11-01T00:00:00Z' }) }))
    const u = await fill('5', '실사 차이 보정')
    const b = screen.getByRole('button', { name: '조정 요청' })
    await Promise.all([u.click(b), u.click(b), u.click(b)])
    await waitFor(() => expect(screen.getByRole('button', { name: '조정 요청' })).toBeEnabled())
    expect(hits).toBe(1)
  })
  it('409 이면 충돌 안내를 보여 주고, 최신 값으로 갱신한 뒤 다시 제출하면 성공한다', async () => {
    await loggedIn(); page()
    await screen.findByTestId('qty')
    state.byCode.get('ITM-00007')!.version = 3            // 다른 사용자가 먼저 수정
    state.byCode.get('ITM-00007')!.qty += 10
    const u = await fill('5', '실사 차이 보정')
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    const alert = await screen.findByText(/다른 사용자가 먼저 수정했다/)
    expect(alert).toHaveTextContent('버전 3')
    await u.click(screen.getByRole('button', { name: '최신 값으로 갱신' }))
    await waitFor(() => expect(screen.getByTestId('version')).toHaveTextContent('3'))
    expect(screen.queryByText(/다른 사용자가 먼저/)).toBeNull()
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    await waitFor(() => expect(screen.getByTestId('version')).toHaveTextContent('4'))
  })
  it('마감된 기간이면 서버 메시지를 그대로 보여 준다', async () => {
    await loggedIn(); renderWith(<Routes><Route path="/stocks/:code" element={<StockDetailPage />} /></Routes>, '/stocks/CLS-00001')
    const u = await fill('5', '실사 차이 보정')
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    const form = screen.getByRole('form', { name: '재고 조정' })
    expect(await within(form).findByText('마감된 기간이라 조정할 수 없다')).toBeInTheDocument()
  })
})

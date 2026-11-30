import { describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { http, HttpResponse } from 'msw'
import { StockListPage } from '../pages/StockListPage'
import { StockDetailPage } from '../pages/StockDetailPage'
import { PeriodsPage } from '../pages/PeriodsPage'
import { LoginPage } from '../pages/LoginPage'
import { AuthProvider } from '../auth'
import { loggedIn, renderWith } from './utils'
import { server, BASE } from './server'

describe('재고 목록', () => {
  it('서버 페이지를 그리고 다음 쪽을 요청한다', async () => {
    await loggedIn(); renderWith(<StockListPage />)
    expect(await screen.findByText('CLS-00001')).toBeInTheDocument()
    expect(screen.getByText(/1 \/ 4 쪽 \(총 63건\)/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: '다음' }))
    expect(await screen.findByText('ITM-00018')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '이전' })).toBeEnabled()
  })
  it('검색어를 서버로 보내고 결과만 보여 준다', async () => {
    await loggedIn(); const seen: string[] = []
    server.use(http.get(`${BASE}/stocks`, ({ request }) => { seen.push(new URL(request.url).search); return undefined }))
    renderWith(<StockListPage />)
    await screen.findByText('CLS-00001')
    await userEvent.type(screen.getByLabelText('검색'), 'ITM-00007{Enter}')
    await waitFor(() => expect(screen.queryByText('CLS-00001')).toBeNull())
    expect(screen.getByText('ITM-00007')).toBeInTheDocument()
    expect(seen.some((s) => s.includes('q=ITM-00007'))).toBe(true)
  })
  it('서버가 500 을 주면 오류와 다시 시도 버튼을 보여 준다', async () => {
    await loggedIn()
    let n = 0
    server.use(http.get(`${BASE}/stocks`, () => (n++ === 0 ? HttpResponse.json({ message: '서버 오류' }, { status: 500 }) : undefined)))
    renderWith(<StockListPage />)
    expect(await screen.findByText('서버 오류')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: '다시 시도' }))
    expect(await screen.findByText('CLS-00001')).toBeInTheDocument()
  })
})

describe('조정 뒤 캐시 무효화', () => {
  it('상세에서 조정하면 목록 쿼리가 다시 호출된다', async () => {
    await loggedIn()
    let listCalls = 0
    server.use(http.get(`${BASE}/stocks`, () => { listCalls++; return undefined }))
    const { qc } = renderWith(<><StockListPage /><Routes><Route path="/stocks/:code" element={<StockDetailPage />} /></Routes></>, '/stocks/ITM-00007')
    await screen.findByText('CLS-00001')
    const before = listCalls
    const u = userEvent.setup()
    await u.type(await screen.findByLabelText('증감 수량'), '3'); await u.type(screen.getByLabelText('사유'), '캐시 무효화 시험')
    await u.click(screen.getByRole('button', { name: '조정 요청' }))
    await waitFor(() => expect(listCalls).toBeGreaterThan(before))
    expect(qc.getQueryState(['stock', 'ITM-00007'])?.status).toBe('success')
  })
})

describe('월 마감', () => {
  it('기간별 상태를 보여 준다', async () => {
    await loggedIn(); renderWith(<PeriodsPage />)
    expect(await screen.findByText('2026-10')).toBeInTheDocument()
    expect(screen.getAllByText('마감')).toHaveLength(2)
    expect(screen.getByText('진행 중')).toBeInTheDocument()
  })
})

describe('로그인', () => {
  it('틀린 비밀번호면 오류를 보여 준다', async () => {
    renderWith(<AuthProvider><LoginPage /></AuthProvider>)
    await userEvent.type(screen.getByLabelText('아이디'), 'admin'); await userEvent.type(screen.getByLabelText('비밀번호'), 'wrong')
    await userEvent.click(screen.getByRole('button', { name: '로그인' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('맞지 않는다')
  })
  it('맞으면 리프레시 토큰을 저장한다', async () => {
    renderWith(<AuthProvider><LoginPage /></AuthProvider>)
    await userEvent.type(screen.getByLabelText('아이디'), 'admin'); await userEvent.type(screen.getByLabelText('비밀번호'), 'admin-pass')
    await userEvent.click(screen.getByRole('button', { name: '로그인' }))
    await waitFor(() => expect(localStorage.getItem('refreshToken')).toMatch(/^rt-/))
  })
})

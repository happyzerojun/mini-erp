import { describe, expect, it, vi } from 'vitest'
import { http, HttpResponse, delay } from 'msw'
import { createClient } from '../api/client'
import { server, state, BASE } from './server'

const make = (o: Partial<Parameters<typeof createClient>[0]> = {}) => createClient({ baseUrl: BASE, timeoutMs: 1000, ...o })

describe('client: 401 → refresh 큐', () => {
  it('만료된 토큰으로 동시에 5개를 보내도 refresh 는 1회', async () => {
    const c = make(); await c.login('admin', 'admin-pass')
    for (const t of state.tokens.values()) t.exp = 0
    const res = await Promise.all(Array.from({ length: 5 }, () => c.request<{ total: number }>('/stocks', { query: { size: 1 } })))
    expect(res.every((r) => r.total === 63)).toBe(true)
    expect(c.refreshCalls).toBe(1)
    expect(state.stats.refreshCalls).toBe(1)
  })
  it('refresh 가 실패하면 onLogout 을 한 번 부르고 모든 요청이 401 로 끝난다', async () => {
    const onLogout = vi.fn(); const c = make({ onLogout }); await c.login('admin', 'admin-pass')
    for (const t of state.tokens.values()) t.exp = 0
    ;(state.refresh as Map<string, unknown>).clear()
    const rs = await Promise.allSettled(Array.from({ length: 4 }, () => c.request('/periods')))
    expect(rs.every((r) => r.status === 'rejected' && (r.reason as { status: number }).status === 401)).toBe(true)
    expect(onLogout).toHaveBeenCalledTimes(1)
    expect(c.hasSession()).toBe(false)
  })
  it('토큰이 아직 유효하면 refresh 를 부르지 않는다', async () => {
    const c = make(); await c.login('admin', 'admin-pass')
    await c.request('/periods'); await c.request('/periods')
    expect(state.stats.refreshCalls).toBe(0)
  })
})

describe('client: 느림과 끊김', () => {
  it('응답이 타임아웃보다 늦으면 TIMEOUT', async () => {
    server.use(http.get(`${BASE}/periods`, async () => { await delay(300); return HttpResponse.json([]) }))
    const c = make({ timeoutMs: 100 }); await c.login('admin', 'admin-pass')
    await expect(c.request('/periods')).rejects.toMatchObject({ status: 0, code: 'TIMEOUT' })
  })
  it('연결이 끊기면 NETWORK', async () => {
    server.use(http.get(`${BASE}/periods`, () => HttpResponse.error()))
    const c = make(); await c.login('admin', 'admin-pass')
    await expect(c.request('/periods')).rejects.toMatchObject({ status: 0, code: 'NETWORK' })
  })
})

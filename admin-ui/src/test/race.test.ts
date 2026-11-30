// 망가뜨리기 1: 동시 401 refresh 경합. 결과는 results/race.json 에 기록한다.
import { describe, expect, it, vi } from 'vitest'
import { writeFileSync, mkdirSync } from 'node:fs'
import { createClient } from '../api/client'
import { state, BASE } from './server'

async function trial(strategy: 'queue' | 'naive', n: number) {
  const onLogout = vi.fn()
  const c = createClient({ baseUrl: BASE, timeoutMs: 2000, refreshStrategy: strategy, onLogout })
  await c.login('admin', 'admin-pass')
  for (const t of state.tokens.values()) t.exp = 0
  state.stats.refreshCalls = 0; state.stats.refreshFailures = 0
  const rs = await Promise.allSettled(Array.from({ length: n }, () => c.request('/periods')))
  return { clientRefreshCalls: c.refreshCalls, serverRefreshCalls: state.stats.refreshCalls, serverRefreshFailures: state.stats.refreshFailures,
    fulfilled: rs.filter((r) => r.status === 'fulfilled').length, loggedOut: onLogout.mock.calls.length > 0, sessionKept: c.hasSession() }
}

describe('동시 401 경합 (5회 반복)', () => {
  it('queue 와 naive 를 동시 요청 2·5·10개로 비교한다', async () => {
    const out: Record<string, unknown[]> = {}
    for (const strategy of ['naive', 'queue'] as const) for (const n of [2, 5, 10]) {
      const rows = []
      for (let i = 0; i < 5; i++) rows.push(await trial(strategy, n))
      out[`${strategy}-${n}`] = rows
      if (strategy === 'queue') for (const r of rows) expect(r).toMatchObject({ clientRefreshCalls: 1, serverRefreshCalls: 1, serverRefreshFailures: 0, fulfilled: n, loggedOut: false, sessionKept: true })
    }
    mkdirSync('results', { recursive: true })
    writeFileSync('results/race.json', JSON.stringify(out, null, 1))
  })
})

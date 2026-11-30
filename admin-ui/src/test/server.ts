import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { createState, handle, type MockState } from '../../mock/core.mjs'

// 목 구현(mock/core.mjs)을 MSW 로 감싼다. HTTP 목 서버(E2E 용)와 같은 코드라서 계약이 한 곳에만 있다.
export let state: MockState = createState({ total: 60 })
export const resetState = (o: Parameters<typeof createState>[0] = {}) => { state = createState({ total: 60, ...o }); return state }
export const BASE = 'http://localhost:4010'

export const server = setupServer(
  http.all(`${BASE}/*`, async ({ request }) => {
    const url = new URL(request.url)
    let body: unknown
    try { body = request.method === 'GET' ? undefined : await request.json() } catch { body = undefined }
    const out = handle(state, { method: request.method, path: url.pathname, query: Object.fromEntries(url.searchParams), headers: Object.fromEntries(request.headers), body })
    return HttpResponse.json(out.body as object, { status: out.status })
  }),
)

// AI와 함께 작성한 코드다. 설계와 검증은 직접 했다.
import type { components } from './schema'

export type Stock = components['schemas']['Stock']
export type StockPage = components['schemas']['StockPage']
export type Movement = components['schemas']['Movement']
export type MovementPage = components['schemas']['MovementPage']
export type Period = components['schemas']['Period']
export type TokenPair = components['schemas']['TokenPair']
export type Conflict = components['schemas']['Conflict']

export class ApiError extends Error {
  status: number
  code?: string
  body?: unknown
  constructor(status: number, message: string, code?: string, body?: unknown) {
    super(message)
    this.status = status
    this.code = code
    this.body = body
  }
}

type Opts = { method?: string; body?: unknown; query?: Record<string, string | number | undefined>; headers?: Record<string, string>; auth?: boolean }

export interface ClientConfig {
  baseUrl: string
  /** queue: 동시에 401 이 와도 refresh 는 1회. naive: 요청마다 각자 refresh (망가뜨리기 시험용) */
  refreshStrategy?: 'queue' | 'naive'
  /** 0 이면 타임아웃 없음 */
  timeoutMs?: number
  onLogout?: () => void
  storage?: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
}

export function createClient(cfg: ClientConfig) {
  const strategy = cfg.refreshStrategy ?? 'queue'
  const store = cfg.storage ?? localStorage
  const timeoutMs = () => cfg.timeoutMs ?? Number(store.getItem('apiTimeoutMs') ?? 8000)
  let access: string | null = null
  let inflight: Promise<void> | null = null
  let refreshCalls = 0

  const setTokens = (t: TokenPair) => { access = t.accessToken; store.setItem('refreshToken', t.refreshToken) }
  const clear = () => { access = null; store.removeItem('refreshToken') }

  async function raw(path: string, o: Opts, withAuth: boolean): Promise<Response> {
    const url = new URL(path, cfg.baseUrl)
    Object.entries(o.query ?? {}).forEach(([k, v]) => v !== undefined && v !== '' && url.searchParams.set(k, String(v)))
    if (typeof navigator !== 'undefined' && navigator.onLine === false && store.getItem('failFastOffline') !== '0') throw new ApiError(0, '오프라인이라 요청하지 않았다', 'OFFLINE')   // 끊긴 연결에서 타임아웃까지 기다리지 않는다
    const ctrl = new AbortController()
    const ms = timeoutMs()
    const timer = ms > 0 ? setTimeout(() => ctrl.abort(), ms) : undefined
    try {
      return await fetch(url, {
        method: o.method ?? 'GET', signal: ctrl.signal,
        headers: { ...(o.body !== undefined ? { 'content-type': 'application/json' } : {}), ...(withAuth && access ? { authorization: `Bearer ${access}` } : {}), ...o.headers },
        body: o.body !== undefined ? JSON.stringify(o.body) : undefined,
      })
    } catch (e) {
      if (ctrl.signal.aborted) throw new ApiError(0, `서버가 ${ms / 1000}초 안에 응답하지 않았다`, 'TIMEOUT')
      throw new ApiError(0, '서버에 연결할 수 없다', 'NETWORK')
    } finally { if (timer) clearTimeout(timer) }
  }

  async function parse<T>(res: Response): Promise<T> {
    const text = await res.text()
    const body = text ? JSON.parse(text) : undefined
    if (!res.ok) throw new ApiError(res.status, body?.message ?? res.statusText, body?.code, body)
    return body as T
  }

  async function doRefresh(): Promise<void> {
    refreshCalls++
    const rt = store.getItem('refreshToken')
    if (!rt) { clear(); throw new ApiError(401, '로그인이 필요하다', 'NO_REFRESH') }
    const res = await raw('/auth/refresh', { method: 'POST', body: { refreshToken: rt } }, false)
    if (!res.ok) { clear(); cfg.onLogout?.(); throw new ApiError(401, '세션이 만료되었다', 'REFRESH_FAILED') }
    setTokens(await res.json())
  }

  function refresh(): Promise<void> {
    if (strategy === 'naive') return doRefresh()
    if (!inflight) inflight = doRefresh().finally(() => { inflight = null })
    return inflight
  }

  async function request<T>(path: string, o: Opts = {}): Promise<T> {
    const withAuth = o.auth !== false
    let res = await raw(path, o, withAuth)
    if (res.status === 401 && withAuth) {
      await refresh()
      res = await raw(path, o, withAuth)
    }
    return parse<T>(res)
  }

  return {
    request, refresh,
    get refreshCalls() { return refreshCalls },
    hasSession: () => !!store.getItem('refreshToken'),
    async login(username: string, password: string) { setTokens(await request<TokenPair>('/auth/login', { method: 'POST', body: { username, password }, auth: false })) },
    logout() { clear() },
    setAccessTokenForTest(t: string | null) { access = t },
  }
}

export type Client = ReturnType<typeof createClient>
export const BASE_URL = import.meta.env.VITE_API_URL ?? 'http://localhost:4010'
const listeners = new Set<() => void>()
export const onLogout = (fn: () => void) => { listeners.add(fn); return () => { listeners.delete(fn) } }
export const api = createClient({ baseUrl: BASE_URL, onLogout: () => listeners.forEach((f) => f()) })

export const stockApi = {
  list: (p: { page: number; size: number; q?: string; status?: string }) => api.request<StockPage>('/stocks', { query: p }),
  get: (code: string) => api.request<Stock>(`/stocks/${code}`),
  movements: (code: string, page: number, size = 10) => api.request<MovementPage>(`/stocks/${code}/movements`, { query: { page, size } }),
  adjust: (code: string, body: { delta: number; reason: string; expectedVersion: number }, key: string) =>
    api.request<Stock>(`/stocks/${code}/adjustments`, { method: 'POST', body, headers: { 'Idempotency-Key': key } }),
  periods: () => api.request<Period[]>('/periods'),
}

import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, onLogout } from './api/client'

type Status = 'loading' | 'in' | 'out'
const Ctx = createContext<{ status: Status; login: (u: string, p: string) => Promise<void>; logout: () => void } | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<Status>(api.hasSession() ? 'loading' : 'out')
  useEffect(() => onLogout(() => setStatus('out')), [])
  useEffect(() => {
    if (status !== 'loading') return
    api.refresh().then(() => setStatus('in'), () => setStatus('out'))   // 새로고침 뒤에도 리프레시 토큰으로 세션 복구
  }, [status])
  const login = useCallback(async (u: string, p: string) => { await api.login(u, p); setStatus('in') }, [])
  const logout = useCallback(() => { api.logout(); setStatus('out') }, [])
  const v = useMemo(() => ({ status, login, logout }), [status, login, logout])
  return <Ctx.Provider value={v}>{children}</Ctx.Provider>
}
export const useAuth = () => { const c = useContext(Ctx); if (!c) throw new Error('AuthProvider 밖'); return c }

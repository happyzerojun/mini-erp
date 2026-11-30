import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '../auth'

export function LoginPage() {
  const { login } = useAuth()
  const nav = useNavigate()
  const [u, setU] = useState('')
  const [p, setP] = useState('')
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState(false)
  async function submit(e: FormEvent) {
    e.preventDefault()
    if (busy) return
    setBusy(true); setErr('')
    try { await login(u, p); nav('/stocks') } catch (x) { setErr(x instanceof Error ? x.message : '로그인 실패') } finally { setBusy(false) }
  }
  return (
    <main className="login">
      <h1>미니 ERP 관리</h1>
      <form onSubmit={submit}>
        <label>아이디<input value={u} onChange={(e) => setU(e.target.value)} autoComplete="username" required /></label>
        <label>비밀번호<input type="password" value={p} onChange={(e) => setP(e.target.value)} autoComplete="current-password" required /></label>
        <button type="submit" disabled={busy}>{busy ? '로그인 중…' : '로그인'}</button>
        {err && <p role="alert" className="error">{err}</p>}
      </form>
    </main>
  )
}

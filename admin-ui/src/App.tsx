import { lazy, Suspense } from 'react'
import { NavLink, Navigate, Route, Routes, Outlet } from 'react-router-dom'
import { useAuth } from './auth'
import { useOnline } from './useOnline'
import { ErrorBoundary } from './components/ErrorBoundary'
import { LoginPage } from './pages/LoginPage'
import { StockListPage } from './pages/StockListPage'
const StockDetailPage = lazy(() => import('./pages/StockDetailPage').then((m) => ({ default: m.StockDetailPage })))
const PeriodsPage = lazy(() => import('./pages/PeriodsPage').then((m) => ({ default: m.PeriodsPage })))
const BulkPage = lazy(() => import('./pages/BulkPage').then((m) => ({ default: m.BulkPage })))

function Shell() {
  const { logout } = useAuth()
  const online = useOnline()
  return (
    <>
      {!online && <div role="status" className="banner">오프라인이다. 연결되면 다시 불러온다.</div>}
      <header className="top">
        <nav aria-label="주 메뉴">
          <NavLink to="/stocks">재고</NavLink>
          <NavLink to="/periods">월 마감</NavLink>
          <NavLink to="/bulk">대량 목록</NavLink>
        </nav>
        <button onClick={logout}>로그아웃</button>
      </header>
      <main><ErrorBoundary><Suspense fallback={<p role="status">불러오는 중…</p>}><Outlet /></Suspense></ErrorBoundary></main>
    </>
  )
}

function Protected() {
  const { status } = useAuth()
  if (status === 'loading') return <p role="status">세션을 확인하는 중</p>
  return status === 'in' ? <Shell /> : <Navigate to="/login" replace />
}

export function App() {
  const { status } = useAuth()
  return (
    <Routes>
      <Route path="/login" element={status === 'in' ? <Navigate to="/stocks" replace /> : <LoginPage />} />
      <Route element={<Protected />}>
        <Route path="/stocks" element={<StockListPage />} />
        <Route path="/stocks/:code" element={<StockDetailPage />} />
        <Route path="/periods" element={<PeriodsPage />} />
        <Route path="/bulk" element={<BulkPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/stocks" replace />} />
    </Routes>
  )
}

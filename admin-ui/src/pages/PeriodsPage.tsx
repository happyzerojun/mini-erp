import { usePeriods } from '../api/hooks'
import { QueryState } from '../components/QueryState'

export function PeriodsPage() {
  const q = usePeriods()
  return (
    <section>
      <h1>월 마감 상태</h1>
      <QueryState q={q}>{(rows) => (
        <ul className="periods">{rows.map((p) => (
          <li key={p.ym}><strong>{p.ym}</strong> <span className={p.status === 'CLOSED' ? 'tag closed' : 'tag open'}>{p.status === 'CLOSED' ? '마감' : '진행 중'}</span></li>
        ))}</ul>
      )}</QueryState>
    </section>
  )
}

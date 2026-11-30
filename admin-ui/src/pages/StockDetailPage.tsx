import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useMovements, useStock } from '../api/hooks'
import { QueryState } from '../components/QueryState'
import { AdjustForm } from '../components/AdjustForm'

function Movements({ code }: { code: string }) {
  const [page, setPage] = useState(0)
  const q = useMovements(code, page)
  return (
    <>
      <h2>수불 이력</h2>
      <QueryState q={q}>{(d) => (
        <>
          <table>
            <caption className="sr">수불 이력, 총 {d.total}건</caption>
            <thead><tr><th scope="col">월</th><th scope="col">구분</th><th scope="col" className="num">수량</th><th scope="col">참조</th></tr></thead>
            <tbody>{d.items.map((r) => <tr key={r.id}><td>{r.ym}</td><td>{r.kind}</td><td className="num">{r.qty}</td><td>{r.ref}</td></tr>)}</tbody>
          </table>
          <nav aria-label="수불 페이지" className="row">
            <button onClick={() => setPage((x) => x - 1)} disabled={page === 0}>이전</button>
            <span>{page + 1} / {Math.max(1, Math.ceil(d.total / d.size))} 쪽</span>
            <button onClick={() => setPage((x) => x + 1)} disabled={(page + 1) * d.size >= d.total}>다음</button>
          </nav>
        </>
      )}</QueryState>
    </>
  )
}

export function StockDetailPage() {
  const { code = '' } = useParams()
  const q = useStock(code)
  return (
    <section>
      <p><Link to="/stocks">← 목록</Link></p>
      <QueryState q={q}>{(s) => (
        <>
          <h1>{s.name} <small>{s.code}</small></h1>
          <dl className="facts"><dt>수량</dt><dd data-testid="qty">{s.qty}</dd><dt>버전</dt><dd data-testid="version">{s.version}</dd></dl>
          <AdjustForm stock={s} />
          <Movements code={s.code} />
        </>
      )}</QueryState>
    </section>
  )
}

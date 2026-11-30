import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { useStocks } from '../api/hooks'
import { QueryState } from '../components/QueryState'

const SIZE = 20
export function StockListPage() {
  const [page, setPage] = useState(0)
  const [q, setQ] = useState('')
  const [draft, setDraft] = useState('')
  const [status, setStatus] = useState('ALL')
  const query = useStocks({ page, size: SIZE, q, status })
  function search(e: FormEvent) { e.preventDefault(); setQ(draft.trim()); setPage(0) }
  return (
    <section>
      <h1>재고 목록</h1>
      <form onSubmit={search} className="row" role="search">
        <label>검색<input value={draft} onChange={(e) => setDraft(e.target.value)} placeholder="코드 또는 이름" /></label>
        <label>상태
          <select value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="ALL">전체</option><option value="LOW">부족(20 미만)</option><option value="OUT">품절</option>
          </select>
        </label>
        <button type="submit">검색</button>
      </form>
      <QueryState q={query}>{(d) => (
        <>
          <table>
            <caption className="sr">재고 목록, 총 {d.total}건</caption>
            <thead><tr><th scope="col">코드</th><th scope="col">이름</th><th scope="col" className="num">수량</th><th scope="col" className="num">버전</th></tr></thead>
            <tbody>{d.items.map((s) => (
              <tr key={s.code}><td><Link to={`/stocks/${s.code}`}>{s.code}</Link></td><td>{s.name}</td><td className="num">{s.qty}</td><td className="num">{s.version}</td></tr>
            ))}</tbody>
          </table>
          <nav aria-label="페이지" className="row">
            <button onClick={() => setPage((x) => x - 1)} disabled={page === 0}>이전</button>
            <span>{page + 1} / {Math.max(1, Math.ceil(d.total / SIZE))} 쪽 (총 {d.total}건)</span>
            <button onClick={() => setPage((x) => x + 1)} disabled={(page + 1) * SIZE >= d.total}>다음</button>
          </nav>
        </>
      )}</QueryState>
    </section>
  )
}

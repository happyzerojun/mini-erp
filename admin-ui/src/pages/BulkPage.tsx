import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useVirtualizer } from '@tanstack/react-virtual'
import { stockApi } from '../api/client'

const ROW = 32
type Mode = 'plain' | 'virtual'

export function BulkPage() {
  const q = useQuery({ queryKey: ['stocks', 'bulk'], queryFn: () => stockApi.list({ page: 0, size: 10000 }), staleTime: 60_000 })
  const [mode, setMode] = useState<Mode>('plain')
  const [ms, setMs] = useState<number | null>(null)
  const t0 = useRef(0)
  const items = q.data?.items ?? []
  const parent = useRef<HTMLDivElement>(null)
  const v = useVirtualizer({ count: mode === 'virtual' ? items.length : 0, getScrollElement: () => parent.current, estimateSize: () => ROW, overscan: 8 })

  useEffect(() => {      // 모드를 바꾼 클릭부터 두 프레임 뒤(그려진 뒤)까지의 시간
    if (!t0.current) return
    const id = requestAnimationFrame(() => requestAnimationFrame(() => { setMs(Math.round(performance.now() - t0.current)); t0.current = 0 }))
    return () => cancelAnimationFrame(id)
  }, [mode, q.data])

  function choose(m: Mode) { if (m === mode) return; t0.current = performance.now(); setMs(null); setMode(m) }
  if (q.isPending) return <p role="status">10,000건을 불러오는 중…</p>
  if (q.isError) return <p role="alert">{(q.error as Error).message} <button onClick={() => q.refetch()}>다시 시도</button></p>

  return (
    <section>
      <h1>대량 목록 (성능 시험)</h1>
      <div className="row" role="group" aria-label="렌더 방식">
        <button aria-pressed={mode === 'plain'} onClick={() => choose('plain')}>전부 렌더</button>
        <button aria-pressed={mode === 'virtual'} onClick={() => choose('virtual')}>가상 스크롤</button>
        <output data-testid="render-ms">{ms === null ? '측정 중…' : `렌더 ${ms}ms`}</output>
        <output data-testid="row-count">DOM 행 {mode === 'plain' ? items.length : v.getVirtualItems().length}개 / 전체 {items.length}건</output>
      </div>
      {mode === 'plain' ? (
        <div className="scroll" role="region" aria-label="재고 전체 목록" tabIndex={0}>
          {items.map((s) => <div className="vrow" key={s.code}><span>{s.code}</span><span>{s.name}</span><span className="num">{s.qty}</span></div>)}
        </div>
      ) : (
        <div className="scroll" ref={parent} role="region" aria-label="재고 전체 목록" tabIndex={0}>
          <div style={{ height: v.getTotalSize(), position: 'relative' }}>
            {v.getVirtualItems().map((r) => {
              const s = items[r.index]
              return <div className="vrow" key={s.code} style={{ position: 'absolute', top: 0, left: 0, right: 0, height: ROW, transform: `translateY(${r.start}px)` }}><span>{s.code}</span><span>{s.name}</span><span className="num">{s.qty}</span></div>
            })}
          </div>
        </div>
      )}
    </section>
  )
}

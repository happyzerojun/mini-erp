import type { UseQueryResult } from '@tanstack/react-query'
import type { ReactNode } from 'react'

/** 로딩, 오류(+다시 시도), 성공을 한 곳에서 처리한다. 서버가 느리거나 끊겨도 화면이 멈춘 채로 남지 않게 한다. */
export function QueryState<T>({ q, children }: { q: UseQueryResult<T>; children: (d: T) => ReactNode }) {
  if (q.isPending && q.fetchStatus === 'paused') return <p role="status">오프라인이라 대기 중이다. 연결되면 불러온다.</p>
  if (q.isPending) return <p role="status" aria-live="polite">불러오는 중…</p>
  if (q.isError) return (
    <div role="alert" className="error">
      <p>{q.error instanceof Error ? q.error.message : '오류가 났다'}</p>
      <button onClick={() => q.refetch()}>다시 시도</button>
    </div>
  )
  return <>{children(q.data)}{q.isFetching && <span className="muted" role="status"> 갱신 중…</span>}</>
}

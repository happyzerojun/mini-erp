import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError, stockApi } from './client'

export const keys = {
  stocks: (p: object) => ['stocks', p] as const,
  stock: (code: string) => ['stock', code] as const,
  movements: (code: string, page: number) => ['movements', code, page] as const,
  periods: ['periods'] as const,
}

export const useStocks = (p: { page: number; size: number; q: string; status: string }) =>
  useQuery({ queryKey: keys.stocks(p), queryFn: () => stockApi.list(p), placeholderData: keepPreviousData })

export const useStock = (code: string) => useQuery({ queryKey: keys.stock(code), queryFn: () => stockApi.get(code) })

export const useMovements = (code: string, page: number) =>
  useQuery({ queryKey: keys.movements(code, page), queryFn: () => stockApi.movements(code, page), placeholderData: keepPreviousData })

export const usePeriods = () => useQuery({ queryKey: keys.periods, queryFn: stockApi.periods, staleTime: 60_000 })

export function useAdjust(code: string) {
  const qc = useQueryClient()
  return useMutation({
    // 쓰기는 오프라인에서 조용히 대기시키지 않고 바로 실패시킨다(연결이 돌아왔을 때 모르는 사이에 실행되는 것을 막는다). 실험용: localStorage.mutationPaused=1 이면 TanStack 기본(대기)
    networkMode: typeof localStorage !== 'undefined' && localStorage.getItem('mutationPaused') === '1' ? 'online' : 'always',
    mutationFn: (v: { delta: number; reason: string; expectedVersion: number; key: string }) =>
      stockApi.adjust(code, { delta: v.delta, reason: v.reason, expectedVersion: v.expectedVersion }, v.key),
    onSuccess: (stock) => {
      qc.setQueryData(keys.stock(code), stock)                       // 응답으로 상세를 바로 갱신
      qc.invalidateQueries({ queryKey: ['movements', code] })        // 수불 이력은 다시 받는다
      qc.invalidateQueries({ queryKey: ['stocks'] })                 // 목록(서버 페이징)도 무효화
    },
  })
}

export const isConflict = (e: unknown) => e instanceof ApiError && e.status === 409

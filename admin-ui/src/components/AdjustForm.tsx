import { useRef, useState, type FormEvent } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { isConflict, keys, useAdjust } from '../api/hooks'
import type { Conflict, Stock } from '../api/client'
import { ApiError } from '../api/client'

export function validate(delta: string, reason: string) {
  const errors: { delta?: string; reason?: string } = {}
  const n = Number(delta)
  if (delta.trim() === '' || !Number.isInteger(n)) errors.delta = '정수를 입력해야 한다'
  else if (n === 0) errors.delta = '0은 조정할 수 없다'
  else if (Math.abs(n) > 1000) errors.delta = '절댓값 1000 이하만 가능하다'
  const len = reason.trim().length
  if (len < 5) errors.reason = '사유는 5자 이상이어야 한다'
  else if (reason.length > 200) errors.reason = '사유는 200자 이하여야 한다'
  return errors
}

export function AdjustForm({ stock }: { stock: Stock }) {
  const qc = useQueryClient()
  const m = useAdjust(stock.code)
  const [delta, setDelta] = useState('')
  const [reason, setReason] = useState('')
  const [errors, setErrors] = useState<ReturnType<typeof validate>>({})
  const [conflict, setConflict] = useState<Conflict | null>(null)
  const [serverError, setServerError] = useState('')
  const [done, setDone] = useState('')
  const key = useRef(crypto.randomUUID())
  const locked = useRef(false)

  const touch = (fn: () => void) => { fn(); if (serverError || conflict) key.current = crypto.randomUUID() }   // 내용을 바꾸면 새 멱등키

  function submit(e: FormEvent) {
    e.preventDefault()
    if (locked.current || m.isPending) return                      // 중복 제출 방지: 더블 클릭, Enter 연타
    const er = validate(delta, reason)
    setErrors(er); setServerError(''); setDone('')
    if (er.delta || er.reason) return
    locked.current = true
    m.mutate({ delta: Number(delta), reason: reason.trim(), expectedVersion: stock.version, key: key.current }, {
      onSuccess: (s) => { setDone(`반영했다. 현재 수량 ${s.qty}`); setDelta(''); setReason(''); setConflict(null); key.current = crypto.randomUUID() },
      onError: (err) => {
        if (isConflict(err)) setConflict((err as ApiError).body as Conflict)
        else setServerError(err instanceof Error ? err.message : '요청에 실패했다')
      },
      onSettled: () => { locked.current = false },
    })
  }

  function reload() {
    if (!conflict) return
    qc.setQueryData(keys.stock(stock.code), { ...stock, qty: conflict.currentQty, version: conflict.currentVersion })
    qc.invalidateQueries({ queryKey: keys.stock(stock.code) })
    qc.invalidateQueries({ queryKey: ['movements', stock.code] })
    key.current = crypto.randomUUID()
    setConflict(null)
  }

  return (
    <form onSubmit={submit} noValidate aria-label="재고 조정" className="adjust">
      <h2>재고 조정</h2>
      <label>증감 수량<input inputMode="numeric" value={delta} onChange={(e) => touch(() => setDelta(e.target.value))} aria-invalid={!!errors.delta} aria-describedby="delta-err" /></label>
      <p id="delta-err" className="error" role={errors.delta ? 'alert' : undefined}>{errors.delta}</p>
      <label>사유<input value={reason} onChange={(e) => touch(() => setReason(e.target.value))} aria-invalid={!!errors.reason} aria-describedby="reason-err" /></label>
      <p id="reason-err" className="error" role={errors.reason ? 'alert' : undefined}>{errors.reason}</p>
      <button type="submit" disabled={m.isPending}>{m.isPending ? '요청 중…' : '조정 요청'}</button>
      {conflict && (
        <div role="alert" className="conflict">
          <p>다른 사용자가 먼저 수정했다. 현재 수량 {conflict.currentQty}, 버전 {conflict.currentVersion}.</p>
          <button type="button" onClick={reload}>최신 값으로 갱신</button>
        </div>
      )}
      {serverError && <p role="alert" className="error">{serverError}</p>}
      {done && <p role="status" className="ok">{done}</p>}
    </form>
  )
}

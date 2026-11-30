export interface MockState { stats: { refreshCalls: number; refreshFailures: number; adjustCalls: number }; accessTtlSec: number; byCode: Map<string, { code: string; qty: number; version: number }>; tokens: Map<string, { exp: number }>; [k: string]: unknown }
export function createState(opts?: { clock?: () => number; accessTtlSec?: number; total?: number }): MockState
export function handle(s: MockState, r: { method: string; path: string; query?: Record<string, string>; headers?: Record<string, string>; body?: unknown }): { status: number; body: unknown }

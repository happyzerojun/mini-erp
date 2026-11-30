import '@testing-library/jest-dom/vitest'
import { afterAll, afterEach, beforeAll, beforeEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import { server, resetState } from './server'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => { resetState(); localStorage.clear() })
afterEach(() => { cleanup(); server.resetHandlers() })
afterAll(() => server.close())

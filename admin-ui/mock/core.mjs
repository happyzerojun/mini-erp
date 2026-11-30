// OpenAPI 계약(api/openapi.yaml)의 목 구현. 실제 mini-erp 백엔드가 아니다. HTTP 서버(server.mjs)와 MSW 핸들러가 같은 코드를 쓴다.
// AI와 함께 작성한 코드다.
export function createState(opts = {}) {
  const s = { clock: opts.clock ?? (() => Date.now()), accessTtlSec: opts.accessTtlSec ?? 900, n: 0, tokens: new Map(), refresh: new Map(),
    stats: { refreshCalls: 0, refreshFailures: 0, adjustCalls: 0 }, idem: new Map(), stocks: [], moves: new Map(), periods: [
      { ym: '2026-09', status: 'CLOSED' }, { ym: '2026-10', status: 'CLOSED' }, { ym: '2026-11', status: 'OPEN' }] };
  const total = opts.total ?? 10000;
  for (let i = 1; i <= 3; i++) s.stocks.push({ code: `CLS-${String(i).padStart(5, '0')}`, name: `마감 품목 ${i}`, qty: 10 * i, version: 1, updatedAt: '2026-10-31T00:00:00Z' });
  for (let i = 1; i <= total; i++) s.stocks.push({ code: `ITM-${String(i).padStart(5, '0')}`, name: `부품 ${i}`, qty: (i * 37) % 200, version: 1, updatedAt: '2026-11-01T00:00:00Z' });
  s.byCode = new Map(s.stocks.map((x) => [x.code, x]));
  return s;
}
const J = (status, body) => ({ status, body });
const P = (message, code) => ({ message, code });
function issue(s, user) {
  const at = `at-${++s.n}`, rt = `rt-${++s.n}`;
  s.tokens.set(at, { user, exp: s.clock() + s.accessTtlSec * 1000 });
  s.refresh.set(rt, { user, used: false, exp: s.clock() + 7 * 864e5 });
  return { accessToken: at, refreshToken: rt, expiresIn: s.accessTtlSec };
}
function movements(s, code) {
  if (!s.moves.has(code)) {
    const seed = Number(code.slice(4)) || 0, rows = [];
    for (let i = 0; i < 25; i++) rows.push({ id: i + 1, ym: ['2026-09', '2026-10', '2026-11'][i % 3], kind: i % 2 ? 'OUT' : 'IN', qty: 1 + ((seed + i) % 9), ref: `${i % 2 ? 'SO' : 'PO'}-${seed}-${i}` });
    s.moves.set(code, rows);
  }
  return s.moves.get(code);
}
export function handle(s, { method, path, query = {}, headers = {}, body }) {
  const q = (k, d) => (query[k] === undefined || query[k] === '' ? d : query[k]);
  if (path === '/__reset' && method === 'POST') { Object.assign(s, createState({ clock: s.clock, accessTtlSec: s.accessTtlSec })); return J(200, {}); }
  if (path === '/__stats') return J(200, s.stats);
  if (path === '/__config' && method === 'POST') { if (body?.accessTtlSec) s.accessTtlSec = body.accessTtlSec; return J(200, { accessTtlSec: s.accessTtlSec }); }
  let m = path.match(/^\/__bump\/([A-Z]{3}-\d{5})$/);
  if (m && method === 'POST') { const x = s.byCode.get(m[1]); x.version++; x.qty++; return J(200, x); }
  if (path === '/__expire' && method === 'POST') { for (const t of s.tokens.values()) t.exp = 0; return J(200, {}); }

  if (path === '/auth/login' && method === 'POST') {
    if (body?.username === 'admin' && body?.password === 'admin-pass') return J(200, issue(s, 'admin'));
    return J(401, P('아이디 또는 비밀번호가 맞지 않는다', 'BAD_CREDENTIALS'));
  }
  if (path === '/auth/refresh' && method === 'POST') {
    s.stats.refreshCalls++;
    const r = s.refresh.get(body?.refreshToken);
    if (!r || r.used || r.exp < s.clock()) { s.stats.refreshFailures++; return J(401, P('리프레시 토큰이 유효하지 않다', 'BAD_REFRESH')); }
    r.used = true;
    return J(200, issue(s, r.user));
  }
  const auth = (headers.authorization || headers.Authorization || '').replace(/^Bearer /, '');
  const t = s.tokens.get(auth);
  if (!t || t.exp < s.clock()) return J(401, P('인증이 필요하다', 'UNAUTHORIZED'));

  if (path === '/stocks' && method === 'GET') {
    const page = Number(q('page', 0)), size = Number(q('size', 20)), term = String(q('q', '')).toLowerCase(), status = q('status', 'ALL');
    let list = s.stocks;
    if (term) list = list.filter((x) => x.code.toLowerCase().includes(term) || x.name.toLowerCase().includes(term));
    if (status === 'LOW') list = list.filter((x) => x.qty < 20); else if (status === 'OUT') list = list.filter((x) => x.qty === 0);
    return J(200, { items: list.slice(page * size, page * size + size), page, size, total: list.length });
  }
  m = path.match(/^\/stocks\/([A-Z]{3}-\d{5})(\/movements|\/adjustments)?$/);
  if (m) {
    const x = s.byCode.get(m[1]);
    if (!x) return J(404, P('없는 품목이다', 'NOT_FOUND'));
    if (!m[2] && method === 'GET') return J(200, x);
    if (m[2] === '/movements' && method === 'GET') {
      const page = Number(q('page', 0)), size = Number(q('size', 10)), all = movements(s, x.code).slice().reverse();
      return J(200, { items: all.slice(page * size, page * size + size), page, size, total: all.length });
    }
    if (m[2] === '/adjustments' && method === 'POST') {
      s.stats.adjustCalls++;
      const key = headers['idempotency-key'] || headers['Idempotency-Key'];
      if (!key || key.length < 8) return J(422, P('Idempotency-Key 가 필요하다', 'IDEMPOTENCY'));
      if (s.idem.has(key)) return s.idem.get(key);
      const { delta, reason, expectedVersion } = body ?? {};
      let res;
      if (!Number.isInteger(delta) || delta === 0 || Math.abs(delta) > 1000) res = J(422, P('delta 는 0이 아닌 정수이고 절댓값 1000 이하여야 한다', 'VALIDATION'));
      else if (typeof reason !== 'string' || reason.trim().length < 5 || reason.length > 200) res = J(422, P('사유는 5~200자여야 한다', 'VALIDATION'));
      else if (x.code.startsWith('CLS')) res = J(403, P('마감된 기간이라 조정할 수 없다', 'PERIOD_CLOSED'));
      else if (expectedVersion !== x.version) res = J(409, { message: '다른 사용자가 먼저 수정했다', currentVersion: x.version, currentQty: x.qty });
      else if (x.qty + delta < 0) res = J(422, P('재고가 음수가 된다', 'NEGATIVE_STOCK'));
      else { x.qty += delta; x.version++; x.updatedAt = new Date(s.clock()).toISOString(); movements(s, x.code).push({ id: movements(s, x.code).length + 1, ym: '2026-11', kind: 'ADJ', qty: delta, ref: `ADJ-${key.slice(0, 8)}` }); res = J(200, { ...x }); }
      s.idem.set(key, res);
      return res;
    }
  }
  if (path === '/periods' && method === 'GET') return J(200, s.periods);
  return J(404, P('경로가 없다', 'NOT_FOUND'));
}

// 개발·E2E 용 HTTP 목 서버. 사용: node mock/server.mjs [port]. 환경변수 ACCESS_TTL(초), DELAY_MS.
import http from 'node:http';
import { createState, handle } from './core.mjs';
const port = Number(process.argv[2] || process.env.PORT || 4010);
let state = createState({ accessTtlSec: Number(process.env.ACCESS_TTL || 900) });
let delayMs = Number(process.env.DELAY_MS || 0);
const cors = { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization, idempotency-key', 'access-control-allow-methods': 'GET,POST,OPTIONS' };
http.createServer(async (req, res) => {
  if (req.method === 'OPTIONS') { res.writeHead(204, cors); return res.end(); }
  const url = new URL(req.url, 'http://x');
  let raw = ''; for await (const c of req) raw += c;
  let body; try { body = raw ? JSON.parse(raw) : undefined; } catch { res.writeHead(400, cors); return res.end('{}'); }
  if (url.pathname === '/__delay' && req.method === 'POST') { delayMs = Number(body?.delayMs || 0); res.writeHead(200, { ...cors, 'content-type': 'application/json' }); return res.end('{}'); }
  if (url.pathname === '/__reset') state = createState({ accessTtlSec: state.accessTtlSec });
  const out = handle(state, { method: req.method, path: url.pathname, query: Object.fromEntries(url.searchParams), headers: req.headers, body });
  const send = () => { res.writeHead(out.status, { ...cors, 'content-type': 'application/json' }); res.end(JSON.stringify(out.body)); };
  if (delayMs && !url.pathname.startsWith('/__')) setTimeout(send, delayMs); else send();
}).listen(port, () => console.log(`mock api on :${port}`));

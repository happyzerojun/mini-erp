#!/usr/bin/env python3
"""k6 --out json 결과에서 조회/주문별 오류와 장애 구간을 뽑는다.
사용: analyze.py k6.json [kill_epoch_seconds]
시각은 요청이 끝난 시각이다. 타임아웃으로 끝난 요청은 보낸 뒤 한참 지나 기록된다."""
import json, sys, datetime, collections

def ts(s):
    s = s.replace('Z', '+00:00')
    if '.' in s:
        head, rest = s.split('.', 1)
        i = max(rest.find('+'), rest.find('-'))
        frac, tz = rest[:i], rest[i:]
        s = f"{head}.{frac[:6].ljust(6, '0')}{tz}"
    return datetime.datetime.fromisoformat(s).timestamp()

OK = ('200', '201', '409')
reqs = []   # (t, type, status)
dur = {}    # 같은 순서의 duration 은 시각+type 으로 짝짓기 어려워 별도 목록
durs = []
with open(sys.argv[1]) as f:
    for line in f:
        if '"type":"Point"' not in line:
            continue
        d = json.loads(line)
        m = d['metric']
        if m not in ('http_reqs', 'http_req_duration'):
            continue
        tags = d['data']['tags']
        typ = tags.get('type') or ('write' if tags.get('method') == 'POST' else 'read')
        t = ts(d['data']['time'])
        if m == 'http_reqs':
            reqs.append((t, typ, tags.get('status', '0')))
        else:
            durs.append((t, typ, d['data']['value']))
t0 = min(t for t, _, _ in reqs)
kill = float(sys.argv[2]) if len(sys.argv) > 2 else None
if kill:
    print(f"시작 epoch {t0:.3f}, kill epoch {kill:.3f} (시작 후 {kill-t0:.2f}s)")

def pct(v, p):
    v = sorted(v)
    return v[min(len(v)-1, int(len(v)*p))] if v else float('nan')

for typ in ('read', 'write'):
    xs = sorted((t, s) for t, ty, s in reqs if ty == typ)
    if not xs:
        continue
    err = [(t, s) for t, s in xs if s not in OK]
    print(f"[{typ}] 요청 {len(xs)}, 오류 {len(err)} ({100*len(err)/len(xs):.2f}%), 상태별 {dict(collections.Counter(s for _, s in xs))}")
    ref = kill if kill else t0
    rec = None
    if err:
        first, last = err[0][0], err[-1][0]
        print(f"  첫 오류 kill+{first-ref:.2f}s, 마지막 오류 kill+{last-ref:.2f}s (오류 구간 {last-first:.2f}s)")
        after = [t for t, s in xs if t > last and s in OK]
        if after:
            rec = after[0]
            print(f"  마지막 오류 뒤 첫 정상 kill+{rec-ref:.2f}s")
        per = collections.Counter(int(t - ref) for t, _ in err)
        print("  초별 오류(kill 기준):", ' '.join(f"{k}s:{v}" for k, v in sorted(per.items())))
    dd = [(t, v) for t, ty, v in durs if ty == typ]
    if kill:
        end = rec if rec else kill
        pre = [v for t, v in dd if t < kill]
        dur_ = [v for t, v in dd if kill <= t <= end]
        post = [v for t, v in dd if t > end]
        for name, v in (('전', pre), ('중', dur_), ('후', post)):
            if v:
                print(f"  지연 {name}: n={len(v)} p50={pct(v,.5):.1f}ms p95={pct(v,.95):.1f}ms max={max(v):.0f}ms")
    else:
        v = [v for _, v in dd]
        print(f"  지연: n={len(v)} p50={pct(v,.5):.1f}ms p95={pct(v,.95):.1f}ms p99={pct(v,.99):.1f}ms")

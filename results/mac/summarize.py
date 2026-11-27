import json,glob,os,re
rows=[]
for f in sorted(glob.glob('raw/*-run[123].json')):
    n=os.path.basename(f)[:-5]; d=json.load(open(f))['metrics']
    def g(m,k): return d.get(m,{}).get(k)
    def prom(k):
        try:
            r=json.load(open(f'raw/{n}.prom.{k}.json'))['data']['result']
            return ' '.join(f"{float(x['value'][1]):.2f}" for x in r) or 'n/a'
        except Exception: return 'err'
    top=' | '.join(l.split()[0][-5:]+':'+l.split()[1] for l in open(f'raw/{n}.snap.txt').read().splitlines()[1:] if l.startswith('mini-erp'))
    rows.append(dict(name=n,rps=g('http_reqs','rate'),avg=g('http_req_duration','avg'),p95=g('http_req_duration','p(95)'),p99=g('http_req_duration','p(99)'),mx=g('http_req_duration','max'),fail=g('http_req_failed','value'),unexp=g('unexpected_status','count'),active=prom('hikari_active'),pending=prom('hikari_pending'),acq=prom('hikari_acquire_ms'),cpu=prom('app_cpu'),top=top))
hdr='| 구성-회차 | rps | 평균(ms) | p95(ms) | p99(ms) | 최대(ms) | 실패율 | 예상외 상태 | Hikari active | pending | 획득(ms) | 앱 CPU | kubectl top(앱 파드) |\n|---|---|---|---|---|---|---|---|---|---|---|---|---|\n'
f=lambda x,p=1:'-' if x is None else f'{x:.{p}f}'
out=hdr+''.join(f"| {r['name']} | {f(r['rps'])} | {f(r['avg'])} | {f(r['p95'])} | {f(r['p99'])} | {f(r['mx'])} | {f(r['fail'],4)} | {f(r['unexp'],0)} | {r['active']} | {r['pending']} | {r['acq']} | {r['cpu']} | {r['top']} |\n" for r in rows)
open('summary.md','w').write(out); print(out)

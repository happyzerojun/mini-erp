#!/usr/bin/env python3
"""원천 가상 데이터 생성기. 품목·수불·전표·현재고·도착 제어를 한 번에 만든다.
수불은 품목별 잔고를 이어서 계산하므로 음수 재고가 없고, 현재고 = 수불 합이 성립한다.
전표는 수불 한 건마다 두 줄: 입고(차변 재고 1400 / 대변 외상매입금 2100), 출고(차변 매출원가 5100 / 대변 재고 1400)."""
import argparse
import io
import os
import random
from datetime import UTC, date, datetime, timedelta

import psycopg

ap = argparse.ArgumentParser()
ap.add_argument("--start", default="2026-09-01")
ap.add_argument("--days", type=int, default=90)
ap.add_argument("--items", type=int, default=2000)
ap.add_argument("--rows-per-day", type=int, default=20000)
ap.add_argument("--seed", type=int, default=7)
ap.add_argument("--port", type=int, default=15443)
a = ap.parse_args()
pw = dict(l.strip().split("=", 1) for l in open("infra/.env.local") if "=" in l)["PG_PASSWORD"]
rnd = random.Random(a.seed)
start = date.fromisoformat(a.start)
cost = {i: 1000 + (i % 50) * 100 for i in range(1, a.items + 1)}
bal = dict.fromkeys(range(1, a.items + 1), 0)
con = psycopg.connect(f"host=localhost port={a.port} dbname=erp_src user=erp password={pw}")
cur = con.cursor()
cur.execute("TRUNCATE item, stock_ledger, stock, journal_entry_line, source_control RESTART IDENTITY")
with cur.copy("COPY item (code, name, standard_cost) FROM STDIN") as cp:
    for i in range(1, a.items + 1):
        cp.write_row((f"ITM{i:05d}", f"품목{i}", cost[i]))
n = 0
for d in range(a.days):
    day = start + timedelta(days=d)
    led, jel = io.StringIO(), io.StringIO()
    for _ in range(a.rows_per_day):
        n += 1
        item = rnd.randint(1, a.items)
        qty = rnd.randint(1, 20)
        receipt = bal[item] < qty or rnd.random() < 0.5
        chg = qty if receipt else -qty
        bal[item] += chg
        ts = datetime(day.year, day.month, day.day, tzinfo=UTC) + timedelta(seconds=rnd.randint(0, 86399))
        kind = "RECEIPT" if receipt else "SHIPMENT"
        led.write(f"{item}\t{chg}\t{bal[item]}\t{kind}\t{kind[0]}-{n:08d}\t{day}\t{ts.isoformat()}\tgen\n")
        amt = qty * cost[item]
        if receipt:
            jel.write(f"{day}\tJ-{n:08d}\t1400\t{amt}\t0\n{day}\tJ-{n:08d}\t2100\t0\t{amt}\n")
        else:
            jel.write(f"{day}\tJ-{n:08d}\t5100\t{amt}\t0\n{day}\tJ-{n:08d}\t1400\t0\t{amt}\n")
    with cur.copy("COPY stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by) FROM STDIN") as cp:
        cp.write(led.getvalue())
    with cur.copy("COPY journal_entry_line (entry_date, entry_no, account_code, debit, credit) FROM STDIN") as cp:
        cp.write(jel.getvalue())
    cur.execute("INSERT INTO source_control VALUES (%s, %s, %s)", (day, a.rows_per_day, datetime(day.year, day.month, day.day, 23, 30, tzinfo=UTC)))
with cur.copy("COPY stock (item_id, qty) FROM STDIN") as cp:
    for i, q in bal.items():
        cp.write_row((i, q))
con.commit()
cur.execute("ANALYZE")
cur.execute("SELECT count(*), min(move_date), max(move_date) FROM stock_ledger")
print("ledger", cur.fetchone())
cur.execute("SELECT count(*) FROM journal_entry_line")
print("journal lines", cur.fetchone()[0])
cur.execute("SELECT count(*) FROM stock s JOIN (SELECT item_id, sum(change_qty) q FROM stock_ledger GROUP BY 1) l USING (item_id) WHERE s.qty <> l.q")
print("stock != ledger sum (items)", cur.fetchone()[0])
cur.execute("SELECT count(*) FROM stock_ledger WHERE balance_after < 0")
print("negative balances", cur.fetchone()[0])
con.close()

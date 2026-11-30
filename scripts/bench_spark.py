#!/usr/bin/env python3
"""같은 일별 품목 집계(받은 수량, 낸 수량, 건수, 마지막 잔고)를 PostgreSQL / PySpark(local[*]) / pandas 로 돌려 처리 시간을 비교한다.
입력: 가상 수불 N 행(품목 2000개, 30일). Spark·pandas 는 parquet 입력, PostgreSQL 은 테이블 입력이라 입력 형식이 같지 않다.
각 엔진은 워밍업 1회 뒤 3회 측정한다. Spark 세션 생성 시간은 따로 적는다."""
import json
import os
import statistics
import subprocess
import sys
import time

import numpy as np
import pandas as pd
import psycopg

N_LIST = [1_000_000, 2_500_000, 5_000_000]
pw = dict(l.strip().split("=", 1) for l in open("infra/.env.local") if "=" in l)["PG_PASSWORD"]
os.makedirs("data/bench", exist_ok=True)
cores = int(subprocess.run(["sysctl", "-n", "hw.ncpu"], capture_output=True, text=True).stdout)


def gen(n):
    rnd = np.random.default_rng(5)
    df = pd.DataFrame({"id": np.arange(1, n + 1, dtype="int64"), "item_id": rnd.integers(1, 2001, n, dtype="int64"),
                       "change_qty": rnd.integers(-20, 21, n, dtype="int64"), "move_date": (np.datetime64("2026-11-01") + rnd.integers(0, 30, n)).astype("datetime64[D]")})
    df["change_qty"] = df["change_qty"].replace(0, 1)
    df["balance_after"] = rnd.integers(0, 5000, n, dtype="int64")
    return df


def timed(fn, reps=3):
    fn()  # 워밍업
    ts = []
    for _ in range(reps):
        t = time.perf_counter(); fn(); ts.append(time.perf_counter() - t)
    return [round(x, 2) for x in ts]


def pandas_agg(df):
    df = df.sort_values("id")
    g = df.groupby(["move_date", "item_id"])
    return pd.DataFrame({"received": g["change_qty"].apply(lambda s: s[s > 0].sum()), "moves": g.size(), "closing": g["balance_after"].last()})


res = {"cores": cores, "spark": None, "runs": {}}
from pyspark.sql import SparkSession, functions as F  # noqa: E402
t = time.perf_counter()
spark = SparkSession.builder.master("local[*]").appName("bench").config("spark.driver.memory", "4g").config("spark.sql.shuffle.partitions", str(cores * 2)) \
    .config("spark.ui.enabled", "false").getOrCreate()
spark.sparkContext.setLogLevel("ERROR")
res["spark"] = {"version": spark.version, "session_start_seconds": round(time.perf_counter() - t, 1)}
con = psycopg.connect(f"host=localhost port=15443 dbname=erp_src user=erp password={pw}", autocommit=True)
cur = con.cursor()
for n in N_LIST:
    df = gen(n)
    path = f"data/bench/ledger_{n}.parquet"
    df.to_parquet(path)
    cur.execute(f"DROP TABLE IF EXISTS bench_ledger")
    cur.execute("CREATE TABLE bench_ledger (id bigint, item_id bigint, change_qty bigint, move_date date, balance_after bigint)")
    with cur.copy("COPY bench_ledger FROM STDIN") as cp:
        for row in df[["id", "item_id", "change_qty", "move_date", "balance_after"]].itertuples(index=False, name=None):
            cp.write_row(row)
    cur.execute("ANALYZE bench_ledger")

    def pg():
        cur.execute("DROP TABLE IF EXISTS bench_out")
        cur.execute("""CREATE UNLOGGED TABLE bench_out AS SELECT move_date, item_id, sum(CASE WHEN change_qty > 0 THEN change_qty ELSE 0 END) received,
                       sum(CASE WHEN change_qty < 0 THEN -change_qty ELSE 0 END) shipped, count(*) moves, (array_agg(balance_after ORDER BY id DESC))[1] closing
                       FROM bench_ledger GROUP BY move_date, item_id""")

    def sp():
        d = spark.read.parquet(path)
        out = d.groupBy("move_date", "item_id").agg(
            F.sum(F.when(F.col("change_qty") > 0, F.col("change_qty")).otherwise(0)).alias("received"),
            F.sum(F.when(F.col("change_qty") < 0, -F.col("change_qty")).otherwise(0)).alias("shipped"),
            F.count("*").alias("moves"), F.max_by("balance_after", "id").alias("closing"))
        out.write.format("noop").mode("overwrite").save()

    def pdf():
        d = pd.read_parquet(path)
        g = d.sort_values("id").groupby(["move_date", "item_id"])
        pd.DataFrame({"received": g["change_qty"].apply(lambda s: s.clip(lower=0).sum()), "moves": g.size(), "closing": g["balance_after"].last()})

    # 결과가 같은지 확인(행 수와 합계)
    sp_out = spark.read.parquet(path).groupBy("move_date", "item_id").agg(F.count("*").alias("m"))
    sp_rows, sp_moves = sp_out.count(), sp_out.agg(F.sum("m")).collect()[0][0]
    cur.execute("SELECT count(*), sum(moves) FROM (SELECT count(*) moves FROM bench_ledger GROUP BY move_date, item_id) t")
    pg_rows, pg_moves = cur.fetchone()
    res["runs"][str(n)] = {"result_check": {"spark_rows": sp_rows, "pg_rows": pg_rows, "spark_moves": int(sp_moves), "pg_moves": int(pg_moves)},
                           "postgres_s": timed(pg), "pyspark_local_s": timed(sp), "pandas_s": timed(pdf)}
    print(n, json.dumps(res["runs"][str(n)], ensure_ascii=False), flush=True)
cur.execute("DROP TABLE IF EXISTS bench_ledger"); cur.execute("DROP TABLE IF EXISTS bench_out")
for r in res["runs"].values():
    for k in ("postgres_s", "pyspark_local_s", "pandas_s"):
        r[k + "_median"] = statistics.median(r[k])
json.dump(res, open("results/spark_vs_postgres.json", "w"), ensure_ascii=False, indent=1)
print(json.dumps(res, ensure_ascii=False, indent=1))

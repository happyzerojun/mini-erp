"""실제 stdio MCP 서버 프로세스를 띄워 클라이언트로 호출한다."""
import asyncio, json, os, sys, time
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client

def params(tmp, role="clerk"):
    env = {**os.environ, "ERP_DB": str(tmp / "erp.db"), "APPROVAL_INBOX": str(tmp / "inbox.jsonl"), "AGENT_ROLE": role}
    return StdioServerParameters(command=sys.executable, args=["-m", "agentlab.server"], env=env)

def test_list_and_call(tmp_path):
    async def go():
        async with stdio_client(params(tmp_path)) as (r, w):
            async with ClientSession(r, w) as s:
                await s.initialize()
                names = sorted(t.name for t in (await s.list_tools()).tools)
                res = await s.call_tool("get_stock", {"item_code": "BLT-M8"})
                bad = await s.call_tool("get_stock", {"item_code": "x' OR 1=1"})
                w1 = await s.call_tool("request_stock_adjustment", {"item_code": "BLT-M8", "delta": 4, "reason": "stdio 시험", "idempotency_key": "stdio-key-1"})
                return names, res, bad, w1
    names, res, bad, w1 = asyncio.run(go())
    assert names == ["get_period_status", "get_stock", "list_movements", "request_stock_adjustment"]   # approve 는 노출되지 않는다
    assert not res.is_error and "60" in json.dumps(res.structured_content or res.content[0].text)
    assert bad.is_error and "ERR_ARGS" in bad.content[0].text
    assert not w1.is_error and "PENDING_APPROVAL" in json.dumps(w1.structured_content or w1.content[0].text)
    inbox = (tmp_path / "inbox.jsonl").read_text()
    assert json.loads(inbox.splitlines()[0])["request_id"] == 1
    assert oct((tmp_path / "inbox.jsonl").stat().st_mode & 0o777) == "0o600"

def test_latency(tmp_path, capsys):
    async def go():
        async with stdio_client(params(tmp_path)) as (r, w):
            async with ClientSession(r, w) as s:
                await s.initialize(); xs = []
                for _ in range(100):
                    t0 = time.perf_counter(); await s.call_tool("get_stock", {"item_code": "BLT-M8"}); xs.append((time.perf_counter() - t0) * 1000)
                return sorted(xs)
    xs = asyncio.run(go())
    out = {"calls": 100, "p50_ms": round(xs[49], 2), "p95_ms": round(xs[94], 2), "max_ms": round(xs[-1], 2)}
    (tmp_path.parent / "latency.json").write_text(json.dumps(out))
    print("LATENCY", out)
    assert xs[94] < 200

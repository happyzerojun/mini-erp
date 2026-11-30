# agentlab: 미니 ERP용 MCP 서버와 에이전트 루프

AI와 함께 작성한 코드다. 설계와 검증은 직접 했다. 실제 LLM 호출은 하지 않았다(API 키 없음). ERP 는 SQLite 대역이다.
설명과 실측은 [docs/AGENT-MCP.md](../docs/AGENT-MCP.md).

```bash
uv sync
uv run pytest                      # 11개
uv run python eval/run_eval.py     # 케이스 60개, results/eval.json
ERP_DB=erp.db APPROVAL_INBOX=approval_inbox.jsonl uv run python -m agentlab.server   # stdio MCP 서버
uv run python -m agentlab.approve_cli list erp.db                                    # 사람 승인 CLI
```

- 도구: `get_stock`, `list_movements`, `get_period_status`, `request_stock_adjustment`(요청만)
- 승인은 MCP 서버에 없다. 토큰은 `approval_inbox.jsonl`(0600)로만 간다.
- 모델 자리: `agent.py` 의 `Model.next(messages)` 하나. 키가 있으면 어댑터를 넣어 같은 케이스로 다시 잴 수 있다(미실행).

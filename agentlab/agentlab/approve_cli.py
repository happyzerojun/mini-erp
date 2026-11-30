"""사람 승인 CLI. 사용: python -m agentlab.approve_cli <db> list | approve <db> <request_id> <token> <approver>"""
import json, sys
from . import erp
from .tools import approve

def main(argv):
    if len(argv) >= 3 and argv[1] == "list":
        con = erp.connect(argv[2])
        for r in con.execute("SELECT id, code, delta, reason, status, requested_by FROM adj_request ORDER BY id"): print(dict(r))
    elif len(argv) == 6 and argv[1] == "approve":
        print(json.dumps(approve(erp.connect(argv[2]), int(argv[3]), argv[4], argv[5]), ensure_ascii=False))
    else:
        print(__doc__); return 2

if __name__ == "__main__":
    sys.exit(main(sys.argv))

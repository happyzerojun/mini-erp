"""Alertmanager 웹훅 수신기. 받은 시각을 기록해 MTTD 를 잰다. Watchdog 하트비트도 추적한다."""
import json, time, threading
from http.server import BaseHTTPRequestHandler, HTTPServer
LOG = "/data/alerts.jsonl"; state = {"hb": 0.0, "n": 0}; lock = threading.Lock()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def _send(self, code, body):
        b = json.dumps(body).encode(); self.send_response(code); self.send_header("content-type", "application/json"); self.end_headers(); self.wfile.write(b)
    def do_POST(self):
        n = int(self.headers.get("content-length", 0)); body = json.loads(self.rfile.read(n) or b"{}")
        if self.path == "/reset":
            open(LOG, "w").close(); state.update(n=0); return self._send(200, {})
        now = time.time()
        with lock, open(LOG, "a") as f:
            for a in body.get("alerts", []):
                if a["labels"].get("alertname") == "Watchdog": state["hb"] = now
                f.write(json.dumps({"recv_ts": round(now, 3), "status": a["status"], "alertname": a["labels"].get("alertname"), "labels": a["labels"], "startsAt": a.get("startsAt")}, ensure_ascii=False) + "\n"); state["n"] += 1
        self._send(200, {})
    def do_GET(self):
        if self.path == "/heartbeat": return self._send(200, {"last_watchdog_ts": state["hb"], "age_s": round(time.time() - state["hb"], 1) if state["hb"] else None})
        self._send(200, {"notifications": state["n"]})
HTTPServer(("0.0.0.0", 9199), H).serve_forever()

#!/usr/bin/env python3
"""알림 수신 확인용 웹훅. 받은 시각과 알림 이름을 파일에 한 줄씩 남긴다."""
import json, time, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
LOG = sys.argv[1] if len(sys.argv) > 1 else "alerts.log"
class H(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        with open(LOG, "a") as f:
            for a in body.get("alerts", []):
                f.write(json.dumps({"t": time.strftime("%H:%M:%S"), "status": a["status"], "alert": a["labels"].get("alertname"),
                                    "summary": a["annotations"].get("summary")}, ensure_ascii=False) + "\n")
        self.send_response(200); self.end_headers()
    def log_message(self, *a): pass
HTTPServer(("0.0.0.0", 19999), H).serve_forever()

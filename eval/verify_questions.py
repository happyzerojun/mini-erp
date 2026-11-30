#!/usr/bin/env python3
"""질문 세트 검증: 정답 구절이 말뭉치 파일에 실제로 있는지 글자 그대로 확인한다."""
import json, sys, os
CORPUS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "corpus")
bad = 0; n = 0
for path in sys.argv[1:]:
    for ln, line in enumerate(open(path, encoding="utf-8"), 1):
        line = line.strip()
        if not line: continue
        n += 1
        q = json.loads(line)
        errs = []
        for k in ("id", "question", "answerable"):
            if k not in q: errs.append(f"missing {k}")
        if q.get("answerable"):
            for k in ("gold_doc", "quote", "type"):
                if k not in q: errs.append(f"missing {k}")
            if not errs:
                p = os.path.join(CORPUS, q["gold_doc"])
                if not os.path.exists(p): errs.append("gold_doc not found")
                else:
                    txt = open(p, encoding="utf-8").read()
                    qt = q["quote"]
                    if qt not in txt: errs.append("quote not found verbatim")
                    elif "\n" in qt: errs.append("quote spans lines")
                    elif len(qt) < 12 or len(qt) > 200: errs.append(f"quote length {len(qt)}")
                    elif txt.count(qt) > 1: errs.append("quote not unique in file")
                if q["type"] not in ("lexical", "paraphrase"): errs.append("type must be lexical|paraphrase")
        if errs:
            bad += 1; print(f"{path}:{ln} {q.get('id')} -> {errs}")
print(f"checked {n}, bad {bad}")
sys.exit(1 if bad else 0)

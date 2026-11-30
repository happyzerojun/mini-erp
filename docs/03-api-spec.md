# 1주차-3. API 스펙

기본 주소 `http://localhost:8090`. 오류는 `{"error":"..."}`.

## POST /api/index

말뭉치 색인. 멱등.

| 파라미터 | 기본 | 설명 |
|---|---|---|
| sizes | 600 | 청크 크기(글자) 목록. 쉼표 구분. 크기마다 profile `s<크기>` 가 생긴다. |
| force | false | true 면 내용이 같아도 다시 만든다. |

응답 예: `{"s600":{"docsIndexed":0,"docsSkipped":36,"chunksWritten":0},"tookMs":25,"embedMs":0,"model":"multilingual-e5-small"}`

## GET /api/search

| 파라미터 | 기본 | 설명 |
|---|---|---|
| q | 필수 | 질의 |
| mode | hybrid | bm25, vector, hybrid, exact(인덱스 없이 정확한 벡터 검색, 평가용) |
| k | 5 | 반환 개수 |
| profile | s600 | 청크 크기 색인 |
| efSearch | 설정값 100 | HNSW 탐색 폭 |

응답: `mode, profile, tookMs, embedMs, hits[]`. hit 은 `chunkId, doc, heading, body, score, bm25Rank, vecRank`.
색인 모델과 질의 모델이 다르면 409(기본). `rag.strict-model-check=false` 면 200 에 `warning` 이 붙는다.

## GET /api/ask

추출식 답변.

| 파라미터 | 기본 | 설명 |
|---|---|---|
| q | 필수 | 질문 |
| mode, profile | hybrid, s600 | 검색 방식 |
| minCos, minCov | 설정값 | 거절 임계값(코사인, 용어 포함 비율). 평가 때 덮어쓴다. |

응답(답함): `answered:true, evidence, citation{doc,heading,chunkId}, features{cosine,coverage,...}`
응답(거절): `answered:false, reason:"근거 없음: ..."`

## POST /api/admin/hnsw

`profile, m, efc` 로 HNSW 인덱스를 다시 만든다. 응답에 `buildMs`.

## GET /api/stats

profile 별 청크 수, 문서 수, 모델.

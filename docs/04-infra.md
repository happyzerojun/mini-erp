# 1주차-4. 인프라

| 항목 | 값 |
|---|---|
| 장비 | 맥(Apple Silicon arm64, 메모리 16GB) |
| 언어·프레임워크 | Java 21(Temurin 21.0.12), Spring Boot 3.5.16, JdbcTemplate |
| DB | PostgreSQL 16 + pgvector (`pgvector/pgvector:pg16` 이미지) |
| 임베딩 | multilingual-e5-small, ONNX(fp32 470MB), 384차원, ONNX Runtime 1.20.0 + DJL tokenizers 0.31.1 |
| 비교용 모델 | paraphrase-multilingual-MiniLM-L12-v2, ONNX 470MB, 384차원 |
| 포트 | API 8090, DB 55442 (55432 는 다른 프로젝트 컨테이너가 쓰고 있어 건드리지 않음) |
| Docker 사용 | 컨테이너 1개(rag-pg). 한 번에 한 작업만 돌린다. |

## 구성

```
질의 ─ Spring(8090) ─┬─ EmbeddingService (ONNX Runtime, 프로세스 안)
                    ├─ BM25: chunk_terms 테이블에 SQL 로 계산
                    └─ 벡터: chunks.embedding HNSW(코사인)
                          └ PostgreSQL 16 + pgvector (Docker, 55442)
```

## 실행

```bash
docker compose -f infra/docker-compose.yml up -d
# 모델 내려받기(저장소에는 넣지 않음, .gitignore)
mkdir -p models/e5-small/onnx
curl -L -o models/e5-small/tokenizer.json https://huggingface.co/intfloat/multilingual-e5-small/resolve/main/tokenizer.json
curl -L -o models/e5-small/onnx/model.onnx https://huggingface.co/intfloat/multilingual-e5-small/resolve/main/onnx/model.onnx
mvn -DskipTests package && java -jar target/mini-erp-rag-0.1.0.jar
curl -XPOST 'localhost:8090/api/index?sizes=600'
python3 eval/run_eval.py --profile s600 --out eval/results/main_s600 --runs 3
```

## 설정(application.yml 의 rag.*)

chunk 크기는 요청 파라미터, 나머지는 설정: BM25 k1=1.2, b=0.75 / RRF k=60 / 후보 50 / HNSW m=16, ef_construction=64, ef_search=100 / 임베딩 최대 512토큰, 배치 16.

## 주의

DB 계정(rag/rag)은 로컬 실험용 값이다. 외부에 열지 않는다.

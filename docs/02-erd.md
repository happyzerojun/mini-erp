# 1주차-2. ERD

```mermaid
erDiagram
    documents ||--o{ chunks : "1:N"
    chunks ||--o{ chunk_terms : "1:N"
    index_meta ||--o{ chunks : "profile 로 연결(논리)"
    documents {
        serial id PK
        text path UK
        text content_sha
        timestamptz indexed_at
    }
    chunks {
        bigserial id PK
        int doc_id FK
        text profile
        int ordinal
        text heading
        text body
        int token_count
        vector_384 embedding
        text embedding_model
    }
    chunk_terms {
        bigint chunk_id PK,FK
        text term PK
        text profile
        int tf
    }
    index_meta {
        text profile PK
        text model_name
        int dim
        int chunk_size
        timestamptz updated_at
    }
```

## 설계 결정

| 결정 | 이유 |
|---|---|
| `chunks` 에 `profile`(예: s600) 을 두고 청크 크기별 색인을 한 테이블에 공존시킨다 | 청크 크기 비교 때 DB를 따로 띄우지 않으려고. 대신 HNSW 를 profile 별 부분 인덱스(`WHERE profile='s600'`)로 만든다. |
| `UNIQUE(doc_id, profile, ordinal)` | 멱등 색인의 최후 방어선. 같은 문서·크기·순번이 두 번 들어갈 수 없다. |
| `documents.content_sha` | 내용이 같으면 건너뛰는 기준. |
| `chunks.embedding_model` 과 `index_meta.model_name` | 어떤 모델로 만든 벡터인지 남겨 모델 교체 시 재색인 누락을 잡는다. |
| `chunk_terms(profile, term)` 인덱스 | BM25 의 df(용어가 나온 청크 수) 계산과 후보 조회에 쓴다. |
| 벡터 차원 384 고정 | e5-small 과 MiniLM 이 모두 384. 모델을 바꿔 차원이 달라지면 컬럼을 새로 만들어야 한다. |

## 요구사항 연결

| 테이블 | 근거 요구 |
|---|---|
| documents | F1, F2 |
| chunks | F1, F2, F4, F9 |
| chunk_terms | F3 |
| index_meta | F9 |

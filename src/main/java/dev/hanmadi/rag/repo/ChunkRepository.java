package dev.hanmadi.rag.repo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class ChunkRepository {

    public record Scored(long chunkId, double score) {}
    public record ChunkRow(long id, String doc, String heading, String body, int tokenCount) {}

    private static final Pattern PROFILE = Pattern.compile("[a-z0-9_]{1,20}");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public ChunkRepository(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public static String vec(float[] v) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) { if (i > 0) sb.append(','); sb.append(v[i]); }
        return sb.append(']').toString();
    }

    private static String safe(String profile) {
        if (!PROFILE.matcher(profile).matches()) throw new IllegalArgumentException("잘못된 profile: " + profile);
        return profile;
    }

    // ---- 문서/청크 쓰기 ----
    public Optional<String> docSha(String path) {
        return jdbc.query("SELECT content_sha FROM documents WHERE path=?", (rs, i) -> rs.getString(1), path)
                .stream().findFirst();
    }

    public int chunkCount(String path, String profile, String model) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM chunks c JOIN documents d ON d.id=c.doc_id
                WHERE d.path=? AND c.profile=? AND c.embedding_model=?""", Integer.class, path, profile, model);
        return n == null ? 0 : n;
    }

    public int upsertDocument(String path, String sha) {
        return jdbc.queryForObject("""
                INSERT INTO documents(path, content_sha) VALUES (?,?)
                ON CONFLICT (path) DO UPDATE SET content_sha=EXCLUDED.content_sha, indexed_at=now()
                RETURNING id""", Integer.class, path, sha);
    }

    public void deleteChunks(int docId, String profile) {
        jdbc.update("DELETE FROM chunks WHERE doc_id=? AND profile=?", docId, profile);
    }

    public long insertChunk(int docId, String profile, int ordinal, String heading, String body,
                            int tokenCount, float[] emb, String model) {
        return jdbc.queryForObject("""
                INSERT INTO chunks(doc_id, profile, ordinal, heading, body, token_count, embedding, embedding_model)
                VALUES (?,?,?,?,?,?,?::vector,?) RETURNING id""", Long.class,
                docId, profile, ordinal, heading, body, tokenCount, vec(emb), model);
    }

    public void insertTerms(long chunkId, String profile, Map<String, Integer> tf) {
        List<Object[]> rows = new ArrayList<>();
        tf.forEach((t, c) -> rows.add(new Object[] {chunkId, profile, t, c}));
        jdbc.batchUpdate("INSERT INTO chunk_terms(chunk_id, profile, term, tf) VALUES (?,?,?,?)", rows);
    }

    public int deleteMissingDocs(List<String> keepPaths) {
        return jdbc.update("DELETE FROM documents WHERE NOT (path = ANY(?))",
                (Object) keepPaths.toArray(new String[0]));
    }

    public void upsertMeta(String profile, String model, int dim, int size) {
        jdbc.update("""
                INSERT INTO index_meta(profile, model_name, dim, chunk_size) VALUES (?,?,?,?)
                ON CONFLICT (profile) DO UPDATE SET model_name=EXCLUDED.model_name, dim=EXCLUDED.dim,
                  chunk_size=EXCLUDED.chunk_size, updated_at=now()""", profile, model, dim, size);
    }

    public Optional<Map<String, Object>> meta(String profile) {
        return jdbc.queryForList("SELECT * FROM index_meta WHERE profile=?", profile).stream().findFirst();
    }

    public List<Map<String, Object>> stats() {
        return jdbc.queryForList("""
                SELECT c.profile, count(*) chunks, count(DISTINCT c.doc_id) docs, min(c.embedding_model) model,
                       round(avg(c.token_count)) avg_terms
                FROM chunks c GROUP BY c.profile ORDER BY c.profile""");
    }

    // ---- HNSW 인덱스 ----
    public void rebuildHnsw(String profile, int m, int efc) {
        String p = safe(profile);
        jdbc.execute("DROP INDEX IF EXISTS chunks_hnsw_" + p);
        jdbc.execute("CREATE INDEX chunks_hnsw_" + p + " ON chunks USING hnsw (embedding vector_cosine_ops) WITH (m="
                + m + ", ef_construction=" + efc + ") WHERE profile='" + p + "'");
    }

    public boolean hasHnsw(String profile) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname=?", Integer.class,
                "chunks_hnsw_" + safe(profile));
        return n != null && n > 0;
    }

    public String hnswDef(String profile) {
        return jdbc.query("SELECT indexdef FROM pg_indexes WHERE indexname=?", (rs, i) -> rs.getString(1),
                "chunks_hnsw_" + safe(profile)).stream().findFirst().orElse(null);
    }

    // ---- 검색 ----
    /** 벡터 검색. exact=true 이면 인덱스를 끄고 순차 스캔(정확한 최근접)한다. score 는 코사인 유사도. */
    public List<Scored> vectorSearch(String profile, float[] q, int limit, int efSearch, boolean exact) {
        String p = safe(profile);
        String v = vec(q);
        return tx.execute(st -> {
            jdbc.execute("SET LOCAL hnsw.ef_search = " + Math.max(efSearch, 1));
            // 행이 수백 개면 플래너가 HNSW 대신 순차 스캔을 고른다(EXPLAIN 확인). 근사 검색을 실제로 재려고 순차 스캔을 끈다.
            if (exact) jdbc.execute("SET LOCAL enable_indexscan = off");
            else jdbc.execute("SET LOCAL enable_seqscan = off");
            return jdbc.query("SELECT id, 1 - (embedding <=> ?::vector) AS sim FROM chunks WHERE profile='" + p
                            + "' ORDER BY embedding <=> ?::vector LIMIT ?",
                    (rs, i) -> new Scored(rs.getLong(1), rs.getDouble(2)), v, v, limit);
        });
    }

    /** BM25. 말뭉치 통계(N, avgdl, df)는 profile 단위로 질의 시점에 계산한다. */
    public List<Scored> bm25Search(String profile, List<String> terms, int limit, double k1, double b) {
        if (terms.isEmpty()) return List.of();
        String p = safe(profile);
        String ph = String.join(",", terms.stream().map(t -> "?").toList());
        String sql = """
                WITH st AS (SELECT count(*)::float n, avg(token_count)::float avgdl FROM chunks WHERE profile='%s'),
                df AS (SELECT term, count(*)::float df FROM chunk_terms WHERE profile='%s' AND term IN (%s) GROUP BY term)
                SELECT ct.chunk_id,
                  sum( ln(1 + (st.n - df.df + 0.5)/(df.df + 0.5))
                       * (ct.tf * (? + 1)) / (ct.tf + ? * (1 - ? + ? * c.token_count / st.avgdl)) ) AS score
                FROM chunk_terms ct
                JOIN df ON df.term = ct.term
                JOIN chunks c ON c.id = ct.chunk_id
                CROSS JOIN st
                WHERE ct.profile='%s' AND ct.term IN (%s)
                GROUP BY ct.chunk_id ORDER BY score DESC, ct.chunk_id LIMIT ?
                """.formatted(p, p, ph, p, ph);
        List<Object> args = new ArrayList<>(terms);
        args.add(k1); args.add(k1); args.add(b); args.add(b);
        args.addAll(terms);
        args.add(limit);
        return jdbc.query(sql, (rs, i) -> new Scored(rs.getLong(1), rs.getDouble(2)), args.toArray());
    }

    public List<Scored> cosines(float[] q, List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query("SELECT id, 1 - (embedding <=> ?::vector) FROM chunks WHERE id = ANY(?)",
                (rs, i) -> new Scored(rs.getLong(1), rs.getDouble(2)), vec(q), ids.toArray(new Long[0]));
    }

    public List<ChunkRow> rows(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT c.id, d.path, c.heading, c.body, c.token_count FROM chunks c JOIN documents d ON d.id=c.doc_id
                WHERE c.id = ANY(?)""",
                (rs, i) -> new ChunkRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5)),
                (Object) ids.toArray(new Long[0]));
    }
}

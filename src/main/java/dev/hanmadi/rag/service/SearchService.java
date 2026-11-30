package dev.hanmadi.rag.service;

import dev.hanmadi.rag.config.RagProperties;
import dev.hanmadi.rag.repo.ChunkRepository;
import dev.hanmadi.rag.repo.ChunkRepository.ChunkRow;
import dev.hanmadi.rag.repo.ChunkRepository.Scored;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class SearchService {

    public enum Mode { BM25, VECTOR, HYBRID, EXACT }

    public record Hit(long chunkId, String doc, String heading, String body, double score,
                      Integer bm25Rank, Integer vecRank, Double cosine) {}

    public record Result(String mode, String profile, List<Hit> hits, long tookMs, long embedMs, String warning,
                         float[] queryVec) {}

    private final RagProperties props;
    private final ChunkRepository repo;
    private final EmbeddingService emb;

    public SearchService(RagProperties props, ChunkRepository repo, EmbeddingService emb) {
        this.props = props;
        this.repo = repo;
        this.emb = emb;
    }

    public Result search(String q, Mode mode, int k, String profile, Integer efSearch, boolean withCosine) {
        long t0 = System.nanoTime();
        var meta = repo.meta(profile).orElseThrow(() -> new IllegalArgumentException("색인 없음: " + profile));
        boolean needVec = mode != Mode.BM25 || withCosine;
        String warning = null;
        if (needVec && !emb.modelName().equals(meta.get("model_name"))) {
            String msg = "색인 모델(" + meta.get("model_name") + ")과 질의 모델(" + emb.modelName() + ")이 다르다. 재색인 필요";
            if (props.strictModelCheck()) throw new IllegalStateException(msg);
            warning = msg;
        }
        int cand = Math.max(props.candidates(), k);
        int ef = efSearch == null ? props.hnsw().efSearch() : efSearch;
        long embNanos = 0;
        float[] qv = null;
        if (needVec) {
            long e0 = System.nanoTime();
            qv = emb.embedQuery(q);
            embNanos = System.nanoTime() - e0;
        }
        List<Scored> bm = List.of(), vec = List.of();
        if (mode == Mode.BM25 || mode == Mode.HYBRID) {
            bm = repo.bm25Search(profile, Bm25Tokenizer.tokens(q).stream().distinct().toList(), cand,
                    props.bm25().k1(), props.bm25().b());
        }
        if (mode == Mode.VECTOR || mode == Mode.HYBRID || mode == Mode.EXACT) {
            vec = repo.vectorSearch(profile, qv, cand, ef, mode == Mode.EXACT);
        }
        Map<Long, Double> score = new LinkedHashMap<>();
        Map<Long, Integer> bmRank = new HashMap<>(), vRank = new HashMap<>();
        for (int i = 0; i < bm.size(); i++) bmRank.put(bm.get(i).chunkId(), i + 1);
        for (int i = 0; i < vec.size(); i++) vRank.put(vec.get(i).chunkId(), i + 1);
        if (mode == Mode.HYBRID) {
            for (var e : bmRank.entrySet()) score.merge(e.getKey(), 1.0 / (props.rrfK() + e.getValue()), Double::sum);
            for (var e : vRank.entrySet()) score.merge(e.getKey(), 1.0 / (props.rrfK() + e.getValue()), Double::sum);
        } else if (mode == Mode.BM25) {
            bm.forEach(s -> score.put(s.chunkId(), s.score()));
        } else {
            vec.forEach(s -> score.put(s.chunkId(), s.score()));
        }
        List<Long> top = score.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).limit(k).map(Map.Entry::getKey).toList();
        Map<Long, ChunkRow> rows = new HashMap<>();
        repo.rows(top).forEach(r -> rows.put(r.id(), r));
        Map<Long, Double> cos = new HashMap<>();
        if (withCosine && qv != null) repo.cosines(qv, top).forEach(s -> cos.put(s.chunkId(), s.score()));
        List<Hit> hits = new ArrayList<>();
        for (Long id : top) {
            ChunkRow r = rows.get(id);
            hits.add(new Hit(id, r.doc(), r.heading(), r.body(), score.get(id), bmRank.get(id), vRank.get(id), cos.get(id)));
        }
        return new Result(mode.name().toLowerCase(), profile, hits, (System.nanoTime() - t0) / 1_000_000,
                embNanos / 1_000_000, warning, qv);
    }
}

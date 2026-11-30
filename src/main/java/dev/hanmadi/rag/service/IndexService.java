package dev.hanmadi.rag.service;

import dev.hanmadi.rag.config.RagProperties;
import dev.hanmadi.rag.repo.ChunkRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class IndexService {

    private final RagProperties props;
    private final ChunkRepository repo;
    private final EmbeddingService emb;
    private final TransactionTemplate tx;

    public IndexService(RagProperties props, ChunkRepository repo, EmbeddingService emb, TransactionTemplate tx) {
        this.props = props;
        this.repo = repo;
        this.emb = emb;
        this.tx = tx;
    }

    public static String profileOf(int size) { return "s" + size; }

    /**
     * 멱등 색인. 문서 내용 해시와 임베딩 모델이 그대로면 건너뛴다.
     * 바뀐 문서는 (문서, profile) 단위로 청크를 지우고 다시 넣으므로 재실행해도 청크가 늘지 않는다.
     */
    public Map<String, Object> index(List<Integer> sizes, boolean force) throws IOException {
        long t0 = System.nanoTime();
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(props.corpusDir()))) {
            files = s.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().toList();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        long embedNanos = 0;
        for (int size : sizes) {
            String profile = profileOf(size);
            int indexed = 0, skipped = 0, chunks = 0;
            for (Path f : files) {
                String text = Files.readString(f, StandardCharsets.UTF_8);
                String name = f.getFileName().toString();
                String sha = sha(text);
                boolean same = repo.docSha(name).map(sha::equals).orElse(false);
                if (same && !force && repo.chunkCount(name, profile, emb.modelName()) > 0) { skipped++; continue; }
                List<Chunker.Chunk> cs = Chunker.chunk(text, size);
                List<String> texts = cs.stream().map(c -> c.heading().isEmpty() ? c.body() : c.heading() + "\n" + c.body()).toList();
                long e0 = System.nanoTime();
                List<float[]> vecs = emb.embedPassages(texts);
                embedNanos += System.nanoTime() - e0;
                tx.executeWithoutResult(st -> {
                    int docId = repo.upsertDocument(name, sha);
                    repo.deleteChunks(docId, profile);
                    for (int i = 0; i < cs.size(); i++) {
                        Chunker.Chunk c = cs.get(i);
                        Map<String, Integer> tf = Bm25Tokenizer.termFreq(texts.get(i));
                        int dl = tf.values().stream().mapToInt(Integer::intValue).sum();
                        long id = repo.insertChunk(docId, profile, c.ordinal(), c.heading(), c.body(), dl, vecs.get(i), emb.modelName());
                        repo.insertTerms(id, profile, tf);
                    }
                });
                indexed++;
                chunks += cs.size();
            }
            repo.upsertMeta(profile, emb.modelName(), emb.dim(), size);
            if (!repo.hasHnsw(profile)) repo.rebuildHnsw(profile, props.hnsw().m(), props.hnsw().efConstruction());
            result.put(profile, Map.of("docsIndexed", indexed, "docsSkipped", skipped, "chunksWritten", chunks));
        }
        repo.deleteMissingDocs(files.stream().map(p -> p.getFileName().toString()).toList());
        result.put("tookMs", (System.nanoTime() - t0) / 1_000_000);
        result.put("embedMs", embedNanos / 1_000_000);
        result.put("model", emb.modelName());
        return result;
    }

    static String sha(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}

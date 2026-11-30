package dev.hanmadi.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 설정은 application.yml 의 rag.* 에서 읽는다. */
@ConfigurationProperties(prefix = "rag")
public record RagProperties(
        String corpusDir,
        Embedding embedding,
        Bm25 bm25,
        int rrfK,
        int candidates,
        boolean strictModelCheck,
        Hnsw hnsw,
        Ask ask) {

    public record Embedding(String name, String modelDir, int dim, int maxTokens, int batchSize,
                            String queryPrefix, String passagePrefix) {}

    public record Bm25(double k1, double b) {}

    public record Hnsw(int m, int efConstruction, int efSearch) {}

    public record Ask(double minCosine, double minCoverage) {}
}

package dev.hanmadi.rag.service;

import dev.hanmadi.rag.config.RagProperties;
import dev.hanmadi.rag.service.SearchService.Hit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** LLM 없이 근거 구절을 그대로 뽑아 돌려주는 추출식 답변. 점수가 임계값 미만이면 거절한다. */
@Service
public class AskService {

    private static final Pattern SENT = Pattern.compile("(?<=[.?!。])\\s+");

    private final SearchService search;
    private final RagProperties props;

    public AskService(SearchService search, RagProperties props) {
        this.search = search;
        this.props = props;
    }

    public Map<String, Object> ask(String q, SearchService.Mode mode, String profile, Double minCos, Double minCov) {
        var r = search.search(q, mode, 5, profile, null, true);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("question", q);
        out.put("mode", r.mode());
        out.put("tookMs", r.tookMs());
        if (r.warning() != null) out.put("warning", r.warning());
        if (r.hits().isEmpty()) {
            out.put("answered", false);
            out.put("reason", "검색 결과 없음");
            return out;
        }
        Hit best = r.hits().get(0);
        Set<String> qTerms = Set.copyOf(Bm25Tokenizer.tokens(q));
        Set<String> bTerms = Set.copyOf(Bm25Tokenizer.tokens(best.heading() + "\n" + best.body()));
        long inter = qTerms.stream().filter(bTerms::contains).count();
        double coverage = qTerms.isEmpty() ? 0 : (double) inter / qTerms.size();
        double cos = best.cosine() == null ? 0 : best.cosine();
        double tc = minCos == null ? props.ask().minCosine() : minCos;
        double tv = minCov == null ? props.ask().minCoverage() : minCov;
        boolean answered = cos >= tc && coverage >= tv;
        out.put("answered", answered);
        out.put("features", Map.of("cosine", cos, "coverage", coverage, "minCosine", tc, "minCoverage", tv));
        if (!answered) {
            out.put("reason", "근거 없음: 문서에서 질문과 맞는 구절을 찾지 못했다");
            return out;
        }
        out.put("evidence", bestSentence(best.body(), qTerms));
        out.put("citation", Map.of("doc", best.doc(), "heading", best.heading(), "chunkId", best.chunkId()));
        return out;
    }

    static String bestSentence(String body, Set<String> qTerms) {
        List<String> sents = new ArrayList<>();
        for (String line : body.split("\n")) {
            for (String s : SENT.split(line.strip())) if (!s.isBlank()) sents.add(s.strip());
        }
        String best = body.length() > 300 ? body.substring(0, 300) : body;
        long bestScore = -1;
        for (String s : sents) {
            long sc = Bm25Tokenizer.tokens(s).stream().distinct().filter(qTerms::contains).count();
            if (sc > bestScore) { bestScore = sc; best = s; }
        }
        return best.length() > 300 ? best.substring(0, 300) : best;
    }
}

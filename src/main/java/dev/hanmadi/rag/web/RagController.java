package dev.hanmadi.rag.web;

import dev.hanmadi.rag.config.RagProperties;
import dev.hanmadi.rag.repo.ChunkRepository;
import dev.hanmadi.rag.service.AskService;
import dev.hanmadi.rag.service.IndexService;
import dev.hanmadi.rag.service.SearchService;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class RagController {

    private final SearchService search;
    private final AskService ask;
    private final IndexService index;
    private final ChunkRepository repo;
    private final RagProperties props;

    public RagController(SearchService search, AskService ask, IndexService index, ChunkRepository repo, RagProperties props) {
        this.search = search;
        this.ask = ask;
        this.index = index;
        this.repo = repo;
        this.props = props;
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam String q,
                                      @RequestParam(defaultValue = "hybrid") String mode,
                                      @RequestParam(defaultValue = "5") int k,
                                      @RequestParam(defaultValue = "s600") String profile,
                                      @RequestParam(required = false) Integer efSearch) {
        var r = search.search(q, SearchService.Mode.valueOf(mode.toUpperCase()), k, profile, efSearch, false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", r.mode());
        out.put("profile", r.profile());
        out.put("tookMs", r.tookMs());
        out.put("embedMs", r.embedMs());
        if (r.warning() != null) out.put("warning", r.warning());
        out.put("hits", r.hits());
        return out;
    }

    @GetMapping("/ask")
    public Map<String, Object> ask(@RequestParam String q,
                                   @RequestParam(defaultValue = "hybrid") String mode,
                                   @RequestParam(defaultValue = "s600") String profile,
                                   @RequestParam(required = false) Double minCos,
                                   @RequestParam(required = false) Double minCov) {
        return ask.ask(q, SearchService.Mode.valueOf(mode.toUpperCase()), profile, minCos, minCov);
    }

    @PostMapping("/index")
    public Map<String, Object> index(@RequestParam(defaultValue = "600") String sizes,
                                     @RequestParam(defaultValue = "false") boolean force) throws IOException {
        List<Integer> s = Arrays.stream(sizes.split(",")).map(String::trim).map(Integer::parseInt).toList();
        return index.index(s, force);
    }

    @PostMapping("/admin/hnsw")
    public Map<String, Object> hnsw(@RequestParam String profile, @RequestParam int m, @RequestParam int efc) {
        long t0 = System.nanoTime();
        repo.rebuildHnsw(profile, m, efc);
        return Map.of("profile", profile, "m", m, "efConstruction", efc,
                "buildMs", (System.nanoTime() - t0) / 1_000_000, "def", repo.hnswDef(profile));
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Map.of("model", props.embedding().name(), "dim", props.embedding().dim(), "profiles", repo.stats());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> bad(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
    }
}

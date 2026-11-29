package kr.mini.ha;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
public class ApiController {
    private final ItemService items;
    private final OrderService orders;
    private final String instance;

    public ApiController(ItemService items, OrderService orders, @Value("${ha.instance}") String instance) {
        this.items = items; this.orders = orders; this.instance = instance;
    }

    @GetMapping("/api/items/{id}")
    public ResponseEntity<String> item(@PathVariable long id) {
        String[] r = items.get(id);
        return ResponseEntity.ok().header("X-Source", r[1]).header("X-Instance", instance)
                .header("Content-Type", "application/json").body(r[0]);
    }

    public record OrderReq(long itemId, int qty) { }

    @PostMapping("/api/orders")
    public ResponseEntity<Map<String, Object>> order(@RequestBody OrderReq req) {
        UUID id = orders.place(req.itemId(), req.qty());
        if (id == null) return ResponseEntity.status(409).body(Map.of("error", "재고 부족"));
        return ResponseEntity.status(201).header("X-Instance", instance).body(Map.of("orderId", id.toString()));
    }

    @GetMapping("/api/ping")
    public Map<String, String> ping() { return Map.of("instance", instance); }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>(items.stats());
        m.put("instance", instance);
        return m;
    }

    @PostMapping("/admin/evict/{id}")
    public Map<String, String> evict(@PathVariable long id) { items.evict(id); return Map.of("evicted", "item:" + id); }

    @PostMapping("/admin/reset")
    public Map<String, String> reset() { items.reset(); return Map.of("reset", "ok"); }

    @ExceptionHandler(ItemService.NotFound.class)
    public ResponseEntity<Void> notFound() { return ResponseEntity.notFound().build(); }
}

package kr.mini.erp.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * OpenAPI에 타입이 드러나지 않는 응답(Map으로 만든 JSON)과 오류 본문의 모양을 고정한다.
 * 필드 이름과 JSON 타입이 바뀌면 이 테스트가 깨진다. 값은 보지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ResponseShapeContractTest {
    @Autowired MockMvc mvc;
    static final ObjectMapper JSON = new ObjectMapper();

    private JsonNode call(org.springframework.test.web.servlet.RequestBuilder rb, int expectedStatus) throws Exception {
        var res = mvc.perform(rb).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expectedStatus);
        return JSON.readTree(res.getContentAsString());
    }

    private static Map<String, String> shape(JsonNode n) {
        Map<String, String> m = new TreeMap<>();
        n.fields().forEachRemaining(e -> m.put(e.getKey(), e.getValue().getNodeType().name().toLowerCase()));
        return m;
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(String url, String body) {
        return post(url).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void 정상_응답과_오류_본문의_필드와_타입이_계약과_같다() throws Exception {
        String code = "SHAPE-" + System.nanoTime();
        JsonNode item = call(json("/api/items", "{\"code\":\"" + code + "\",\"name\":\"모양\",\"standardCost\":100}"), 200);
        assertThat(shape(item)).containsExactlyInAnyOrderEntriesOf(Map.of("id", "number", "code", "string"));
        long id = item.get("id").asLong();

        JsonNode receipt = call(json("/api/stock/receipts", "{\"itemId\":%d,\"qty\":5,\"unitCost\":100,\"date\":\"2026-11-10\"}".formatted(id)), 200);
        assertThat(shape(receipt)).containsExactlyInAnyOrderEntriesOf(Map.of("docNo", "string", "balanceAfter", "number", "journalId", "number"));

        JsonNode stock = call(get("/api/stocks/" + id), 200);
        assertThat(shape(stock)).containsExactlyInAnyOrderEntriesOf(Map.of("itemId", "number", "qty", "number", "version", "number", "ledgerSum", "number"));

        JsonNode reverse = call(json("/api/journal-entries/%d/reverse".formatted(receipt.get("journalId").asLong()), "{\"date\":\"2026-11-12\"}"), 200);
        assertThat(shape(reverse)).containsExactlyInAnyOrderEntriesOf(Map.of("id", "number", "reversesId", "number"));

        JsonNode integrity = call(get("/api/reports/integrity"), 200);
        assertThat(shape(integrity)).containsExactlyInAnyOrderEntriesOf(Map.of("stockMismatches", "array", "unbalancedEntries", "array"));

        // 오류 본문은 상태가 달라도 {"error": 문자열} 하나다
        Map<String, String> errorShape = Map.of("error", "string");
        assertThat(shape(call(json("/api/stock/shipments", "{\"itemId\":%d,\"qty\":999,\"unitPrice\":150,\"date\":\"2026-11-11\"}".formatted(id)), 409))).isEqualTo(errorShape);
        assertThat(shape(call(get("/api/stocks/999999999"), 404))).isEqualTo(errorShape);
        assertThat(shape(call(json("/api/stock/shipments", "{\"itemId\":%d,\"qty\":0,\"unitPrice\":150}".formatted(id)), 400))).isEqualTo(errorShape);
    }
}

package kr.mini.erp.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 계약 테스트. 커밋해 둔 기준 OpenAPI와 현재 코드가 만든 OpenAPI를 비교한다.
 * 기준 갱신: mvn test -Dtest=OpenApiContractTest -Dcontract.update=true (의도한 변경일 때만, 리뷰에서 diff를 본다)
 */
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiContractTest {
    static final Path BASELINE = Path.of("src/test/resources/contract/openapi-baseline.json");
    static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;

    private JsonNode currentSpec() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    @Test
    void 현재_API는_기준_계약을_깨지_않는다() throws Exception {
        JsonNode current = currentSpec();
        if (Boolean.getBoolean("contract.update")) {
            Files.writeString(BASELINE, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(current));
        }
        JsonNode baseline = JSON.readTree(Files.readString(BASELINE));
        assertThat(OpenApiDiff.breakingChanges(baseline, current)).as("깨지는 변경").isEmpty();
    }

    @Test
    void 비교기는_실제로_깨지는_변경을_잡는다() throws Exception {
        JsonNode baseline = JSON.readTree(Files.readString(BASELINE));

        // 1. 응답 속성 삭제: StockLedger 등이 아니라 입출고 결과(Result)에서 balanceAfter를 지운다
        ObjectNode noProp = baseline.deepCopy();
        ((ObjectNode) noProp.path("components").path("schemas").path("Result").path("properties")).remove("balanceAfter");
        assertThat(OpenApiDiff.breakingChanges(baseline, noProp)).anyMatch(s -> s.contains("응답 속성 삭제") && s.contains("balanceAfter"));

        // 2. 응답 속성 타입 변경
        ObjectNode retyped = baseline.deepCopy();
        ((ObjectNode) retyped.path("components").path("schemas").path("Result").path("properties").path("balanceAfter")).put("type", "string");
        assertThat(OpenApiDiff.breakingChanges(baseline, retyped)).anyMatch(s -> s.contains("타입 변경") && s.contains("balanceAfter"));

        // 3. 엔드포인트 삭제
        ObjectNode noPath = baseline.deepCopy();
        ((ObjectNode) noPath.path("paths")).remove("/api/stock/shipments");
        assertThat(OpenApiDiff.breakingChanges(baseline, noPath)).anyMatch(s -> s.startsWith("삭제됨") && s.contains("/api/stock/shipments"));

        // 4. 요청 필수 속성 추가
        ObjectNode newRequired = baseline.deepCopy();
        ObjectNode shipReq = (ObjectNode) newRequired.path("components").path("schemas").path("ShipmentReq");
        ((ObjectNode) shipReq.path("properties")).putObject("reason").put("type", "string");
        ((com.fasterxml.jackson.databind.node.ArrayNode) shipReq.withArray("required")).add("reason");
        assertThat(OpenApiDiff.breakingChanges(baseline, newRequired)).anyMatch(s -> s.contains("요청 필수 속성 추가") && s.contains("reason"));

        // 5. 하위 호환 변경(응답 속성 추가, 선택 요청 속성 추가)은 통과
        ObjectNode compatible = baseline.deepCopy();
        ((ObjectNode) compatible.path("components").path("schemas").path("Result").path("properties")).putObject("traceId").put("type", "string");
        ((ObjectNode) compatible.path("components").path("schemas").path("ShipmentReq").path("properties")).putObject("memo").put("type", "string");
        assertThat(OpenApiDiff.breakingChanges(baseline, compatible)).isEmpty();
    }
}

package kr.mini.erp.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 기준 OpenAPI(baseline)와 현재 OpenAPI(current)를 비교해 소비자가 깨지는 변경만 골라낸다.
 * 깨지는 변경: 경로·메서드 삭제, 응답 코드 삭제, 응답 속성 삭제·타입 변경, 요청 필수 속성 추가·요청 속성 타입 변경.
 * 허용하는 변경: 경로·메서드·응답 속성·선택 요청 속성 추가.
 */
final class OpenApiDiff {
    private OpenApiDiff() {}

    static List<String> breakingChanges(JsonNode baseline, JsonNode current) {
        List<String> out = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> paths = baseline.path("paths").fields();
        while (paths.hasNext()) {
            var p = paths.next();
            for (Iterator<Map.Entry<String, JsonNode>> ms = p.getValue().fields(); ms.hasNext(); ) {
                var m = ms.next();
                String op = m.getKey().toUpperCase() + " " + p.getKey();
                JsonNode cur = current.path("paths").path(p.getKey()).path(m.getKey());
                if (cur.isMissingNode()) { out.add("삭제됨: " + op); continue; }
                for (Iterator<Map.Entry<String, JsonNode>> rs = m.getValue().path("responses").fields(); rs.hasNext(); ) {
                    var r = rs.next();
                    JsonNode curResp = cur.path("responses").path(r.getKey());
                    if (curResp.isMissingNode()) { out.add("응답 코드 삭제: " + op + " " + r.getKey()); continue; }
                    compareSchema(op + " 응답 " + r.getKey(), schemaOf(baseline, r.getValue()), schemaOf(current, curResp), baseline, current, true, out);
                }
                JsonNode baseReq = m.getValue().path("requestBody").path("content").path("application/json").path("schema");
                JsonNode curReq = cur.path("requestBody").path("content").path("application/json").path("schema");
                if (!baseReq.isMissingNode()) compareSchema(op + " 요청", baseReq, curReq, baseline, current, false, out);
            }
        }
        return out;
    }

    private static JsonNode schemaOf(JsonNode doc, JsonNode response) {
        JsonNode content = response.path("content");
        if (content.isMissingNode() || !content.fields().hasNext()) return content;
        return content.fields().next().getValue().path("schema");
    }

    private static JsonNode resolve(JsonNode doc, JsonNode schema) {
        JsonNode ref = schema.path("$ref");
        if (ref.isMissingNode()) return schema;
        String[] parts = ref.asText().replaceFirst("^#/", "").split("/");
        JsonNode n = doc;
        for (String part : parts) n = n.path(part);
        return n;
    }

    private static void compareSchema(String where, JsonNode base, JsonNode cur, JsonNode baseDoc, JsonNode curDoc, boolean response, List<String> out) {
        base = resolve(baseDoc, base);
        cur = resolve(curDoc, cur);
        if (base.isMissingNode() || base.isEmpty()) return;
        String bt = base.path("type").asText(""), ct = cur.path("type").asText("");
        if (!bt.equals(ct)) { out.add("타입 변경: " + where + " " + bt + " -> " + ct); return; }
        if ("array".equals(bt)) { compareSchema(where + "[]", base.path("items"), cur.path("items"), baseDoc, curDoc, response, out); return; }
        JsonNode baseProps = base.path("properties"), curProps = cur.path("properties");
        for (Iterator<Map.Entry<String, JsonNode>> it = baseProps.fields(); it.hasNext(); ) {
            var prop = it.next();
            JsonNode c = curProps.path(prop.getKey());
            if (c.isMissingNode()) {
                if (response) out.add("응답 속성 삭제: " + where + "." + prop.getKey());
                continue;
            }
            compareSchema(where + "." + prop.getKey(), prop.getValue(), c, baseDoc, curDoc, response, out);
        }
        if (!response) {
            for (Iterator<Map.Entry<String, JsonNode>> it = curProps.fields(); it.hasNext(); ) {
                String name = it.next().getKey();
                boolean wasRequired = contains(base.path("required"), name);
                boolean nowRequired = contains(cur.path("required"), name);
                if (nowRequired && !wasRequired) out.add("요청 필수 속성 추가: " + where + "." + name);
            }
        }
    }

    private static boolean contains(JsonNode arr, String v) {
        for (JsonNode n : arr) if (n.asText().equals(v)) return true;
        return false;
    }
}

package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import kr.mini.erp.audit.AuditLog;
import kr.mini.erp.audit.AuditLogRepository;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class AuditAndApiTest extends ErpTestBase {
    @Autowired MockMvc mvc;
    @Autowired AuditLogRepository audits;

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(String user, String role) {
        return jwt().jwt(j -> j.subject(user).claim("role", role)).authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void 누가_언제_무엇을_바꿨는지_전후값과_함께_남는다() {
        ActorContext.set("kim");
        Item item = itemWithStock("AU-1", 100, 10);
        ActorContext.set("lee");
        inventory.ship(item.getId(), 3, 150, NOV, StockStrategy.CONDITIONAL);

        List<AuditLog> stockLogs = audits.findByEntityTypeAndEntityIdOrderByIdAsc("STOCK", String.valueOf(item.getId()));
        assertThat(stockLogs).extracting(AuditLog::getAction).containsExactly("STOCK_RECEIVE", "STOCK_SHIP");
        assertThat(stockLogs.get(0).getActor()).isEqualTo("kim");
        AuditLog ship = stockLogs.get(1);
        assertThat(ship.getActor()).isEqualTo("lee");
        assertThat(ship.getBeforeValue()).isEqualTo("10");
        assertThat(ship.getAfterValue()).isEqualTo("7");
        assertThat(ship.getCreatedAt()).isNotNull();
        assertThat(audits.findAll()).extracting(AuditLog::getAction).contains("ITEM_CREATE", "JOURNAL_POST");
    }

    @Test
    void 감사_로그는_JPA로_지울_수_없다() {
        itemWithStock("AU-2", 100, 1);
        AuditLog first = audits.findAll().get(0);
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> {
            audits.delete(first);
            audits.flush();
        });
        assertThat(audits.existsById(first.getId())).isTrue();
    }

    @Test
    void API_상태코드_재고부족409_마감423_전표검증과_감사_헤더() throws Exception {
        String body = mvc.perform(post("/api/items").with(as("park", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"API-1\",\"name\":\"볼트\",\"standardCost\":100}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(post("/api/stock/receipts").with(as("park", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":%d,\"qty\":5,\"unitCost\":100,\"date\":\"2026-11-10\"}".formatted(id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(5));
        mvc.perform(post("/api/stock/shipments").with(as("park", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":%d,\"qty\":9,\"unitPrice\":150,\"date\":\"2026-11-11\"}".formatted(id)))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/periods/2026-11/close").with(as("park", "ADMIN"))).andExpect(status().isOk());
        mvc.perform(post("/api/stock/shipments").with(as("park", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":%d,\"qty\":1,\"unitPrice\":150,\"date\":\"2026-11-11\"}".formatted(id)))
                .andExpect(status().isLocked());
        mvc.perform(post("/api/stock/shipments").with(as("park", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":%d,\"qty\":0,\"unitPrice\":150}".formatted(id)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/stocks/" + id).with(as("park", "ADMIN"))).andExpect(jsonPath("$.qty").value(5)).andExpect(jsonPath("$.ledgerSum").value(5));
        mvc.perform(get("/api/audit-logs").with(as("park", "ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.action=='PERIOD_CLOSE')].actor").value("park"));
    }
}

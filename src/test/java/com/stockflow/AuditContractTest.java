package com.stockflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:audit-contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password",
        "stockflow.security.warehouse-password=test-warehouse-password",
        "stockflow.security.sales-password=test-sales-password"
})
class AuditContractTest {
    private static final String ADMIN_PASSWORD = "test-admin-password";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void authenticatedCategoryCreationRecordsOneAuditEventWithoutCredentials() throws Exception {
        long eventCountBefore = auditEventCount();
        String categoryName = "Audit Contract Category " + UUID.randomUUID();

        MvcResult result = mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin", ADMIN_PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + categoryName + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        long categoryId = numericId(result);

        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM categories WHERE id = ?", Long.class, categoryId));
        assertEquals(eventCountBefore + 1, auditEventCount());

        Map<String, Object> event = jdbcTemplate.queryForList("SELECT * FROM audit_events").stream()
                .filter(row -> Long.toString(categoryId).equals(String.valueOf(row.get("resource_id"))))
                .reduce((first, second) -> {
                    throw new AssertionError("category creation must record exactly one matching audit event");
                })
                .orElseThrow(() -> new AssertionError("category creation must record an audit event"));

        assertEquals("CATEGORY_CREATED", event.get("event_type"));
        assertEquals("admin", event.get("actor"));
        assertEquals("CATEGORY", event.get("resource_type"));
        assertEquals(Long.toString(categoryId), String.valueOf(event.get("resource_id")));
        String encodedCredentials = basic("admin", ADMIN_PASSWORD);
        assertFalse(event.values().stream()
                .filter(value -> value != null)
                .map(Object::toString)
                .anyMatch(value -> value.contains(ADMIN_PASSWORD) || value.contains(encodedCredentials)));
    }

    @Test
    void failedCategoryFixtureDoesNotRecordAnAuditEvent() throws Exception {
        String rejectedName = "Audit Contract Forced Failure";
        jdbcTemplate.execute("ALTER TABLE categories ADD CONSTRAINT ck_audit_contract_fixture_failure "
                + "CHECK (name <> '" + rejectedName + "')");
        long eventCountBefore = auditEventCount();

        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin", ADMIN_PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + rejectedName + "\"}"))
                .andExpect(status().isConflict());

        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM categories WHERE name = ?", Long.class, rejectedName));
        assertEquals(eventCountBefore, auditEventCount());
    }

    private long auditEventCount() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_events", Long.class);
        assertTrue(count != null, "audit event count must be available");
        return count;
    }

    private long numericId(MvcResult result) throws Exception {
        JsonNode id = objectMapper.readTree(result.getResponse().getContentAsString()).get("id");
        assertTrue(id != null && id.isIntegralNumber(), "response id must be numeric");
        long value = id.longValue();
        assertTrue(value > 0, "response id must be positive");
        return value;
    }

    private String basic(String username, String password) {
        String credentials = username + ":" + password;
        return "Basic " + Base64.getEncoder()
                .encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }
}

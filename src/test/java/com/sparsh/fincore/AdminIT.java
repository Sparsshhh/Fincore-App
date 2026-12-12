package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdminIT extends AbstractIntegrationTest {

    private static final String[] ADMIN_PATHS = {"/api/v1/admin/users", "/api/v1/admin/transactions",
            "/api/v1/admin/audit-logs"};

    String user, admin;

    @BeforeEach
    void seed() throws Exception {
        user = registerAndLogin("user@example.com", PASSWORD);
        registerAndLogin("other@example.com", PASSWORD);
        register("boss@example.com", PASSWORD);
        makeAdmin("boss@example.com");
        admin = accessToken(login("boss@example.com", PASSWORD));   // the role claim is read at login
        deposit(user, "d1", "50.00").andExpect(status().isOk());
        transfer(user, "t1", "other@example.com", "10.00").andExpect(status().isOk());
        transfer(user, "t2", "other@example.com", "9999.00").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void anOrdinaryUser_isForbiddenFromEveryAdminEndpoint() throws Exception {
        for (String path : ADMIN_PATHS) {
            mvc.perform(get(path).header("Authorization", bearer(user)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    void withoutAToken_everyAdminEndpointIs401() throws Exception {
        for (String path : ADMIN_PATHS) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void anAdmin_seesEveryUser_butNeverAPasswordHash() throws Exception {
        String body = mvc.perform(get("/api/v1/admin/users").header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))   // system, user, other, boss
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains("user@example.com", "other@example.com", "boss@example.com", "SYSTEM", "ADMIN");
        assertThat(body).doesNotContainIgnoringCase("password").doesNotContain("$2");
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = 'user@example.com'", String.class);
        assertThat(body).doesNotContain(hash);
    }

    @Test
    void anAdmin_seesEveryTransaction_failedOnesIncluded_butNoKeysOrHashes() throws Exception {
        String body = mvc.perform(get("/api/v1/admin/transactions").header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].status").value("FAILED"))       // newest first
                .andExpect(jsonPath("$.content[0].failureReason").value("INSUFFICIENT_BALANCE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContainIgnoringCase("idempotency").doesNotContainIgnoringCase("requestHash");
        String hash = jdbc.queryForObject("SELECT request_hash FROM transactions LIMIT 1", String.class);
        assertThat(body).doesNotContain(hash);
    }

    @Test
    void anAdmin_seesTheAuditTrail() throws Exception {
        JsonNode page = mapper.readTree(mvc.perform(get("/api/v1/admin/audit-logs?size=100")
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        String all = page.toString();
        assertThat(all).contains("USER_REGISTERED", "LOGIN_SUCCESS", "MOVEMENT_COMPLETED", "MOVEMENT_FAILED");
        assertThat(page.get("content").get(0).get("id").asLong())
                .isGreaterThan(page.get("content").get(1).get("id").asLong());   // newest first
    }

    @Test
    void paging_isCapped_andABadPageIsABadRequest() throws Exception {
        for (String path : ADMIN_PATHS) {
            mvc.perform(get(path + "?size=100000").header("Authorization", bearer(admin)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(100));
            mvc.perform(get(path + "?page=abc").header("Authorization", bearer(admin)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void adminEndpointsAreReadOnly() throws Exception {
        for (String path : ADMIN_PATHS) {
            mvc.perform(post(path).header("Authorization", bearer(admin)).contentType("application/json").content("{}"))
                    .andExpect(status().isMethodNotAllowed());
        }
    }

    @Test
    void aDemotedAdmin_keepsAccessOnlyUntilTheTokenExpires_butTheRoleIsReReadAtNextLogin() throws Exception {
        jdbc.update("UPDATE users SET role = 'USER' WHERE email = 'boss@example.com'");

        String fresh = accessToken(login("boss@example.com", PASSWORD));
        mvc.perform(get("/api/v1/admin/users").header("Authorization", bearer(fresh)))
                .andExpect(status().isForbidden());
    }
}

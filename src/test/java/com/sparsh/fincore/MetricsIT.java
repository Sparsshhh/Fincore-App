package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;

/**
 * Decision 0033: latency, traffic, errors and saturation are measured, the business numbers are counted, and none of it is
 * readable without the ADMIN role (the health check stays public).
 */
// Spring Boot switches metric export off in tests unless asked, and this class tests the real Prometheus endpoint.
@AutoConfigureObservability
class MetricsIT extends AbstractIntegrationTest {

    private String adminToken() throws Exception {
        register("boss@example.com", PASSWORD);
        makeAdmin("boss@example.com");   // the role is read from the token, so log in after the change
        return accessToken(login("boss@example.com", PASSWORD));
    }

    private String scrape(String admin) throws Exception {
        return mvc.perform(get("/actuator/prometheus").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void healthIsPublic_butMetricsNeedTheAdminRole() throws Exception {
        String user = registerAndLogin("ann@example.com", PASSWORD);
        String admin = adminToken();

        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        for (String path : new String[] {"/actuator/prometheus", "/actuator/metrics", "/actuator/metrics/jvm.memory.used"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", bearer(user))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization", bearer(admin))).andExpect(status().isOk());
        }
    }

    @Test
    void theScrapeShowsLatencyHistograms_connectionPoolSaturation_andTheJvm() throws Exception {
        String admin = adminToken();
        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(admin))).andExpect(status().isOk());

        String text = scrape(admin);

        assertThat(text).contains("http_server_requests_seconds_bucket")   // percentiles can be computed (p95, p99)
                .contains("http_server_requests_seconds_count")            // traffic and, by status tag, errors
                .contains("hikaricp_connections_active")                   // saturation of the database pool
                .contains("hikaricp_connections_pending")
                .contains("jvm_memory_used_bytes");
    }

    @Test
    void moneyMovementsAreCounted_byTypeOutcomeAndReason() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        double completed = counterValue("fincore.movements", "type", "DEPOSIT", "outcome", "completed", "reason", "none");
        double replayed = counterValue("fincore.movements", "type", "DEPOSIT", "outcome", "replayed", "reason", "none");
        double rejected = counterValue("fincore.movements", "type", "TRANSFER", "outcome", "rejected",
                "reason", "INSUFFICIENT_BALANCE");

        deposit(token, "d1", "10.00").andExpect(status().isOk());
        deposit(token, "d1", "10.00").andExpect(status().isOk());                          // the same key again: a replay
        transfer(token, "t1", "bob@example.com", "500.00").andExpect(status().isUnprocessableEntity());

        assertThat(counterValue("fincore.movements", "type", "DEPOSIT", "outcome", "completed", "reason", "none"))
                .isEqualTo(completed + 1);
        assertThat(counterValue("fincore.movements", "type", "DEPOSIT", "outcome", "replayed", "reason", "none"))
                .isEqualTo(replayed + 1);
        assertThat(counterValue("fincore.movements", "type", "TRANSFER", "outcome", "rejected",
                "reason", "INSUFFICIENT_BALANCE")).isEqualTo(rejected + 1);
    }

    @Test
    void loginsAreCountedByOutcome_andTheNumbersAreReadableThroughTheMetricsEndpoint() throws Exception {
        register("ann@example.com", PASSWORD);
        String admin = adminToken();
        double success = counterValue("fincore.logins", "outcome", "success");
        double failed = counterValue("fincore.logins", "outcome", "failed");

        login("ann@example.com", PASSWORD).andExpect(status().isOk());
        login("ann@example.com", "wrong-password-1").andExpect(status().isUnauthorized());

        assertThat(counterValue("fincore.logins", "outcome", "success")).isEqualTo(success + 1);
        assertThat(counterValue("fincore.logins", "outcome", "failed")).isEqualTo(failed + 1);
        mvc.perform(get("/actuator/metrics/fincore.logins").header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("fincore.logins"))
                .andExpect(jsonPath("$.measurements[0].statistic").value("COUNT"));
    }

    @Test
    void noMetricNameOrTagContainsAnEmailOrAnAmount() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);
        fund(token, "123.45");
        String admin = adminToken();

        String text = scrape(admin);

        assertThat(text).doesNotContain("ann@example.com").doesNotContain("boss@example.com").doesNotContain("123.45");
    }
}

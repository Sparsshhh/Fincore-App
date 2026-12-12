package com.sparsh.fincore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** With no free database connection, a request gets a retryable 503, not a 500. */
@TestPropertySource(properties = {
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.datasource.hikari.connection-timeout=1000"})
class PoolExhaustionIT extends AbstractIntegrationTest {

    @Autowired
    DataSource dataSource;

    @Test
    void whenThePoolIsExhausted_theClientGetsTryAgain_andLaterRequestsWork() throws Exception {
        String token = registerAndLogin("pool@example.com", "correct-horse-battery");

        try (Connection hold = dataSource.getConnection()) {   // takes the only connection
            mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer " + token))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("TRY_AGAIN"));
            mvc.perform(post("/api/v1/wallet/deposit").header("Authorization", "Bearer " + token)
                            .header("Idempotency-Key", "k1").contentType("application/json")
                            .content("{\"amount\":\"10.00\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("TRY_AGAIN"));
        }

        // Connection released: the same request, and the same key, now work.
        mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        deposit(token, "k1", "10.00").andExpect(status().isOk());
        assertBooksBalance();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String url) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url);
    }
}

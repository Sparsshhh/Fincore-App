package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class AuthIT extends AbstractIntegrationTest {

    @Autowired
    JwtDecoder jwtDecoder;

    @Test
    void register_createsUserWalletAndAuditRow() throws Exception {
        register("Alice@Example.com", PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.userId").isNumber());

        Long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'alice@example.com'", Long.class);
        Map<String, Object> wallet = jdbc.queryForMap("SELECT type, currency, balance FROM wallets WHERE user_id = ?", userId);
        assertThat(wallet.get("type")).isEqualTo("USER");
        assertThat(wallet.get("currency")).isEqualTo("INR");
        assertThat(wallet.get("balance").toString()).startsWith("0");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action = 'USER_REGISTERED'", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void register_duplicateEmail_returns409_evenWithDifferentCase() throws Exception {
        register("bob@example.com", PASSWORD).andExpect(status().isCreated());

        register("BOB@example.com", PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));

        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'bob@example.com'"))
                .isEqualTo(1);
    }

    @Test
    void register_invalidInput_returns400WithFieldDetails() throws Exception {
        register("not-an-email", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(org.hamcrest.Matchers.startsWith("email:")));

        register("short@example.com", "short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 25 characters, but 75 bytes in UTF-8: over BCrypt's 72-byte limit.
        register("long@example.com", "€".repeat(25))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(count("SELECT COUNT(*) FROM users WHERE role = 'USER'")).isZero();
    }

    @Test
    void login_rejectsOversizedInput_beforeItReachesTheAuditLog() throws Exception {
        login("a".repeat(300) + "@example.com", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        login("someone@example.com", "p".repeat(73))
                .andExpect(status().isBadRequest());

        assertThat(count("SELECT COUNT(*) FROM audit_logs")).isZero();
    }

    @Test
    void anExpiredOrGarbageBearerHeader_doesNotBreakTheLoginAndRegisterEndpoints() throws Exception {
        register("zed@example.com", PASSWORD)
                .andExpect(status().isCreated());

        // A client whose token just expired still re-sends the old header. Public paths must ignore it.
        mvc.perform(post("/api/v1/auth/login")
                        .header("Authorization", "Bearer expired.or.garbage")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("email", "zed@example.com", "password", PASSWORD))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/register")
                        .header("Authorization", "Bearer expired.or.garbage")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("email", "zoe@example.com", "password", PASSWORD))))
                .andExpect(status().isCreated());
    }

    @Test
    void register_refusesNonAsciiEmails_soLookAlikeAccountsCannotExist() throws Exception {
        for (String lookAlike : new String[]{"josé@example.com", "jоse@example.com"}) {   // accent; Cyrillic "о"
            register(lookAlike, PASSWORD)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details[?(@ =~ /email: must be a plain ASCII email address/)]").exists());
        }
        assertThat(count("SELECT COUNT(*) FROM users WHERE role = 'USER'")).isZero();
    }

    @Test
    void aFailedLogin_neverStoresSomethingThatIsNotAnEmail_butKeepsRealAddresses() throws Exception {
        // Someone typed their password into the email field.
        login("MyS3cretPassw0rd!", "whatever-123").andExpect(status().isUnauthorized());
        login("ghost@example.com", "whatever-123").andExpect(status().isUnauthorized());

        List<String> stored = jdbc.queryForList(
                "SELECT CAST(metadata AS CHAR) FROM audit_logs WHERE action = 'LOGIN_FAILED' ORDER BY id", String.class);
        assertThat(stored).hasSize(2);
        assertThat(stored.get(0)).contains("[not an email]").doesNotContainIgnoringCase("S3cret");
        assertThat(stored.get(1)).contains("ghost@example.com");
    }

    @Test
    void anOversizedBody_isRefusedWith413_beforeItIsParsedOrAudited() throws Exception {
        String huge = mapper.writeValueAsString(Map.of("email", "a".repeat(20_000) + "@example.com", "password", "x"));

        mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(huge))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(post("/api/v1/auth/register").contentType("application/json").content(huge))
                .andExpect(status().isPayloadTooLarge());

        assertThat(count("SELECT COUNT(*) FROM audit_logs")).isZero();
    }

    @Test
    void errorBodiesAreJson_evenWhenTheClientAsksForHtml() throws Exception {
        register("html@example.com", PASSWORD);

        // A BusinessException with "Accept: text/html" used to fail while writing its own error body.
        mvc.perform(post("/api/v1/auth/login")
                        .header("Accept", "text/html")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("email", "html@example.com", "password", "wrong-password-1"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void login_returnsTokenWithExpectedClaims() throws Exception {
        register("carol@example.com", PASSWORD);

        var result = login("carol@example.com", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(900));

        Jwt jwt = jwtDecoder.decode(accessToken(result));
        Long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'carol@example.com'", Long.class);
        assertThat(jwt.getSubject()).isEqualTo(String.valueOf(userId));
        assertThat(jwt.getClaimAsString("role")).isEqualTo("USER");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("fincore");
        assertThat(jwt.getExpiresAt().getEpochSecond() - jwt.getIssuedAt().getEpochSecond()).isEqualTo(900);
    }

    @Test
    void login_unknownEmailAndWrongPassword_giveTheSameError() throws Exception {
        register("dave@example.com", PASSWORD);

        JsonNode wrongPassword = mapper.readTree(login("dave@example.com", "wrong-password-123")
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString());
        JsonNode unknownEmail = mapper.readTree(login("nobody@example.com", "wrong-password-123")
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString());

        assertThat(wrongPassword.get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(unknownEmail.get("code")).isEqualTo(wrongPassword.get("code"));
        assertThat(unknownEmail.get("message")).isEqualTo(wrongPassword.get("message"));
    }

    @Test
    void login_disabledUser_isRefused() throws Exception {
        register("erin@example.com", PASSWORD);
        jdbc.update("UPDATE users SET status = 'DISABLED' WHERE email = 'erin@example.com'");

        login("erin@example.com", PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void login_writesAuditRowsForSuccessAndFailure() throws Exception {
        register("frank@example.com", PASSWORD);
        login("frank@example.com", PASSWORD).andExpect(status().isOk());
        login("frank@example.com", "wrong-password-123").andExpect(status().isUnauthorized());
        login("ghost@example.com", "wrong-password-123").andExpect(status().isUnauthorized());

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT action, user_id FROM audit_logs WHERE action LIKE 'LOGIN_%' ORDER BY id");
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("LOGIN_SUCCESS", "LOGIN_FAILED", "LOGIN_FAILED");
        assertThat(rows.get(1).get("user_id")).isNotNull();   // known user, wrong password
        assertThat(rows.get(2).get("user_id")).isNull();      // unknown email
    }

    @Test
    void password_isNeverStoredInPlainTextOrReturned() throws Exception {
        String body = register("gina@example.com", PASSWORD).andReturn().getResponse().getContentAsString();
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = 'gina@example.com'", String.class);
        String loginBody = login("gina@example.com", PASSWORD).andReturn().getResponse().getContentAsString();

        assertThat(hash).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(body).doesNotContain(PASSWORD).doesNotContain(hash);
        assertThat(loginBody).doesNotContain(PASSWORD).doesNotContain(hash);
    }
}

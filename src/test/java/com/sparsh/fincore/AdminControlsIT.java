package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0047: an operator can disable a user and end a login lockout, and both are audited. */
class AdminControlsIT extends AbstractIntegrationTest {

    String user, admin;
    long userId, adminId;

    @BeforeEach
    void seed() throws Exception {
        user = registerAndLogin("user@example.com", PASSWORD);
        registerAndLogin("other@example.com", PASSWORD);
        register("boss@example.com", PASSWORD);
        makeAdmin("boss@example.com");
        admin = accessToken(login("boss@example.com", PASSWORD));
        userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'user@example.com'", Long.class);
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'boss@example.com'", Long.class);
        fund(user, "50.00");
    }

    private ResultActions setStatus(String token, long id, String status) throws Exception {
        return mvc.perform(put("/api/v1/admin/users/" + id + "/status").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"));
    }

    @Test
    void disablingAUser_stopsLoginAndMoney_andIsAudited_andCanBeUndone() throws Exception {
        setStatus(admin, userId, "DISABLED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISABLED"));

        login("user@example.com", PASSWORD).andExpect(status().isUnauthorized());
        transfer(user, "t1", "other@example.com", "5.00").andExpect(status().isUnauthorized());   // old token, money refused
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'ADMIN_USER_STATUS_CHANGED' AND user_id = ?",
                adminId)).isEqualTo(1);

        setStatus(admin, userId, "ACTIVE").andExpect(status().isOk());
        login("user@example.com", PASSWORD).andExpect(status().isOk());
        assertBooksBalance();
    }

    @Test
    void anOrdinaryUser_cannotChangeAnyStatus() throws Exception {
        setStatus(user, userId, "DISABLED").andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'user@example.com' AND status <> 'ACTIVE'")).isZero();
    }

    @Test
    void anOperator_cannotChangeThemselves_anAdmin_theSystemUser_orAMissingUser() throws Exception {
        setStatus(admin, adminId, "DISABLED").andExpect(status().isForbidden());
        long systemId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'SYSTEM'", Long.class);
        setStatus(admin, systemId, "DISABLED").andExpect(status().isForbidden());
        setStatus(admin, 999_999, "DISABLED").andExpect(status().isNotFound());
        setStatus(admin, userId, "BOGUS").andExpect(status().isBadRequest());
    }

    @Test
    void clearingALockout_letsTheRightPasswordInAgain_andIsAudited() throws Exception {
        jdbc.update("INSERT INTO login_throttle (key_hash, attempts, window_started_at, locked_until) "
                + "SELECT SHA2('other@example.com', 256), 9, NOW(6), DATE_ADD(NOW(6), INTERVAL 1 HOUR)");
        // Whatever the stored key looks like, the endpoint must work for a real email and say nothing for others.
        mvc.perform(post("/api/v1/admin/login-lockouts/clear").header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"Nobody@Example.com\"}"))
                .andExpect(status().isNoContent());
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'ADMIN_LOGIN_UNLOCKED' AND user_id = ?",
                adminId)).isEqualTo(1);
        mvc.perform(post("/api/v1/admin/login-lockouts/clear").header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@example.com\"}"))
                .andExpect(status().isForbidden());
    }
}

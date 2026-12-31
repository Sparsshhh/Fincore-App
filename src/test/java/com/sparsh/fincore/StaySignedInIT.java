package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.auth.RefreshTokens;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0058: the refresh cookie. */
class StaySignedInIT extends AbstractIntegrationTest {

    private static final String COOKIE = "fincore_refresh";

    @Autowired
    private RefreshTokens refreshTokens;

    private ResultActions send(String endpoint, Cookie cookie) throws Exception {
        return mvc.perform(post("/api/v1/auth/" + endpoint).cookie(cookie));
    }

    private static Cookie cookieOf(ResultActions result) {
        return result.andReturn().getResponse().getCookie(COOKIE);
    }

    private Cookie signIn(String email) throws Exception {
        register(email, PASSWORD);
        return cookieOf(login(email, PASSWORD).andExpect(status().isOk()));
    }

    @Test
    void theCookieGivesAWorkingAccessToken_andSaysWhoItIs() throws Exception {
        Cookie cookie = signIn("ann@example.com");

        ResultActions refreshed = send("refresh", cookie).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ann@example.com"));

        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(accessToken(refreshed)))).andExpect(status().isOk());
        assertThat(cookieOf(refreshed).getValue()).isNotEqualTo(cookie.getValue());
        send("refresh", cookieOf(refreshed)).andExpect(status().isOk());
    }

    @Test
    void theTokenIsInTheCookieOnly_whichScriptsAndOtherSitesCannotUse() throws Exception {
        register("ann@example.com", PASSWORD);
        ResultActions login = login("ann@example.com", PASSWORD);

        assertThat(login.andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth", "Max-Age=6047");   // 7 days, less a moment
        String token = cookieOf(login).getValue();
        assertThat(login.andReturn().getResponse().getContentAsString()).doesNotContain(token);
        assertThat(count("SELECT COUNT(*) FROM refresh_tokens WHERE token_hash = ?", token)).isZero();     // only its hash
        assertThat(count("SELECT COUNT(*) FROM refresh_tokens")).isEqualTo(1);
    }

    @Test
    void anOldTokenUsedAgain_endsThatSignIn_butNotTheOthers() throws Exception {
        Cookie stolen = signIn("ann@example.com");
        Cookie phone = cookieOf(login("ann@example.com", PASSWORD));
        Cookie current = cookieOf(send("refresh", stolen));
        jdbc.update("UPDATE refresh_tokens SET used_at = used_at - INTERVAL 31 SECOND WHERE used_at IS NOT NULL");

        ResultActions refused = send("refresh", stolen).andExpect(status().isUnauthorized());

        assertThat(cookieOf(refused).getMaxAge()).isZero();
        send("refresh", current).andExpect(status().isUnauthorized());
        send("refresh", phone).andExpect(status().isOk());
    }

    /** Two tabs opened at the same moment, or a reply that never arrived, must not sign anybody out. */
    @Test
    void aTokenUsedAMomentAgo_stillWorks() throws Exception {
        Cookie cookie = signIn("ann@example.com");
        send("refresh", cookie).andExpect(status().isOk());
        send("refresh", cookie).andExpect(status().isOk());
    }

    @Test
    void signingOut_endsTheTokenOnTheServerToo() throws Exception {
        Cookie first = signIn("ann@example.com");
        Cookie cookie = cookieOf(send("refresh", first));

        assertThat(cookieOf(send("logout", cookie).andExpect(status().isNoContent())).getMaxAge()).isZero();

        send("refresh", cookie).andExpect(status().isUnauthorized());
        send("refresh", first).andExpect(status().isUnauthorized());
    }

    @Test
    void usingItDoesNotMoveTheEnd_andAfterItNothingWorks() throws Exception {
        Cookie cookie = cookieOf(send("refresh", signIn("ann@example.com")));
        assertThat(count("SELECT COUNT(DISTINCT expires_at) FROM refresh_tokens")).isEqualTo(1);

        jdbc.update("UPDATE refresh_tokens SET expires_at = NOW(6) - INTERVAL 1 SECOND");

        send("refresh", cookie).andExpect(status().isUnauthorized());
        assertThat(refreshTokens.purgeExpired()).isEqualTo(2);
    }

    @Test
    void someoneWhoWasLocked_getsNoNewToken() throws Exception {
        Cookie cookie = signIn("ann@example.com");
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE email = 'ann@example.com'");

        send("refresh", cookie).andExpect(status().isUnauthorized());
        assertThat(count("SELECT COUNT(*) FROM refresh_tokens")).isZero();
    }

    @Test
    void withoutACookieNobodyIsSignedIn_andAMadeUpOneIsRefused() throws Exception {
        mvc.perform(post("/api/v1/auth/refresh")).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/logout")).andExpect(status().isNoContent());
        send("refresh", new Cookie(COOKIE, "made-up")).andExpect(status().isUnauthorized());
    }
}

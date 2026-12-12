package com.sparsh.fincore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

class SecurityIT extends AbstractIntegrationTest {

    private static final String PROTECTED = "/api/v1/_test/ping";   // test-only endpoint, see TestPingController

    @Autowired
    JwtEncoder jwtEncoder;

    @Test
    void noToken_returns401_inTheStandardErrorShape() throws Exception {
        mvc.perform(get(PROTECTED))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.path").value(PROTECTED))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void garbageToken_returns401() throws Exception {
        mvc.perform(get(PROTECTED).header("Authorization", "Bearer not.a.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void expiredToken_returns401() throws Exception {
        Instant issued = Instant.now().minus(2, ChronoUnit.HOURS);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("fincore").subject("1").claim("role", "USER")
                .issuedAt(issued).expiresAt(issued.plus(15, ChronoUnit.MINUTES))
                .build();
        String expired = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        mvc.perform(get(PROTECTED).header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithWrongIssuer_returns401() throws Exception {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("someone-else").subject("1").claim("role", "ADMIN")
                .issuedAt(now).expiresAt(now.plus(15, ChronoUnit.MINUTES))
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        mvc.perform(get(PROTECTED).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validToken_reachesProtectedEndpoint_withTheUserIdFromTheToken() throws Exception {
        String token = registerAndLogin("hank@example.com", PASSWORD);
        Long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'hank@example.com'", Long.class);

        mvc.perform(get(PROTECTED).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId));
    }

    @Test
    void userRole_onAdminPath_returns403() throws Exception {
        String token = registerAndLogin("ivy@example.com", PASSWORD);

        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void adminRole_passesTheAdminRule() throws Exception {
        register("jack@example.com", PASSWORD);
        makeAdmin("jack@example.com");
        String token = accessToken(login("jack@example.com", PASSWORD));

        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());   // the full admin behaviour is covered in AdminIT
    }

    @Test
    void aStaleTokenOnTheHealthEndpoint_isIgnored() throws Exception {
        mvc.perform(get("/actuator/health").header("Authorization", "Bearer expired.or.garbage"))
                .andExpect(status().isOk());
    }

    @Test
    void anAuthRouteThatIsNotLoginOrRegister_isNotPublicByAccident() throws Exception {
        // A future /auth/me must need a token (it has to know who is asking), so only the two exact paths are public.
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/login")).andExpect(status().isUnauthorized());          // wrong method
        mvc.perform(get("/api/v1/auth/register/extra")).andExpect(status().isUnauthorized());
    }

    @Test
    void healthEndpoint_isOpen() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}

package com.sparsh.fincore.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Decision 0040. Every path check uses the decoded path Spring routes on, so a percent-encoded letter can no longer
 * reach an endpoint while slipping past its rate limit. EncodedPathFilter refuses such paths first; these tests pin
 * the second layer on its own, so it still holds if that filter is ever removed or reordered.
 */
class RateLimitPathsTest {

    private static MockHttpServletRequest request(String method, String rawUri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, rawUri);
        request.setRequestURI(rawUri);   // exactly as it arrived, still encoded
        return request;
    }

    @Test
    void theDecodedPath_isWhatSpringRoutesOn() {
        assertThat(RequestPaths.of(request("POST", "/api/v1/%74ransfers"))).isEqualTo("/api/v1/transfers");
        assertThat(RequestPaths.of(request("GET", "/api/v1/wallet;jsessionid=abc"))).isEqualTo("/api/v1/wallet");
        MockHttpServletRequest withContext = request("GET", "/app/api/v1/wallet");
        withContext.setContextPath("/app");
        assertThat(RequestPaths.of(withContext)).isEqualTo("/api/v1/wallet");
    }

    @Test
    void theLoginAndRegisterLimits_applyToAnEncodedSpellingToo() {
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/login"))).isEqualTo("login");
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/%6cogin"))).isEqualTo("login");
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/%72egister"))).isEqualTo("register");
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/%6C%6F%67%69%6E"))).isEqualTo("login");
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/%72efresh"))).isEqualTo("session");
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/auth/logout"))).isEqualTo("session");
        assertThat(IpRateLimitFilter.limiterNameFor(request("GET", "/api/v1/auth/login"))).isNull();
        assertThat(IpRateLimitFilter.limiterNameFor(request("POST", "/api/v1/wallet"))).isNull();
    }

    @Test
    void theMovementLimit_appliesToAnEncodedSpellingToo() {
        assertThat(UserRateLimitFilter.isMovement(request("POST", "/api/v1/transfers"))).isTrue();
        assertThat(UserRateLimitFilter.isMovement(request("POST", "/api/v1/%74ransfers"))).isTrue();
        assertThat(UserRateLimitFilter.isMovement(request("POST", "/api/v1/wallet/%77ithdraw"))).isTrue();
        assertThat(UserRateLimitFilter.isMovement(request("POST", "/api/v1/wallet/deposit;x=y"))).isTrue();
        assertThat(UserRateLimitFilter.isMovement(request("GET", "/api/v1/transfers"))).isFalse();
    }

    @Test
    void thePublicPathList_readsTheDecodedPathAsWell() {
        assertThat(PublicEndpoints.INSTANCE.matches(request("POST", "/api/v1/auth/%6cogin"))).isTrue();
        assertThat(PublicEndpoints.INSTANCE.matches(request("GET", "/%61ctuator/health"))).isTrue();
        assertThat(PublicEndpoints.INSTANCE.matches(request("GET", "/api/v1/%77allet"))).isFalse();
    }
}

package com.sparsh.fincore.auth;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ClientAddress;
import com.sparsh.fincore.common.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** No business logic here: validate, delegate, return a DTO. The refresh token travels only in its cookie (0058). */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Public: no token needed.")
@SecurityRequirements   // empty on purpose: these endpoints need no bearer token
public class AuthController {

    static final String COOKIE = "fincore_refresh";

    private final AuthService auth;
    private final Clock clock;
    private final boolean secureCookie;

    public AuthController(AuthService auth, Clock clock, @Value("${fincore.secure-cookie}") boolean secureCookie) {
        this.auth = auth;
        this.clock = clock;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/register")
    @Operation(summary = "Create a user and their INR wallet")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        return auth.register(request, ClientAddress.of(http));
    }

    @PostMapping("/login")
    @Operation(summary = "Log in and receive a short-lived access token",
            description = "Also sets a cookie that /refresh trades for the next access token, for at most 7 days.")
    public TokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
                               HttpServletResponse response) {
        return answer(auth.login(request, ClientAddress.of(http)), response);
    }

    @PostMapping("/refresh")
    @Operation(summary = "A new access token for the browser that is still signed in",
            description = "Works from the cookie alone. 204 when there is no cookie: nobody is signed in here.")
    public ResponseEntity<TokenResponse> refresh(
            @Parameter(hidden = true) @CookieValue(name = COOKIE, required = false) String token,
            HttpServletResponse response) {
        if (token == null) {
            return ResponseEntity.noContent().build();
        }
        SignedIn next = auth.refresh(token).orElseThrow(() -> {
            setCookie(response, "", Duration.ZERO);
            return new BusinessException(ErrorCode.UNAUTHENTICATED);
        });
        return ResponseEntity.ok(answer(next, response));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Sign this browser out")
    public void logout(@Parameter(hidden = true) @CookieValue(name = COOKIE, required = false) String token,
                       HttpServletResponse response) {
        if (token != null) {
            auth.logout(token);
        }
        setCookie(response, "", Duration.ZERO);
    }

    private TokenResponse answer(SignedIn signedIn, HttpServletResponse response) {
        setCookie(response, signedIn.refresh().token(),
                Duration.between(clock.instant(), signedIn.refresh().expiresAt()));
        return signedIn.access();
    }

    /**
     * HttpOnly: no script can read it. SameSite=Strict: another site cannot make the browser send it, which is why the
     * two endpoints that read it need no CSRF token. The path keeps it out of every other request.
     */
    private void setCookie(HttpServletResponse response, String value, Duration maxAge) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value).httpOnly(true)
                .secure(secureCookie).sameSite("Strict").path("/api/v1/auth").maxAge(maxAge).build().toString());
    }
}

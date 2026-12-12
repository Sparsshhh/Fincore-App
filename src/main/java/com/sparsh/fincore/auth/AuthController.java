package com.sparsh.fincore.auth;

import com.sparsh.fincore.common.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** No business logic here: validate, delegate, return a DTO. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Public: no token needed.")
@SecurityRequirements   // empty on purpose: these two endpoints need no bearer token
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    @Operation(summary = "Create a user and their INR wallet")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        return auth.register(request, ClientAddress.of(http));
    }

    @PostMapping("/login")
    @Operation(summary = "Log in and receive a short-lived access token")
    public TokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return auth.login(request, ClientAddress.of(http));
    }
}

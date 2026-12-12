package com.sparsh.fincore.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Length limits matter here: this endpoint is public, and the email is written to the audit log on failure. */
public record LoginRequest(
        @NotBlank @Size(max = 255) String email,
        @NotBlank @Size(max = 72) String password) {
}

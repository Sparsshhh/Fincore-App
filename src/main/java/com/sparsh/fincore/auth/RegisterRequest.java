package com.sparsh.fincore.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;

public record RegisterRequest(
        // Plain ASCII only. The unique index compares exact bytes, so without this, look-alike addresses
        // (a precomposed and a decomposed "é", or a Cyrillic "а") would be different accounts, which matters
        // once money is sent to an address. Uppercase is accepted and lowercased by the service.
        @NotBlank @Email @Size(max = 255)
        @Pattern(regexp = "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}",
                message = "must be a plain ASCII email address")
        String email,
        @NotBlank @Size(min = 8, max = 72) String password) {

    /** BCrypt reads only the first 72 bytes, so a longer password is refused rather than silently cut. */
    @JsonIgnore
    @AssertTrue(message = "must be at most 72 bytes in UTF-8")
    public boolean isPasswordWithinBcryptLimit() {
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}

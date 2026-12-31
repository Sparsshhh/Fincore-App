package com.sparsh.fincore.auth;

/** {@code email} says whose token it is: after a refresh the page has nothing else to know it from. */
public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds, String email) {
}

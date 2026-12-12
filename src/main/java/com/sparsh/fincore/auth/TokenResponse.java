package com.sparsh.fincore.auth;

public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {
}

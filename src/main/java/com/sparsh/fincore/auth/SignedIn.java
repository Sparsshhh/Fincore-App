package com.sparsh.fincore.auth;

/** What a sign-in gives: the access token for the response body, and the refresh token for the cookie. */
public record SignedIn(TokenResponse access, RefreshTokens.Issued refresh) {
}

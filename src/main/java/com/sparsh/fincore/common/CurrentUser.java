package com.sparsh.fincore.common;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The logged-in user. The id always comes from the verified token, never from the request. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static long id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            return Long.parseLong(token.getToken().getSubject());
        }
        throw new BusinessException(ErrorCode.UNAUTHENTICATED);
    }
}

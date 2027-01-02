package com.sparsh.fincore.common;

import jakarta.servlet.http.HttpServletRequest;

/**
 * "Who is calling", defined in one place: the login and register audit rows, and the per-address rate limit, all
 * use it, so they can never disagree about the address.
 * <p>
 * It is the TCP peer, never a header such as X-Forwarded-For: a header the caller can set would let them pick a
 * fresh "address" for every request and never be limited (decision 0032). Behind a reverse proxy, configure
 * Tomcat's trusted-proxy support (server.request.header.forwarded.strategy=web-server plus
 * server.tomcat.remoteip.internal-proxies, see docs/api.md); the peer address then becomes the real client, and this
 * is the only line that needs to know about it.
 */
public final class ClientAddress {

    private ClientAddress() {
    }

    public static String of(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}

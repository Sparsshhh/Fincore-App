package com.sparsh.fincore.support;

import com.sparsh.fincore.common.CurrentUser;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Test-only protected endpoint, so token handling can be tested before any real protected endpoint exists. */
@RestController
class TestPingController {

    @GetMapping("/api/v1/_test/ping")
    Map<String, Object> ping() {
        return Map.of("userId", CurrentUser.id());
    }

    /** A real server bug: an exception nobody expected. Must stay a 500 that is logged in full. */
    @GetMapping("/api/v1/_test/boom")
    Map<String, Object> boom() {
        throw new IllegalStateException("internal detail that must never reach a client");
    }

    /**
     * A real server bug of the same exception family as the duplicate-key finding: Jackson cannot build this
     * type at all (InvalidDefinitionException), whatever the client sends. It must stay a 500, which proves
     * the duplicate-key fix did not simply map that whole family to 400.
     */
    @PostMapping("/api/v1/_test/unbuildable")
    Map<String, Object> unbuildable(@RequestBody Unbuildable body) {
        return Map.of();
    }

    interface Unbuildable {
        String value();
    }
}

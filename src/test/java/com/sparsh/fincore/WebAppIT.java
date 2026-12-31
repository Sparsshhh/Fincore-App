package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Decision 0036: the web app's page and files are served without a token, with a strict Content-Security-Policy on the
 * page, and nothing else is opened. The test uses its own small files under src/test/resources/static, so it does not
 * depend on whether the real frontend was built.
 */
class WebAppIT extends AbstractIntegrationTest {

    private static final String CSP = "Content-Security-Policy";

    @Test
    void thePage_isServedWithoutAToken_withAStrictContentSecurityPolicy() throws Exception {
        mvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("web-app-test-page")))
                .andExpect(header().string(CSP, org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().string(CSP, org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
                .andExpect(header().string(CSP, org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("unsafe"))));
    }

    @Test
    void theRoot_opensThePage_withTheSamePolicy() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"))
                .andExpect(header().exists(CSP));
    }

    @Test
    void theScriptsAndTheIcon_areServedWithoutAToken() throws Exception {
        mvc.perform(get("/assets/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("web-app-test-asset")));
        mvc.perform(get("/favicon.svg")).andExpect(status().isOk());
        assertThat(statusOf(mvc.perform(get("/assets/missing.js")))).isEqualTo(404);   // missing, not "log in first"
    }

    /** Decision 0053: hashed files are kept by the browser; the page and the API's answers never are. */
    @Test
    void onlyTheHashedFiles_mayBeCached() throws Exception {
        String cache = "Cache-Control";
        mvc.perform(get("/assets/app.js")).andExpect(header().string(cache, "max-age=31536000, public, immutable"));
        String token = registerAndLogin("cache@example.com", PASSWORD);
        for (var request : List.of(get("/index.html"), get("/assets/missing.js"),
                get("/api/v1/wallet").header("Authorization", bearer(token)))) {
            mvc.perform(request).andExpect(header().string(cache, org.hamcrest.Matchers.containsString("no-store")));
        }
    }

    @Test
    void aStaleTokenOnThePage_isIgnored_soAnExpiredSessionCanStillReachTheSignInPage() throws Exception {
        mvc.perform(get("/index.html").header("Authorization", "Bearer expired.or.garbage"))
                .andExpect(status().isOk());
    }

    @Test
    void nothingElseIsOpened() throws Exception {
        assertThat(statusOf(mvc.perform(post("/")))).isEqualTo(401);             // GET only
        assertThat(statusOf(mvc.perform(post("/index.html")))).isEqualTo(401);
        assertThat(statusOf(mvc.perform(get("/somewhere-else")))).isEqualTo(401);
        assertThat(statusOf(mvc.perform(get("/assets")))).isEqualTo(401);       // the folder itself is not a file
        assertThat(statusOf(mvc.perform(get("/api/v1/wallet")))).isEqualTo(401);
    }

    @Test
    void thePagePolicy_isNotAddedToTheApiOrToSwagger() throws Exception {
        String token = registerAndLogin("web@example.com", PASSWORD);
        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(CSP));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andExpect(header().doesNotExist(CSP));
    }
}

package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

/** The API can be explored in a browser without a token, and the document describes the real endpoints. */
class OpenApiIT extends AbstractIntegrationTest {

    private JsonNode apiDocs() throws Exception {
        return mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void theOpenApiDocument_isPublic_andListsEveryEndpoint() throws Exception {
        JsonNode paths = apiDocs().get("paths");

        for (String path : new String[]{"/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/wallet",
                "/api/v1/wallet/statement", "/api/v1/wallet/deposit", "/api/v1/wallet/withdraw", "/api/v1/transfers",
                "/api/v1/transactions", "/api/v1/transactions/{id}", "/api/v1/admin/users",
                "/api/v1/admin/transactions", "/api/v1/admin/audit-logs"}) {
            assertThat(paths.has(path)).as(path).isTrue();
        }
    }

    @Test
    void theBearerSchemeIsDocumented_andTheAuthEndpointsNeedNoToken() throws Exception {
        JsonNode docs = apiDocs();

        assertThat(docs.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        // Every operation inherits the global requirement, so a normal endpoint carries no override of its own...
        assertThat(docs.at("/security").toString()).contains("bearerAuth");
        assertThat(docs.at("/paths/~1api~1v1~1transfers/post/security").isMissingNode()).isTrue();
        // ...while login and register explicitly override it with an empty list, which means "no token needed".
        for (String publicPath : new String[]{"~1api~1v1~1auth~1login", "~1api~1v1~1auth~1register"}) {
            JsonNode security = docs.at("/paths/" + publicPath + "/post/security");
            assertThat(security.isArray()).as(publicPath).isTrue();
            assertThat(security).as(publicPath).isEmpty();
        }
    }

    @Test
    void theIdempotencyKeyIsDocumentedAsRequired() throws Exception {
        JsonNode parameters = apiDocs().at("/paths/~1api~1v1~1transfers/post/parameters");

        boolean found = false;
        for (JsonNode p : parameters) {
            if ("Idempotency-Key".equals(p.get("name").asText())) {
                found = true;
                assertThat(p.get("required").asBoolean()).isTrue();
            }
        }
        assertThat(found).isTrue();
    }

    @Test
    void swaggerUi_isReachableWithoutAToken_evenWithAStaleHeader() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer expired.or.garbage")).andExpect(status().isOk());
    }

    @Test
    void documentationPathsAreReadOnlyPublic_otherPathsStillNeedAToken() throws Exception {
        mvc.perform(get("/v3/api-docs-private")).andExpect(status().isUnauthorized());
        mvc.perform(get("/swagger-ui-private")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/wallet")).andExpect(status().isUnauthorized());
    }
}

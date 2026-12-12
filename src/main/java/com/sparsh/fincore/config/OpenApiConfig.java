package com.sparsh.fincore.config;

import java.math.BigDecimal;
import org.springdoc.core.utils.SpringDocUtils;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wiring only. Documents the bearer token so "Authorize" in Swagger UI works. */
@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearerAuth";

    static {
        // Amounts travel as JSON strings (see MoneyJsonConfig), so the documentation must say "string", not "number".
        SpringDocUtils.getConfig().replaceWithClass(BigDecimal.class, String.class);
    }

    @Bean
    OpenAPI fincoreOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("FinCore API")
                        .version("v1")
                        .description("A digital wallet backend on a double-entry ledger. Log in at /api/v1/auth/login, "
                                + "then press Authorize and paste the access token. Every money movement needs an "
                                + "Idempotency-Key header (a UUID is recommended)."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}

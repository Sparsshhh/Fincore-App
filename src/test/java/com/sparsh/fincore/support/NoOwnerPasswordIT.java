package com.sparsh.fincore.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Decision 0045. The service can run with Flyway off and without the owner password: a separate step migrates the
 * schema (as the owner), and the running service then only ever connects as the restricted application account.
 */
@SpringBootTest(properties = {"spring.flyway.enabled=false", "fincore.demo-deposits.enabled=true"})
class NoOwnerPasswordIT extends AbstractIntegrationTest {

    @Autowired
    ApplicationContext context;

    /** What the migrate-only run does: the owner account migrates the schema and grants the application account. */
    @BeforeAll
    static void migrateAsTheOwner() {
        FluentConfiguration flyway = Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD)
                .locations("classpath:db/migration", "classpath:db/grants")
                .placeholders(Map.of("app_user", APP_USER));
        flyway.load().migrate();
    }

    @Test
    void theServiceStartsAndWorks_withNoFlywayInIt() throws Exception {
        assertThat(context.getBeansOfType(Flyway.class)).isEmpty();

        String token = registerAndLogin("ann@example.com", PASSWORD);
        fund(token, "25.00");
        deposit(token, "k1", "5.00").andExpect(status().isOk());
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("30.00");
        assertBooksBalance();
    }
}

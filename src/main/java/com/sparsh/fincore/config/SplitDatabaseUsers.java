package com.sparsh.fincore.config;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.flyway.FlywayProperties;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Two database users instead of one (decision 0031).
 * <ul>
 *   <li>The MIGRATION user (spring.flyway.user) may change the schema. It is used only while Flyway runs at startup.</li>
 *   <li>The APPLICATION user (spring.datasource.username) is what the running service uses all day. It can read and
 *       write rows but cannot edit or delete ledger and audit rows, and cannot alter the schema.</li>
 * </ul>
 * When the two differ, Flyway also runs db/grants/afterMigrate.sql, which gives the application user exactly the
 * table privileges it needs. When they are the same user (a laptop with one database account), nothing extra runs
 * and the setup behaves as before, with the weaker protection that implies.
 */
@Configuration
// Only when this process migrates (decision 0045): a service started with Flyway off has no Flyway settings to read.
@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true", matchIfMissing = true)
class SplitDatabaseUsers {

    /** The user name is placed into a GRANT statement, so only plain characters are allowed. */
    private static final Pattern SAFE_USER = Pattern.compile("[A-Za-z0-9_]{1,32}");

    @Bean
    FlywayConfigurationCustomizer grantsForTheApplicationUser(DataSourceProperties datasource, FlywayProperties flyway) {
        return configuration -> apply(configuration, datasource.getUsername(), flyway.getUser());
    }

    static void apply(FluentConfiguration configuration, String applicationUser, String migrationUser) {
        if (migrationUser == null || migrationUser.equals(applicationUser)) {
            return;
        }
        if (applicationUser == null || !SAFE_USER.matcher(applicationUser).matches()) {
            throw new IllegalArgumentException(
                    "The database user name must be 1 to 32 letters, digits or underscores to receive grants.");
        }
        String[] locations = new String[configuration.getLocations().length + 1];
        for (int i = 0; i < locations.length - 1; i++) {
            locations[i] = configuration.getLocations()[i].getDescriptor();
        }
        locations[locations.length - 1] = "classpath:db/grants";
        Map<String, String> placeholders = new HashMap<>(configuration.getPlaceholders());
        placeholders.put("app_user", applicationUser);
        configuration.locations(locations).placeholders(placeholders);
    }
}

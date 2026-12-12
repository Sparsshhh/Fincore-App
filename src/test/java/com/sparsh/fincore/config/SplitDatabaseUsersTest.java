package com.sparsh.fincore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;

class SplitDatabaseUsersTest {

    private static FluentConfiguration configuration() {
        return Flyway.configure().locations("classpath:db/migration");
    }

    private static String[] locations(FluentConfiguration c) {
        return Arrays.stream(c.getLocations()).map(l -> l.getDescriptor()).toArray(String[]::new);
    }

    @Test
    void differentUsers_addTheGrantsLocationAndThePlaceholder() {
        FluentConfiguration c = configuration();

        SplitDatabaseUsers.apply(c, "fincore_app", "fincore_owner");

        assertThat(locations(c)).containsExactlyInAnyOrder("classpath:db/migration", "classpath:db/grants");   // Flyway sorts its locations
        assertThat(c.getPlaceholders()).containsEntry("app_user", "fincore_app");
    }

    @Test
    void oneUserForBoth_changesNothing() {
        FluentConfiguration c = configuration();

        SplitDatabaseUsers.apply(c, "fincore", "fincore");

        assertThat(locations(c)).containsExactly("classpath:db/migration");
        assertThat(c.getPlaceholders()).doesNotContainKey("app_user");
    }

    @Test
    void noMigrationUserConfigured_changesNothing() {
        FluentConfiguration c = configuration();

        SplitDatabaseUsers.apply(c, "fincore", null);

        assertThat(locations(c)).containsExactly("classpath:db/migration");
    }

    @Test
    void aUserNameThatCouldBreakOutOfTheGrantStatement_isRefused() {
        for (String bad : new String[]{"app'; DROP TABLE users; --", "a b", "", "x".repeat(33), "app'@'%", null}) {
            assertThatThrownBy(() -> SplitDatabaseUsers.apply(configuration(), bad, "fincore_owner"))
                    .as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}

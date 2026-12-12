package com.sparsh.fincore.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Decision 0045. With fincore.migrate-only=true the process migrates the schema and exits: Flyway has already run by
 * the time a runner starts. (Run it with --server.port=0: the security setup needs a web server, so it gets a random
 * port for the second or two it lives.) This is the only place the owner password is needed. The service that answers requests
 * is started with FINCORE_FLYWAY_ENABLED=false and without the owner password at all, so an attacker who takes over
 * the running service cannot rewrite the ledger or the schema with it.
 */
@Component
@ConditionalOnProperty(name = "fincore.migrate-only", havingValue = "true")
class MigrateOnly implements ApplicationRunner {

    private final ApplicationContext context;

    MigrateOnly(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        System.exit(SpringApplication.exit(context, () -> 0));
    }
}

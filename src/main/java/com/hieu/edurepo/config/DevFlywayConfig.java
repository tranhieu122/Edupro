package com.hieu.edurepo.config;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * In local dev profile, repair failed Flyway schema history entries before migrating
 * so fixing a broken migration file unblocks startup without manual SQL cleanup.
 */
@Configuration
@Profile("dev")
public class DevFlywayConfig {

    @Bean
    public FlywayMigrationStrategy devFlywayMigrationStrategy() {
        return flyway -> {
            flyway.repair();
            flyway.migrate();
        };
    }
}

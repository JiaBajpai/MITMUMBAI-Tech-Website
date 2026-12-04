package com.mittechkernel.backend.bootstrap;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Keeps the dev migration bundle demo-free while allowing databases that already
 * applied the historical V9/V10 demo seeds to start. Pending versioned migrations
 * are also allowed so a newly added migration can be applied on the next boot.
 * Every other validation error remains fatal.
 */
@Component
@Profile("dev")
public class DevFlywayMigrationStrategy implements FlywayMigrationStrategy {
    private static final Set<String> EXCLUDED_DEMO_VERSIONS = Set.of("9", "10");

    @Override
    public void migrate(Flyway flyway) {
        ValidateResult validation = flyway.validateWithResult();
        if (!isOnlyExcludedDemoMigrations(validation)) {
            throw new FlywayException(validation.getAllErrorMessages());
        }

        // Flyway's ignore patterns are type-wide, not version-specific. They are
        // applied only after the preflight proves V9/V10 are the only missing
        // migrations and every other difference is a pending migration, so a
        // missing or changed migration at any other version still fails.
        Flyway.configure()
                .configuration(flyway.getConfiguration())
                .ignoreMigrationPatterns("versioned:missing", "versioned:pending")
                .load()
                .migrate();
    }

    static boolean isOnlyExcludedDemoMigrations(ValidateResult validation) {
        if (validation.validationSuccessful) return true;
        if (validation.invalidMigrations.isEmpty()) return false;
        return validation.invalidMigrations.stream()
                .allMatch(migration -> isExcludedDemoMigration(migration) || isPendingMigration(migration));
    }

    private static boolean isExcludedDemoMigration(ValidateOutput migration) {
        if (!EXCLUDED_DEMO_VERSIONS.contains(migration.version) || migration.errorDetails == null
                || migration.errorDetails.errorCode != CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED) {
            return false;
        }
        String expectedDescription = migration.version.equals("9") ? "seed demo users" : "seed demo data";
        return migration.description != null && migration.description.equalsIgnoreCase(expectedDescription);
    }

    private static boolean isPendingMigration(ValidateOutput migration) {
        return migration.errorDetails != null
                && migration.errorDetails.errorCode == CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED;
    }
}

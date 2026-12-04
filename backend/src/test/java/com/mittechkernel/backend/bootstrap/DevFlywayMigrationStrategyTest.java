package com.mittechkernel.backend.bootstrap;

import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.ErrorDetails;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DevFlywayMigrationStrategyTest {
    @Test
    void compatibilityStrategyIsLimitedToDevProfile() {
        Profile profile = DevFlywayMigrationStrategy.class.getAnnotation(Profile.class);
        assertThat(profile).isNotNull();
        assertThat(profile.value()).containsExactly("dev");
    }

    @Test
    void acceptsOnlyMissingHistoricalV9AndV10DemoEntries() {
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("9", "seed demo users", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED),
                migration("10", "seed demo data", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED))))
                .isTrue();
    }

    @Test
    void acceptsPendingVersionedMigrationsAlongsideMissingDemoEntries() {
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("9", "seed demo users", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED),
                migration("10", "seed demo data", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED),
                migration("18", "remove faculty and add student domains", CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED))))
                .isTrue();
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("18", "remove faculty and add student domains", CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED))))
                .isTrue();
    }

    @Test
    void rejectsOtherMissingVersionsAndChecksumOrDescriptionErrors() {
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("11", "project github repositories", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED))))
                .isFalse();
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("9", "seed demo users", CoreErrorCode.CHECKSUM_MISMATCH))))
                .isFalse();
        assertThat(DevFlywayMigrationStrategy.isOnlyExcludedDemoMigrations(validation(
                migration("10", "unexpected migration", CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED))))
                .isFalse();
    }

    private static ValidateResult validation(ValidateOutput... invalid) {
        return new ValidateResult("jdbc:postgresql://localhost/tech_kernel", "", null, false,
                invalid.length, List.of(invalid), List.of());
    }

    private static ValidateOutput migration(String version, String description, CoreErrorCode errorCode) {
        return new ValidateOutput(version, description, "", new ErrorDetails(errorCode, "validation error"));
    }
}

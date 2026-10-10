package com.mittechkernel.backend.bootstrap;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuperAdminPasswordRecoveryCommandTest {
    @Test
    void requiresExactOptInAndInteractiveTerminal() {
        assertThat(SuperAdminPasswordRecoveryCommand.isExplicitlyEnabled("true")).isTrue();
        assertThat(SuperAdminPasswordRecoveryCommand.isExplicitlyEnabled(null)).isFalse();
        assertThat(SuperAdminPasswordRecoveryCommand.isExplicitlyEnabled("TRUE")).isFalse();
        assertThat(SuperAdminPasswordRecoveryCommand.hasInteractiveConsole(null)).isFalse();
    }

    @Test
    void onlyAcceptsExactProductionSupabasePoolerTargetConfirmation() {
        MockEnvironment env = environment("prod", "jdbc:postgresql://aws-0-ap-south-1.pooler.supabase.com:6543/postgres?sslmode=require");
        assertThatCode(() -> SuperAdminPasswordRecoveryCommand.requireSafeTarget(env,
                "aws-0-ap-south-1.pooler.supabase.com:6543/postgres")).doesNotThrowAnyException();
        for (String confirmation : new String[]{null, "aws-0-ap-south-1.pooler.supabase.com:6543/other", "localhost:6543/postgres"}) {
            assertThatThrownBy(() -> SuperAdminPasswordRecoveryCommand.requireSafeTarget(env, confirmation))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void refusesMissingOrUnexpectedProfileAndUnsafeDatabaseUrls() {
        assertThatThrownBy(() -> SuperAdminPasswordRecoveryCommand.requireSafeTarget(
                environment("dev", "jdbc:postgresql://aws-0-ap-south-1.pooler.supabase.com:6543/postgres"),
                "aws-0-ap-south-1.pooler.supabase.com:6543/postgres")).isInstanceOf(IllegalStateException.class);
        for (String url : new String[]{"", "jdbc:postgresql://localhost:6543/postgres",
                "jdbc:postgresql://db.example.com:6543/postgres",
                "jdbc:postgresql://user:secret@aws-0-ap-south-1.pooler.supabase.com:6543/postgres",
                "jdbc:postgresql://aws-0-ap-south-1.pooler.supabase.com:5432/tech_kernel"}) {
            assertThatThrownBy(() -> SuperAdminPasswordRecoveryCommand.requireSafeTarget(
                    environment("prod", url), "aws-0-ap-south-1.pooler.supabase.com:6543/postgres"))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    private MockEnvironment environment(String profile, String url) {
        MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", url);
        env.setActiveProfiles(profile);
        return env;
    }
}

package com.mittechkernel.backend.bootstrap;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalSuperAdminPasswordRecoveryCommandTest {

    @Test
    void requiresExactOptInAndInteractiveTerminal() {
        assertThat(LocalSuperAdminPasswordRecoveryCommand.isExplicitlyEnabled("true")).isTrue();
        assertThat(LocalSuperAdminPasswordRecoveryCommand.isExplicitlyEnabled(null)).isFalse();
        assertThat(LocalSuperAdminPasswordRecoveryCommand.isExplicitlyEnabled("TRUE")).isFalse();
        assertThat(LocalSuperAdminPasswordRecoveryCommand.hasInteractiveConsole(null)).isFalse();
    }

    @Test
    void onlyAcceptsExactLocalDockerDatabaseConfirmation() {
        MockEnvironment env = environment("dev", "jdbc:postgresql://localhost:5433/tech_kernel");
        assertThatCode(() -> LocalSuperAdminPasswordRecoveryCommand.requireLocalTarget(env,
                "localhost:5433/tech_kernel")).doesNotThrowAnyException();

        MockEnvironment loopbackIp = environment("dev", "jdbc:postgresql://127.0.0.1:5433/tech_kernel");
        assertThatCode(() -> LocalSuperAdminPasswordRecoveryCommand.requireLocalTarget(loopbackIp,
                "127.0.0.1:5433/tech_kernel")).doesNotThrowAnyException();

        for (String confirmation : new String[]{null, "localhost:5433/other", "localhost:5432/tech_kernel",
                "aws-0-ap-south-1.pooler.supabase.com:5432/postgres"}) {
            assertThatThrownBy(() -> LocalSuperAdminPasswordRecoveryCommand.requireLocalTarget(env, confirmation))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void refusesMissingOrUnexpectedProfileAndNonLocalDatabaseUrls() {
        assertThatThrownBy(() -> LocalSuperAdminPasswordRecoveryCommand.requireLocalTarget(
                environment("prod", "jdbc:postgresql://localhost:5433/tech_kernel"),
                "localhost:5433/tech_kernel")).isInstanceOf(IllegalStateException.class);
        for (String url : new String[]{"", "jdbc:postgresql://localhost:6543/tech_kernel",
                "jdbc:postgresql://db.example.com:5433/tech_kernel",
                "jdbc:postgresql://user:secret@localhost:5433/tech_kernel",
                "jdbc:postgresql://localhost:5433/postgres",
                "jdbc:postgresql://host.docker.internal:5433/tech_kernel"}) {
            assertThatThrownBy(() -> LocalSuperAdminPasswordRecoveryCommand.requireLocalTarget(
                    environment("dev", url), "localhost:5433/tech_kernel"))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    private MockEnvironment environment(String profile, String url) {
        MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", url);
        env.setActiveProfiles(profile);
        return env;
    }
}

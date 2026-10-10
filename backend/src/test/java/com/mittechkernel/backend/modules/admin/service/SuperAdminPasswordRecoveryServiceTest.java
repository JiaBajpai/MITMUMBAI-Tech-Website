package com.mittechkernel.backend.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuperAdminPasswordRecoveryServiceTest {
    @Test
    void refusesWrongEmailInvalidPasswordMissingInactiveOrNonAdminAccount() {
        var database = new FakeDatabase(null, List.of());
        var service = service(database, new CapturingAudit());
        assertThatThrownBy(() -> service.recover("other@example.com", "valid-long-password".toCharArray()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recover("MITTechKernel@mitmumbai.com", "short".toCharArray()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recover("MITTechKernel@mitmumbai.com", "valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        database.account = new SuperAdminPasswordRecoveryService.Account(17, false);
        assertThatThrownBy(() -> service.recover("MITTechKernel@mitmumbai.com", "valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        database.account = new SuperAdminPasswordRecoveryService.Account(17, true);
        database.roles = List.of("STUDENT");
        assertThatThrownBy(() -> service.recover("MITTechKernel@mitmumbai.com", "valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(database.passwordHash).isNull();
    }

    @Test
    void hashesPasswordInvalidatesSessionsAndSetupTokensAndAuditsWithoutCredentials() {
        var database = new FakeDatabase(new SuperAdminPasswordRecoveryService.Account(17, true), List.of("SUPER_ADMIN"));
        var audit = new CapturingAudit();
        var service = service(database, audit);
        char[] password = "a-long-unique-password".toCharArray();

        service.recover("MITTechKernel@mitmumbai.com", password);

        assertThat(database.passwordHash).isNotEqualTo(new String(password));
        assertThat(new BCryptPasswordEncoder().matches(new String(password), database.passwordHash)).isTrue();
        assertThat(database.statements).contains("DELETE FROM refresh_tokens WHERE user_id = ?", "DELETE FROM password_setup_tokens WHERE user_id = ?");
        assertThat(database.statements.stream().anyMatch(sql -> sql.startsWith("UPDATE users SET password_hash") && sql.contains("password_setup_required = FALSE") && sql.contains("auth_version = auth_version + 1"))).isTrue();
        assertThat(audit.action).isEqualTo("SUPER_ADMIN_PASSWORD_RECOVERY");
        assertThat(audit.targetId).isEqualTo(17L);
        assertThat(audit.metadata.get("sessionsRevoked")).isEqualTo(Boolean.TRUE);
        assertThat(audit.metadata).doesNotContainKeys("password", "hash", "token");
    }

    private SuperAdminPasswordRecoveryService service(FakeDatabase database, AuditLogWriter audit) {
        return new SuperAdminPasswordRecoveryService(database, new BCryptPasswordEncoder(), audit);
    }

    private static final class FakeDatabase extends JdbcTemplate {
        private SuperAdminPasswordRecoveryService.Account account;
        private List<String> roles;
        private final List<String> statements;
        private String passwordHash;

        private FakeDatabase(SuperAdminPasswordRecoveryService.Account account, List<String> roles) {
            this.account = account;
            this.roles = roles;
            this.statements = new java.util.ArrayList<>();
        }

        @SuppressWarnings("unchecked")
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            if (sql.startsWith("SELECT id, active FROM users"))
                return account == null ? List.of() : (List<T>) List.of(account);
            throw new AssertionError("Unexpected query");
        }

        @SuppressWarnings("unchecked")
        @Override public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            return (List<T>) roles;
        }

        @Override public int update(String sql, Object... args) {
            statements.add(sql);
            if (sql.startsWith("UPDATE users SET password_hash")) passwordHash = (String) args[0];
            return 1;
        }
    }

    private static final class CapturingAudit extends AuditLogWriter {
        private String action;
        private Long targetId;
        private Map<String, ?> metadata;
        private CapturingAudit() { super(null, null); }
        @Override public void record(Long actorId, String action, Long targetId, Map<String, ?> metadata) {
            this.action = action;
            this.targetId = targetId;
            this.metadata = metadata;
        }
    }
}

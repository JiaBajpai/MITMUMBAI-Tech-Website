package com.mittechkernel.backend.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalSuperAdminPasswordRecoveryServiceTest {

    @Test
    void refusesInvalidPasswordMissingAccountInactiveAccountOrMultipleAdmins() {
        var database = new FakeDatabase(List.of());
        var service = service(database, new CapturingAudit());
        assertThatThrownBy(() -> service.recover("short".toCharArray()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recover("valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        database.accounts = List.of(new LocalSuperAdminPasswordRecoveryService.Account(17, false));
        assertThatThrownBy(() -> service.recover("valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        database.accounts = List.of(new LocalSuperAdminPasswordRecoveryService.Account(17, true),
                new LocalSuperAdminPasswordRecoveryService.Account(19, true));
        assertThatThrownBy(() -> service.recover("valid-long-password".toCharArray()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(database.passwordHash).isNull();
        assertThat(database.statements).isEmpty();
    }

    @Test
    void hashesPasswordInvalidatesSessionsAndSetupTokensAndAuditsWithoutCredentials() {
        var database = new FakeDatabase(List.of(new LocalSuperAdminPasswordRecoveryService.Account(17, true)));
        var audit = new CapturingAudit();
        var service = service(database, audit);
        char[] password = "a-long-unique-password".toCharArray();

        service.recover(password);

        assertThat(database.passwordHash).isNotEqualTo(new String(password));
        assertThat(new BCryptPasswordEncoder().matches(new String(password), database.passwordHash)).isTrue();
        assertThat(database.statements).contains("DELETE FROM refresh_tokens WHERE user_id = ?",
                "DELETE FROM password_setup_tokens WHERE user_id = ?");
        assertThat(database.statements.stream().anyMatch(sql -> sql.startsWith("UPDATE users SET password_hash")
                && sql.contains("password_setup_required = FALSE")
                && sql.contains("auth_version = auth_version + 1"))).isTrue();
        assertThat(audit.action).isEqualTo(LocalSuperAdminPasswordRecoveryService.AUDIT_ACTION);
        assertThat(audit.targetId).isEqualTo(17L);
        assertThat(audit.metadata.get("sessionsRevoked")).isEqualTo(Boolean.TRUE);
        assertThat(audit.metadata).doesNotContainKeys("password", "hash", "token");
        // The plaintext password is consumed by BCrypt and never written anywhere.
        assertThat(database.statements.stream().noneMatch(sql -> sql.contains(new String(password)))).isTrue();
    }

    private LocalSuperAdminPasswordRecoveryService service(FakeDatabase database, AuditLogWriter audit) {
        return new LocalSuperAdminPasswordRecoveryService(database, new BCryptPasswordEncoder(), audit);
    }

    private static final class FakeDatabase extends JdbcTemplate {
        private List<LocalSuperAdminPasswordRecoveryService.Account> accounts;
        private final List<String> statements;
        private String passwordHash;

        private FakeDatabase(List<LocalSuperAdminPasswordRecoveryService.Account> accounts) {
            this.accounts = accounts;
            this.statements = new java.util.ArrayList<>();
        }

        @SuppressWarnings("unchecked")
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            if (sql.startsWith("SELECT u.id, u.active FROM users") && args.length == 1 && "SUPER_ADMIN".equals(args[0]))
                return (List<T>) accounts;
            throw new AssertionError("Unexpected query");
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

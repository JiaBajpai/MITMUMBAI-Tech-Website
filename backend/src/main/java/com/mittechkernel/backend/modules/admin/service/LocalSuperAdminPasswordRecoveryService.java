package com.mittechkernel.backend.modules.admin.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.CharBuffer;
import java.util.List;
import java.util.Map;

/**
 * Local-development counterpart of {@link SuperAdminPasswordRecoveryService}.
 * It applies the identical password-change semantics (BCrypt hash, immediate
 * login, session invalidation, setup-token cleanup, credential-free audit) to
 * the single existing SUPER_ADMIN account, but — unlike the production flow —
 * it resolves the account by its existing SUPER_ADMIN role instead of the
 * configured bootstrap email, because local databases carry demo-seeded roles
 * and may legitimately have no {@code INITIAL_ADMIN_EMAIL} account.
 *
 * It is only reachable through {@code LocalSuperAdminPasswordRecoveryCommand},
 * which refuses to run unless the configured datasource is the explicit local
 * docker development database. The production command and its safeguards are
 * untouched by this flow.
 */
@Service
public class LocalSuperAdminPasswordRecoveryService {

    static final String AUDIT_ACTION = "SUPER_ADMIN_PASSWORD_RECOVERY";

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogWriter audit;

    public LocalSuperAdminPasswordRecoveryService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, AuditLogWriter audit) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Transactional
    public void recover(char[] password) {
        InitialSuperAdminBootstrapService.validatePassword(password);
        List<Account> accounts = jdbc.query("""
                        SELECT u.id, u.active FROM users u
                        JOIN user_roles r ON r.user_id = u.id
                        WHERE r.role = ?
                        FOR UPDATE OF u
                        """,
                (rs, row) -> new Account(rs.getLong("id"), rs.getBoolean("active")),
                "SUPER_ADMIN");
        if (accounts.size() != 1) throw new IllegalStateException("The existing Super Admin account was not found uniquely.");
        Account account = accounts.getFirst();
        if (!account.active()) throw new IllegalStateException("The existing Super Admin account is inactive.");
        // Only the credential state changes: id, email, name, program, active
        // status and role assignments are preserved.
        String hash = passwordEncoder.encode(CharBuffer.wrap(password));
        int updated = jdbc.update("UPDATE users SET password_hash = ?, password_setup_required = FALSE, auth_version = auth_version + 1, updated_at = now() WHERE id = ? AND active = TRUE",
                hash, account.id());
        if (updated != 1) throw new IllegalStateException("The existing Super Admin account could not be updated.");
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", account.id());
        jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", account.id());
        audit.record(null, AUDIT_ACTION, account.id(),
                Map.of("source", "local-dev-explicit-operator-command", "sessionsRevoked", true));
    }

    record Account(long id, boolean active) {}
}

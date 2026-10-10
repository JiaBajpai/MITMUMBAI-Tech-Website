package com.mittechkernel.backend.modules.admin.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.CharBuffer;
import java.util.List;
import java.util.Map;

@Service
public class SuperAdminPasswordRecoveryService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogWriter audit;

    public SuperAdminPasswordRecoveryService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, AuditLogWriter audit) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Transactional
    public void recover(String email, char[] password) {
        if (!InitialSuperAdminBootstrapService.INITIAL_ADMIN_EMAIL.equals(email))
            throw new IllegalArgumentException("Recovery is restricted to the configured Super Admin email.");
        InitialSuperAdminBootstrapService.validatePassword(password);
        List<Account> accounts = jdbc.query("SELECT id, active FROM users WHERE email = ? FOR UPDATE",
                (rs, row) -> new Account(rs.getLong("id"), rs.getBoolean("active")), email);
        if (accounts.size() != 1) throw new IllegalStateException("The existing Super Admin account was not found uniquely.");
        Account account = accounts.getFirst();
        if (!account.active()) throw new IllegalStateException("The existing Super Admin account is inactive.");
        List<String> roles = jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ? FOR UPDATE", String.class, account.id());
        if (!roles.contains("SUPER_ADMIN")) throw new IllegalStateException("The existing account does not already have SUPER_ADMIN.");

        String hash = passwordEncoder.encode(CharBuffer.wrap(password));
        int updated = jdbc.update("UPDATE users SET password_hash = ?, password_setup_required = FALSE, auth_version = auth_version + 1, updated_at = now() WHERE id = ? AND active = TRUE",
                hash, account.id());
        if (updated != 1) throw new IllegalStateException("The existing Super Admin account could not be updated.");
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", account.id());
        jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", account.id());
        audit.record(null, "SUPER_ADMIN_PASSWORD_RECOVERY", account.id(), Map.of("source", "explicit-operator-command", "sessionsRevoked", true));
    }

    record Account(long id, boolean active) {}
}

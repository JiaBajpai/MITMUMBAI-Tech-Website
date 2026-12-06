package com.mittechkernel.backend.modules.admin.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Deletes accounts by anonymizing and disabling the users row instead of
 * removing it. Project, task, attendance, GitHub and audit history reference
 * users through RESTRICT foreign keys, so a hard delete would either destroy
 * institutional records or fail. The system id is retained for those records;
 * personal identity fields, credentials and live sessions are removed.
 */
@Service
public class AccountDeletionService {

    private static final String DELETED_EMAIL_DOMAIN = "@deleted.kernel.invalid";

    private final JdbcTemplate jdbc;
    private final CurrentUserService currentUserService;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogWriter audit;
    private final GitHubConnectionService gitHubConnectionService;

    public AccountDeletionService(JdbcTemplate jdbc,
                                  CurrentUserService currentUserService,
                                  PasswordEncoder passwordEncoder,
                                  AuditLogWriter audit,
                                  GitHubConnectionService gitHubConnectionService) {
        this.jdbc = jdbc;
        this.currentUserService = currentUserService;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.gitHubConnectionService = gitHubConnectionService;
    }

    /**
     * Permanently disables an account. Repeated calls for an already-deleted
     * account are idempotent and produce no additional audit event.
     */
    @Transactional
    public void delete(long userId) {
        CurrentUser actor = currentUserService.getCurrentUser();
        if (!actor.roles().contains("SUPER_ADMIN")) {
            throw new ForbiddenException("Only Super Admins may delete accounts");
        }
        if (actor.id() != null && actor.id() == userId) {
            throw new BadRequestException("You cannot delete the account you are signed in with");
        }

        AccountRow initial = findUser(userId, false);
        if (initial == null) {
            throw new ResourceNotFoundException("User", userId);
        }
        if (initial.deletedAt() != null) {
            return;
        }

        // Serialize with every operation that can remove an active Super Admin,
        // including deactivation, role changes and other account deletions.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class,
                AccountAdministrationService.ACTIVE_SUPER_ADMIN_LOCK_KEY);

        AccountRow target = findUser(userId, true);
        if (target == null) {
            throw new ResourceNotFoundException("User", userId);
        }
        if (target.deletedAt() != null) {
            return;
        }

        List<String> roles = jdbc.queryForList(
                "SELECT role FROM user_roles WHERE user_id = ? ORDER BY role", String.class, userId);
        boolean activeSuperAdmin = target.active() && roles.contains("SUPER_ADMIN");
        if (activeSuperAdmin) {
            Integer activeSuperAdmins = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM users u
                    JOIN user_roles r ON r.user_id = u.id
                    WHERE u.active = TRUE AND u.deleted_at IS NULL AND r.role = 'SUPER_ADMIN'
                    """, Integer.class);
            if (activeSuperAdmins == null || activeSuperAdmins <= 1) {
                throw new BadRequestException("The last active Super Admin cannot be deleted");
            }
        }

        boolean githubConnected = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM github_identities WHERE user_id = ?)", Boolean.class, userId));
        Integer refreshTokens = jdbc.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, userId);
        Integer passwordTokens = jdbc.queryForObject(
                "SELECT COUNT(*) FROM password_setup_tokens WHERE user_id = ?", Integer.class, userId);
        boolean hadProfile = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM user_profiles WHERE user_id = ?)", Boolean.class, userId));
        Integer notifications = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE user_id = ?", Integer.class, userId);

        // A valid but unknowable BCrypt hash replaces the old password; the
        // plaintext secret is discarded immediately.
        String unusablePassword = passwordEncoder.encode(
                HexFormat.of().formatHex(KeyGenerators.secureRandom(32).generateKey()));

        jdbc.update("""
                UPDATE users
                SET email = ?, name = ?, password_hash = ?, active = FALSE,
                    password_setup_required = FALSE, auth_version = auth_version + 1,
                    deleted_at = now(), deleted_by = ?, updated_at = now()
                WHERE id = ?
                """, anonymizedEmail(userId), "Deleted account #" + userId, unusablePassword, actor.id(), userId);

        // Remove identity-bearing data and every source of future authority or
        // sign-in. Historical rows in other tables deliberately remain linked
        // to the retained system id.
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM domain_leads WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM domain_members WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM notifications WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM user_profiles WHERE user_id = ?", userId);
        gitHubConnectionService.disconnectUser(userId);

        audit.record(actor.id(), "USER_ACCOUNT_DELETED", userId, Map.of(
                "roles", roles,
                "wasActive", target.active(),
                "githubDisconnected", githubConnected,
                "refreshTokensRevoked", refreshTokens == null ? 0 : refreshTokens,
                "passwordSetupTokensRevoked", passwordTokens == null ? 0 : passwordTokens,
                "profileRemoved", hadProfile,
                "notificationsRemoved", notifications == null ? 0 : notifications));
    }

    private String anonymizedEmail(long userId) {
        return "deleted+" + userId + DELETED_EMAIL_DOMAIN;
    }

    private AccountRow findUser(long userId, boolean forUpdate) {
        String sql = "SELECT id, active, deleted_at FROM users WHERE id = ?" + (forUpdate ? " FOR UPDATE" : "");
        List<AccountRow> rows = jdbc.query(sql,
                (rs, row) -> new AccountRow(rs.getLong("id"), rs.getBoolean("active"),
                        rs.getTimestamp("deleted_at") == null ? null : rs.getTimestamp("deleted_at").toInstant()),
                userId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private record AccountRow(long id, boolean active, Instant deletedAt) {
    }
}

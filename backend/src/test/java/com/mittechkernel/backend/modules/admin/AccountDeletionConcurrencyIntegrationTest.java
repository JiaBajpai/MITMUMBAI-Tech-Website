package com.mittechkernel.backend.modules.admin;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.modules.admin.service.AccountDeletionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the database-level guarantee behind the last-Super-Admin rule.
 *
 * <p>Two administrators concurrently delete each other. The shared advisory
 * lock plus {@code SELECT ... FOR UPDATE} must let exactly one deletion
 * commit; the second request then observes that only the final active Super
 * Admin remains and is rejected. This test is deliberately non-transactional
 * so the two service calls run in genuinely separate transactions.</p>
 */
@SpringBootTest
class AccountDeletionConcurrencyIntegrationTest {

    private static final String DISABLED_PASSWORD_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOa1u9nJ5o5rJ7oQ1c5m9nO8pQ0z1xY2K";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccountDeletionService deletionService;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    void concurrentDeletionsCannotRemoveEveryActiveSuperAdmin() throws Exception {
        long nonce = System.nanoTime();
        long adminA = createSuperAdmin("concurrency.a." + nonce + "@kernel.test", "Concurrency A " + nonce);
        long adminB = createSuperAdmin("concurrency.b." + nonce + "@kernel.test", "Concurrency B " + nonce);
        List<Long> originallyActive = jdbc.queryForList("""
                SELECT u.id FROM users u
                JOIN user_roles r ON r.user_id = u.id
                WHERE u.active = TRUE AND u.deleted_at IS NULL AND r.role = 'SUPER_ADMIN'
                """, Long.class);
        List<Long> temporarilyDeactivated = new ArrayList<>();

        try {
            for (Long id : originallyActive) {
                if (id != adminA && id != adminB) {
                    jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", id);
                    temporarilyDeactivated.add(id);
                }
            }
            assertThat(activeSuperAdminCount()).isEqualTo(2);

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Future<Throwable> deleteB = pool.submit(attempt(adminA, "concurrency.a." + nonce + "@kernel.test", adminB, ready, start));
                Future<Throwable> deleteA = pool.submit(attempt(adminB, "concurrency.b." + nonce + "@kernel.test", adminA, ready, start));
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                Throwable first = deleteB.get(30, TimeUnit.SECONDS);
                Throwable second = deleteA.get(30, TimeUnit.SECONDS);
                long successes = (first == null ? 1 : 0) + (second == null ? 1 : 0);
                Throwable rejected = first != null ? first : second;

                assertThat(successes).as("exactly one concurrent deletion may commit").isEqualTo(1);
                assertThat(rejected).isInstanceOf(BadRequestException.class)
                        .hasMessageContaining("last active Super Admin");
                assertThat(activeSuperAdminCount()).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }

            // The surviving administrator is still active and still usable; the
            // deleted one is tombstoned and can never sign in again.
            assertThat(activeSuperAdminCount()).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE id IN (?, ?) AND deleted_at IS NOT NULL", Integer.class,
                    adminA, adminB)).isEqualTo(1);
        } finally {
            tombstone(adminA, adminB);
            for (Long id : temporarilyDeactivated) {
                jdbc.update("UPDATE users SET active = TRUE WHERE id = ?", id);
            }
        }
    }

    private Callable<Throwable> attempt(long actorId, String actorEmail, long targetId,
                                        CountDownLatch ready, CountDownLatch start) {
        return () -> {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    new CurrentUser(actorId, actorEmail, Set.of("SUPER_ADMIN")), null,
                    List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
            ready.countDown();
            try {
                start.await(10, TimeUnit.SECONDS);
                deletionService.delete(targetId);
                return null;
            } catch (Throwable failure) {
                return failure;
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private long createSuperAdmin(String email, String name) {
        long id = jdbc.queryForObject("""
                INSERT INTO users (email, name, password_hash, program, active)
                VALUES (?, ?, ?, 'TECHNICAL', TRUE)
                RETURNING id
                """, Long.class, email, name, passwordEncoder.encode("Concurrency#2026"));
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'SUPER_ADMIN')", id);
        return id;
    }

    private int activeSuperAdminCount() {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM users u
                JOIN user_roles r ON r.user_id = u.id
                WHERE u.active = TRUE AND u.deleted_at IS NULL AND r.role = 'SUPER_ADMIN'
                """, Integer.class);
        return count == null ? 0 : count;
    }

    /**
     * Audit rows are append-only and reference users with ON DELETE SET NULL,
     * so the fixture rows are tombstoned instead of hard-deleted.
     */
    private void tombstone(long... userIds) {
        for (long userId : userIds) {
            jdbc.update("""
                    UPDATE users
                    SET email = ?, name = ?, password_hash = ?, active = FALSE,
                        password_setup_required = FALSE, auth_version = auth_version + 1,
                        deleted_at = COALESCE(deleted_at, now()), updated_at = now()
                    WHERE id = ?
                    """, "deleted+" + userId + "@deleted.kernel.invalid", "Deleted account #" + userId,
                    DISABLED_PASSWORD_HASH, userId);
            jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM domain_leads WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM domain_members WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM notifications WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM user_profiles WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM github_credentials WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM github_identities WHERE user_id = ?", userId);
        }
    }
}

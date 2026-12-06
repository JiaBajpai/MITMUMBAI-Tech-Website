package com.mittechkernel.backend.modules.admin;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.InvalidCredentialsException;
import com.mittechkernel.backend.common.exception.InvalidTokenException;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.modules.admin.dto.CreateAccountRequest;
import com.mittechkernel.backend.modules.admin.service.AccountDeletionService;
import com.mittechkernel.backend.modules.auth.dto.AuthSuccessResponse;
import com.mittechkernel.backend.modules.auth.service.AuthService;
import com.mittechkernel.backend.modules.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Transactional
class AccountDeletionApiIntegrationTest {

    private static final String TARGET_PASSWORD = "DeleteMe#2026";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuthService authService;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private AccountDeletionService deletionService;

    private MockMvc mockMvc;
    private Long adminId;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'superadmin@kernel.ac.in'", Long.class);
    }

    @Test
    void superAdminDeletionAnonymizesTheAccountAndRevokesAccessButPreservesHistory() throws Exception {
        long targetId = createStudent("delete.target@kernel.ac.in", "Delete Target");
        String targetEmail = "delete.target@kernel.ac.in";

        Fixture fixture = addHistoricalRecords(targetId, targetEmail);
        AuthSuccessResponse session = authService.login(targetEmail, TARGET_PASSWORD);
        int authVersionBefore = jdbc.queryForObject("SELECT auth_version FROM users WHERE id = ?", Integer.class, targetId);

        mockMvc.perform(delete("/api/v1/admin/users/{id}", targetId)
                        .header("Authorization", "Bearer " + token("superadmin@kernel.ac.in")))
                .andExpect(status().isNoContent());

        Map<String, Object> user = jdbc.queryForMap(
                "SELECT email, name, active, password_hash, auth_version, deleted_at, deleted_by FROM users WHERE id = ?",
                targetId);
        assertThat(user.get("email")).isEqualTo("deleted+" + targetId + "@deleted.kernel.invalid");
        assertThat(user.get("name")).isEqualTo("Deleted account #" + targetId);
        assertThat(user.get("active")).isEqualTo(false);
        assertThat(user.get("deleted_at")).isNotNull();
        assertThat(((Number) user.get("deleted_by")).longValue()).isEqualTo(adminId);
        assertThat(((Number) user.get("auth_version")).intValue()).isEqualTo(authVersionBefore + 1);
        assertThat(passwordEncoder.matches(TARGET_PASSWORD, (String) user.get("password_hash"))).isFalse();

        assertThat(count("SELECT COUNT(*) FROM user_roles WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM domain_leads WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM domain_members WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM password_setup_tokens WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM user_profiles WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM github_identities WHERE user_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM github_credentials WHERE user_id = ?", targetId)).isZero();

        // Institutional history keeps the retained system id.
        assertThat(jdbc.queryForObject("SELECT created_by FROM projects WHERE id = ?", Long.class, fixture.projectId()))
                .isEqualTo(targetId);
        assertThat(count("SELECT COUNT(*) FROM project_members WHERE project_id = ? AND user_id = ?",
                fixture.projectId(), targetId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM project_team_members WHERE project_id = ? AND user_id = ?",
                fixture.projectId(), targetId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT assignee_id FROM tasks WHERE id = ?", Long.class, fixture.taskId()))
                .isEqualTo(targetId);
        assertThat(count("SELECT COUNT(*) FROM attendance WHERE id = ? AND user_id = ?",
                fixture.attendanceId(), targetId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM xp_events WHERE user_id = ?", targetId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'HISTORICAL_EVENT' AND resource_id = ?",
                targetId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'USER_ACCOUNT_DELETED' AND resource = 'USER' AND resource_id = ?",
                targetId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT actor_id FROM audit_logs WHERE action = 'USER_ACCOUNT_DELETED' AND resource_id = ?",
                Long.class, targetId)).isEqualTo(adminId);

        // The old Kernel ID, password, access token and refresh token are all dead.
        entityManager.clear();
        assertThatThrownBy(() -> authService.login(targetEmail, TARGET_PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThatThrownBy(() -> authService.refresh(session.refreshToken()))
                .isInstanceOf(InvalidTokenException.class);
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isUnauthorized());

        String listing = mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token("superadmin@kernel.ac.in")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(listing).doesNotContain("Delete Target");
        assertThat(objectMapper.readTree(listing).path("data").toString()).doesNotContain("\"id\":" + targetId);
    }

    @Test
    void everyNonSuperAdminRoleIsRejectedWithForbidden() throws Exception {
        long targetId = createStudent("delete.forbidden@kernel.ac.in", "Protected Target");

        for (String email : List.of("core@kernel.ac.in", "lead.backend@kernel.ac.in", "student@kernel.ac.in")) {
            mockMvc.perform(delete("/api/v1/admin/users/{id}", targetId)
                            .header("Authorization", "Bearer " + token(email)))
                    .andExpect(status().isForbidden());
        }

        assertThat(jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, targetId)).isTrue();
        assertThat(count("SELECT COUNT(*) FROM users WHERE id = ? AND deleted_at IS NOT NULL", targetId)).isZero();
    }

    @Test
    void superAdminCannotDeleteTheAccountTheyAreSignedInWith() throws Exception {
        mockMvc.perform(delete("/api/v1/admin/users/{id}", adminId)
                        .header("Authorization", "Bearer " + token("superadmin@kernel.ac.in")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("You cannot delete the account you are signed in with"));

        assertThat(jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, adminId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM users WHERE id = ?", Object.class, adminId)).isNull();
    }

    @Test
    void theLastActiveSuperAdminCannotBeDeletedEvenByAServiceCaller() throws Exception {
        long otherSuperAdmin = createAccount("delete.last.super@kernel.ac.in", "Last Super Admin", Set.of("SUPER_ADMIN"));
        // The acting principal still carries SUPER_ADMIN, but the database now
        // contains only one active Super Admin: the deletion target.
        jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", adminId);
        try {
            setPrincipal(adminId, "superadmin@kernel.ac.in");
            assertThatThrownBy(() -> deletionService.delete(otherSuperAdmin))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("last active Super Admin");
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, otherSuperAdmin)).isTrue();
    }

    @Test
    void repeatedDeletionIsIdempotentAndAuditedOnlyOnce() throws Exception {
        long targetId = createStudent("delete.repeat@kernel.ac.in", "Repeat Target");
        String adminToken = token("superadmin@kernel.ac.in");

        mockMvc.perform(delete("/api/v1/admin/users/{id}", targetId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/admin/users/{id}", targetId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'USER_ACCOUNT_DELETED' AND resource_id = ?",
                targetId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, targetId))
                .isEqualTo("deleted+" + targetId + "@deleted.kernel.invalid");
    }

    @Test
    void listingMarksTheActingSuperAdminAsDeletionProtected() throws Exception {
        String listing = mockMvc.perform(get("/api/v1/admin/users?q=superadmin")
                        .header("Authorization", "Bearer " + token("superadmin@kernel.ac.in")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var data = objectMapper.readTree(listing).path("data");
        boolean found = false;
        for (var account : data) {
            if (account.path("id").asLong() == adminId) {
                found = true;
                assertThat(account.path("deletionProtected").asBoolean()).isTrue();
                assertThat(account.path("deletionProtectedReason").asText())
                        .isEqualTo("You cannot delete the account you are signed in with.");
            }
        }
        assertThat(found).isTrue();
    }

    private long createStudent(String email, String name) throws Exception {
        return createAccount(email, name, Set.of("STUDENT"));
    }

    private long createAccount(String email, String name, Set<String> roles) throws Exception {
        var request = new CreateAccountRequest(email, name, "TECHNICAL", roles, Set.of(), TARGET_PASSWORD);
        String response = mockMvc.perform(post("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + token("superadmin@kernel.ac.in"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("id").asLong();
    }

    private Fixture addHistoricalRecords(long userId, String email) {
        long domainId = jdbc.queryForObject("SELECT id FROM domains ORDER BY id LIMIT 1", Long.class);
        long projectId = jdbc.queryForObject("""
                INSERT INTO projects (name, domain_id, problem, solution, created_by)
                VALUES (?, ?, 'Deletion history problem', 'Deletion history solution', ?)
                RETURNING id
                """, Long.class, "Deletion History " + System.nanoTime(), domainId, userId);
        jdbc.update("INSERT INTO project_members (project_id, user_id, role, status) VALUES (?, ?, 'OWNER', 'ACTIVE')",
                projectId, userId);
        jdbc.update("""
                INSERT INTO project_team_members (project_id, user_id, full_name, kernel_id, role)
                VALUES (?, ?, 'Delete Target', ?, 'MEMBER')
                """, projectId, userId, email);

        long sessionId = jdbc.queryForObject("""
                INSERT INTO sessions (domain_id, topic, type, date, time)
                VALUES (?, 'Deletion history session', 'WORKSHOP', CURRENT_DATE, CURRENT_TIME)
                RETURNING id
                """, Long.class, domainId);
        long taskId = jdbc.queryForObject("""
                INSERT INTO tasks (session_id, title, assignee_id, status)
                VALUES (?, ?, ?, 'OPEN')
                RETURNING id
                """, Long.class, sessionId, "Deletion history task " + System.nanoTime(), userId);
        long attendanceId = jdbc.queryForObject("""
                INSERT INTO attendance (session_id, user_id, status, marked_by)
                VALUES (?, ?, 'PRESENT', ?)
                RETURNING id
                """, Long.class, sessionId, userId, adminId);
        jdbc.update("""
                INSERT INTO xp_events (user_id, amount, source, ref_type, ref_id)
                VALUES (?, 10, 'SESSION', 'ATTENDANCE', ?)
                """, userId, attendanceId);

        long githubId = System.nanoTime();
        jdbc.update("""
                INSERT INTO github_identities (user_id, github_user_id, github_login)
                VALUES (?, ?, ?)
                """, userId, githubId, "delete-target-" + githubId);
        jdbc.update("""
                INSERT INTO github_credentials (user_id, access_token_ciphertext, encryption_key_version)
                VALUES (?, ?, 'test-v1')
                """, userId, new byte[]{1, 2, 3, 4});
        jdbc.update("INSERT INTO user_profiles (user_id, bio, avatar_url) VALUES (?, 'bio', 'https://avatar.test')", userId);
        jdbc.update("INSERT INTO notifications (user_id, kind, title) VALUES (?, 'SYSTEM_ANNOUNCEMENT', 'Hello')", userId);
        jdbc.update("""
                INSERT INTO password_setup_tokens (user_id, token_hash, purpose, expires_at)
                VALUES (?, ?, 'RESET', now() + interval '1 hour')
                """, userId, "hash-" + System.nanoTime());
        jdbc.update("INSERT INTO audit_logs (actor_id, action, resource, resource_id) VALUES (?, 'HISTORICAL_EVENT', 'USER', ?)",
                adminId, userId);
        return new Fixture(projectId, taskId, attendanceId);
    }

    private void setPrincipal(long userId, String email) {
        var authentication = new UsernamePasswordAuthenticationToken(
                new CurrentUser(userId, email, Set.of("SUPER_ADMIN")), null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private String token(String email) {
        try {
            return authService.login(email, "Kernel@123").accessToken();
        } catch (InvalidCredentialsException driftedSeedPassword) {
            Map<String, Object> account = jdbc.queryForMap(
                    "SELECT id, auth_version FROM users WHERE lower(email) = lower(?) AND active = TRUE", email);
            long userId = ((Number) account.get("id")).longValue();
            int authVersion = ((Number) account.get("auth_version")).intValue();
            return jwtService.generateAccessToken(userId, email, Set.of(), authVersion);
        }
    }

    private record Fixture(long projectId, long taskId, long attendanceId) {
    }
}

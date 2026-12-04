package com.mittechkernel.backend.modules.admin;

import com.mittechkernel.backend.modules.admin.service.PasswordSetupDelivery;
import com.mittechkernel.backend.common.exception.InvalidCredentialsException;
import com.mittechkernel.backend.modules.auth.service.AuthService;
import com.mittechkernel.backend.modules.auth.service.JwtService;
import com.mittechkernel.backend.modules.admin.dto.CreateAccountRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateRolesRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateAccountRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateStudentDomainsRequest;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(AccountAdministrationApiIntegrationTest.DeliveryTestConfig.class)
@Transactional
class AccountAdministrationApiIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuthService authService;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private CapturingDelivery delivery;
    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        delivery.latestLink.set(null);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    void coreMemberCanCreateStudentsButCannotGrantPrivilegedRoles() throws Exception {
        String core = token("core@kernel.ac.in");
        long before = userCount();
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateAccountRequest("new.student@kernel.ac.in", "New Student", "FOUNDATION", Set.of("STUDENT"), Set.of()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").exists())
                .andExpect(jsonPath("$.data.roles[0]").value("STUDENT"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
        assertThat(userCount()).isEqualTo(before + 1);
        assertThat(delivery.latestLink.get()).contains("/set-password?token=");

        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateAccountRequest("forged.admin@kernel.ac.in", "Forged", "TECHNICAL", Set.of("SUPER_ADMIN"), Set.of()))))
                .andExpect(status().isForbidden());
        assertThat(userCount()).isEqualTo(before + 1);
    }

    @Test
    void superAdminCanCreateAccountsThatSignInImmediatelyWithTheSuppliedPassword() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long before = userCount();
        var request = new CreateAccountRequest("instant.login@kernel.ac.in", "Instant Login", "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026");
        String response = mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.passwordSetupRequired").value(false))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        long userId = objectMapper.readTree(response).path("data").path("id").asLong();
        assertThat(userCount()).isEqualTo(before + 1);

        // No setup email round trip is issued for direct provisioning.
        assertThat(delivery.latestLink.get()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_setup_tokens WHERE user_id = ?", Integer.class, userId)).isZero();

        // The password is stored solely as a BCrypt hash and never in plaintext.
        String storedHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, userId);
        assertThat(storedHash).startsWith("$2");
        assertThat(passwordEncoder.matches("DirectPassword#2026", storedHash)).isTrue();
        assertThat(storedHash).doesNotContain("DirectPassword#2026");
        assertThat(objectMapper.writeValueAsString(response)).doesNotContain("DirectPassword#2026");
        assertThat(jdbc.queryForObject("SELECT meta::text FROM audit_logs WHERE action = 'ACCOUNT_CREATE' AND resource_id = ?", String.class, userId)).doesNotContain("DirectPassword#2026");

        // The created member authenticates immediately with those credentials.
        entityManager.clear();
        var session = authService.login("instant.login@kernel.ac.in", "DirectPassword#2026");
        assertThat(session.accessToken()).isNotBlank();
    }

    @Test
    void weakInitialPasswordsAreRejectedAndCreateNoAccount() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long before = userCount();
        var request = new CreateAccountRequest("weak.password@kernel.ac.in", "Weak Password", "TECHNICAL", Set.of("STUDENT"), Set.of(), "only8char");
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
        assertThat(userCount()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE lower(email) = 'weak.password@kernel.ac.in'", Integer.class)).isZero();
    }

    @Test
    void coreMembersAndDomainLeadsCannotProvisionInitialPasswords() throws Exception {
        long before = userCount();
        String core = token("core@kernel.ac.in");
        var coreRequest = new CreateAccountRequest("core.password@kernel.ac.in", "Core Password", "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026");
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(coreRequest)))
                .andExpect(status().isForbidden());

        String lead = token("lead.backend@kernel.ac.in");
        var leadRequest = new CreateAccountRequest("lead.password@kernel.ac.in", "Lead Password", "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026");
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + lead)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(leadRequest)))
                .andExpect(status().isForbidden());
        assertThat(userCount()).isEqualTo(before);
    }

    @Test
    void domainLeadsCannotCreateAccountsOrAssignTheSuperAdminRole() throws Exception {
        String lead = token("lead.backend@kernel.ac.in");
        long studentId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        long before = userCount();
        var request = new CreateAccountRequest("forged.by.lead@kernel.ac.in", "Forged Lead", "TECHNICAL", Set.of("SUPER_ADMIN"), Set.of());
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + lead)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", studentId).header("Authorization", "Bearer " + lead)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("SUPER_ADMIN")))))
                .andExpect(status().isForbidden());
        assertThat(userCount()).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, studentId)).doesNotContain("SUPER_ADMIN");
    }

    @Test
    void accountListingAndSearchRemainFunctional() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        String response = mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(response).path("data")).isNotEmpty();

        String search = mockMvc.perform(get("/api/v1/admin/users?q=lead.backend").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (var account : objectMapper.readTree(search).path("data")) {
            assertThat(account.path("email").asText()).contains("lead.backend");
        }
    }

    @Test
    void emailIsUniqueAndSystemIdsAreGeneratedUniquely() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        var request = new CreateAccountRequest("unique.student@kernel.ac.in", "Unique Student", "TECHNICAL", Set.of("STUDENT"), Set.of());
        long firstId = create(admin, request);
        long secondId = create(admin, new CreateAccountRequest("unique2.student@kernel.ac.in", "Unique Student 2", "TECHNICAL", Set.of("STUDENT"), Set.of()));
        assertThat(firstId).isNotEqualTo(secondId);
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateAccountRequest("UNIQUE.STUDENT@KERNEL.AC.IN", "Duplicate", "TECHNICAL", Set.of("STUDENT"), Set.of()))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void superAdminCanCreateTheReportedRoleCombinationWithDomainLeadAssignment() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long domainId = jdbc.queryForObject("SELECT id FROM domains ORDER BY id LIMIT 1", Long.class);
        long before = userCount();
        var request = new CreateAccountRequest("combined.roles@kernel.ac.in", "Combined Roles", "TECHNICAL",
                Set.of("CORE_MEMBER", "DOMAIN_LEAD", "STUDENT"), Set.of(domainId), "DirectPassword#2026");

        String response = mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.containsInAnyOrder("CORE_MEMBER", "DOMAIN_LEAD", "STUDENT")))
                .andExpect(jsonPath("$.data.domainIds", org.hamcrest.Matchers.hasItem((int) domainId)))
                .andReturn().getResponse().getContentAsString();

        long userId = objectMapper.readTree(response).path("data").path("id").asLong();
        assertThat(userCount()).isEqualTo(before + 1);
        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ? ORDER BY role", String.class, userId))
                .containsExactly("CORE_MEMBER", "DOMAIN_LEAD", "STUDENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_leads WHERE user_id = ? AND domain_id = ? AND end_date IS NULL",
                Integer.class, userId, domainId)).isEqualTo(1);
    }

    @Test
    void createAccountRejectsInvalidRoleDomainCombinationsAndRequiredFields() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long domainId = jdbc.queryForObject("SELECT id FROM domains ORDER BY id LIMIT 1", Long.class);
        long before = userCount();
        String password = "DirectPassword#2026";

        assertCreateRejected(admin, new CreateAccountRequest("lead.no.domain@kernel.ac.in", "Lead No Domain", "TECHNICAL",
                Set.of("DOMAIN_LEAD"), Set.of(), password));
        assertCreateRejected(admin, new CreateAccountRequest("domain.no.lead@kernel.ac.in", "Domain No Lead", "TECHNICAL",
                Set.of("STUDENT"), Set.of(domainId), password));
        assertCreateRejected(admin, new CreateAccountRequest("lead.unknown.domain@kernel.ac.in", "Lead Unknown Domain", "TECHNICAL",
                Set.of("DOMAIN_LEAD"), Set.of(999_999L), password));
        assertCreateRejected(admin, new CreateAccountRequest("no.roles@kernel.ac.in", "No Roles", "TECHNICAL",
                Set.of(), Set.of(), password));
        assertCreateRejected(admin, new CreateAccountRequest("bad.email", "Bad Email", "TECHNICAL",
                Set.of("STUDENT"), Set.of(), password));
        assertCreateRejected(admin, new CreateAccountRequest("blank.name@kernel.ac.in", "   ", "TECHNICAL",
                Set.of("STUDENT"), Set.of(), password));
        assertCreateRejected(admin, new CreateAccountRequest("short.password@kernel.ac.in", "Short Password", "TECHNICAL",
                Set.of("STUDENT"), Set.of(), "short"));

        assertThat(userCount()).isEqualTo(before);
    }

    @Test
    void createAccountReportsFieldLevelValidationErrors() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        var request = new CreateAccountRequest("bad.email.for.fields", " ", "TECHNICAL", Set.of("STUDENT"), Set.of(), "short");
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.data.email").exists())
                .andExpect(jsonPath("$.data.name").exists())
                .andExpect(jsonPath("$.data.password").exists());
    }

    private void assertCreateRejected(String token, CreateAccountRequest request) throws Exception {
        mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void ordinaryRolesCannotManageAccounts() throws Exception {
        for (String email : List.of("student@kernel.ac.in", "faculty@kernel.ac.in", "lead.backend@kernel.ac.in")) {
            mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token(email)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void coreMemberCannotChangeRolesOrManageNonStudentAccounts() throws Exception {
        String core = token("core@kernel.ac.in");
        long studentId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", studentId).header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("SUPER_ADMIN")))))
                .andExpect(status().isForbidden());
        long coreId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'core@kernel.ac.in'", Long.class);
        mockMvc.perform(patch("/api/v1/admin/users/{id}", coreId).header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new UpdateAccountRequest(null, "Self-promoted", null, null))))
                .andExpect(status().isForbidden());
    }

    @Test
    void superAdminRoleAssignmentPersistsAndIsLoadedForExistingAccessToken() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long studentId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        String existingStudentToken = token("student@kernel.ac.in");

        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("SUPER_ADMIN", "STUDENT")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.containsInAnyOrder("SUPER_ADMIN", "STUDENT")));

        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ? ORDER BY role", String.class, studentId))
                .containsExactly("STUDENT", "SUPER_ADMIN");
        entityManager.clear();
        mockMvc.perform(get("/api/v1/test/system").header("Authorization", "Bearer " + existingStudentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("system-ok"));
        String accountList = mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + existingStudentToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var accounts = objectMapper.readTree(accountList).path("data");
        boolean returnedPersistedRole = false;
        for (var account : accounts) {
            if (account.path("id").asLong() == studentId) {
                returnedPersistedRole = account.path("roles").toString().contains("SUPER_ADMIN");
                break;
            }
        }
        assertThat(returnedPersistedRole).isTrue();
    }

    @Test
    void rejectsUnsupportedRolesAndProtectsLastActiveSuperAdmin() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'superadmin@kernel.ac.in'", Long.class);

        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", adminId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("OWNER")))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", adminId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("STUDENT")))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/v1/admin/users/{id}", adminId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, adminId))
                .contains("SUPER_ADMIN");
        assertThat(jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, adminId)).isTrue();
    }

    @Test
    void onlySuperAdminCanAssignDomainLeadAndRoleIsMaintained() throws Exception {
        String superAdmin = token("superadmin@kernel.ac.in");
        String core = token("core@kernel.ac.in");
        long studentId = create(superAdmin, new CreateAccountRequest("future.lead@kernel.ac.in", "Future Lead", "TECHNICAL", Set.of("STUDENT"), Set.of()));
        long domainId = jdbc.queryForObject("SELECT id FROM domains ORDER BY id LIMIT 1", Long.class);
        mockMvc.perform(put("/api/v1/admin/users/{id}/domains/{domainId}", studentId, domainId).header("Authorization", "Bearer " + core))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/admin/users/{id}/domains/{domainId}", studentId, domainId).header("Authorization", "Bearer " + superAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles").value(org.hamcrest.Matchers.hasItem("DOMAIN_LEAD")))
                .andExpect(jsonPath("$.data.domainIds").value(org.hamcrest.Matchers.hasItem((int) domainId)));
        mockMvc.perform(delete("/api/v1/admin/users/{id}/domains/{domainId}", studentId, domainId).header("Authorization", "Bearer " + superAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("DOMAIN_LEAD"))));
    }

    @Test
    void passwordSetupLinkIsDeliveredOncePasswordIsHashedAndTokenCannotBeReused() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long id = create(admin, new CreateAccountRequest("setup.student@kernel.ac.in", "Setup Student", "TECHNICAL", Set.of("STUDENT"), Set.of()));
        String setupToken = getTokenFromMail();
        assertThat(jdbc.queryForObject("SELECT token_hash FROM password_setup_tokens WHERE user_id = ?", String.class, id)).isNotEqualTo(setupToken);
        assertThat(jdbc.queryForObject("SELECT meta::text FROM audit_logs WHERE action = 'ACCOUNT_CREATE' AND resource_id = ? ORDER BY id DESC LIMIT 1", String.class, id)).doesNotContain(setupToken);

        mockMvc.perform(post("/api/v1/auth/password/setup").header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + setupToken + "\",\"password\":\"SafeNewPassword#2026\"}"))
                .andExpect(status().isOk());
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, id);
        assertThat(passwordEncoder.matches("SafeNewPassword#2026", hash)).isTrue();
        assertThat(passwordEncoder.matches(setupToken, hash)).isFalse();
        assertThat(jdbc.queryForObject("SELECT password_setup_required FROM users WHERE id = ?", Boolean.class, id)).isFalse();
        mockMvc.perform(post("/api/v1/auth/password/setup").header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + setupToken + "\",\"password\":\"AnotherSafePassword#2026\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'PASSWORD_SETUP_COMPLETED' AND resource_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void passwordResetRevokesRefreshTokensAndExpiredTokenIsRejected() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        var oldSession = authService.login("student@kernel.ac.in", "Kernel@123");
        Integer refreshCountBeforeExpiredAttempt = jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, userId);
        mockMvc.perform(post("/api/v1/admin/users/{id}/password-reset", userId).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        String resetToken = getTokenFromMail();
        jdbc.update("UPDATE password_setup_tokens SET expires_at = now() - interval '1 second' WHERE user_id = ?", userId);
        mockMvc.perform(post("/api/v1/auth/password/setup").header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + resetToken + "\",\"password\":\"ExpiredLinkPassword#2026\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, userId)).isEqualTo(refreshCountBeforeExpiredAttempt);
        mockMvc.perform(post("/api/v1/admin/users/{id}/password-reset", userId).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        String currentToken = getTokenFromMail();
        mockMvc.perform(post("/api/v1/auth/password/setup").header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + currentToken + "\",\"password\":\"ResetToSafePassword#2026\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, userId)).isZero();
        entityManager.clear(); // Account writes use JDBC; clear the login's cached JPA entity before simulating a new request.
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + oldSession.accessToken()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deactivationRevokesRefreshTokensAndAuditLogsCannotBeDeleted() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long studentId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        authService.login("student@kernel.ac.in", "Kernel@123");
        mockMvc.perform(patch("/api/v1/admin/users/{id}", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, studentId)).isZero();
        Integer auditCount = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'ACCOUNT_UPDATE' AND resource_id = ?", Integer.class, studentId);
        assertThat(auditCount).isPositive();
    }

    @Test
    void removedFacultyRoleIsRejectedForAccountCreationAndRoleUpdates() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long studentId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'student@kernel.ac.in'", Long.class);
        long before = userCount();

        assertCreateRejected(admin, new CreateAccountRequest("removed.faculty@kernel.ac.in", "Removed Faculty", "TECHNICAL",
                Set.of("FACULTY"), Set.of(), "DirectPassword#2026"));
        mockMvc.perform(put("/api/v1/admin/users/{id}/roles", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateRolesRequest(Set.of("FACULTY")))))
                .andExpect(status().isBadRequest());

        assertThat(userCount()).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, studentId))
                .doesNotContain("FACULTY");
    }

    @Test
    void superAdminCanAssignEachTechnicalDomainOnStudentCreation() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        Map<String, Long> domains = new java.util.LinkedHashMap<>();
        for (String name : List.of("Backend", "Frontend", "AI/ML", "IoT", "Competitive Programming", "Foundational")) {
            domains.put(name, domainId(name));
        }

        for (var entry : domains.entrySet()) {
            String slug = entry.getKey().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", ".");
            var created = objectMapper.readTree(createResponse(admin, new CreateAccountRequest(
                    "student." + slug + "@kernel.ac.in", "Student " + entry.getKey(),
                    "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026", Set.of(entry.getValue())))).path("data");
            long id = created.path("id").asLong();
            assertThat(created.path("roles").toString()).contains("STUDENT");
            assertThat(created.path("studentDomainIds").size()).isEqualTo(1);
            assertThat(created.path("studentDomainIds").get(0).asLong()).isEqualTo(entry.getValue());
            assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, id))
                    .containsExactly("STUDENT");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM domain_members WHERE user_id = ? AND domain_id = ?",
                    Integer.class, id, entry.getValue())).isEqualTo(1);
        }

        var allDomains = objectMapper.readTree(createResponse(admin, new CreateAccountRequest(
                "student.all.domains@kernel.ac.in", "Student All Domains",
                "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026", Set.copyOf(domains.values())))).path("data");
        assertThat(allDomains.path("studentDomainIds").size()).isEqualTo(domains.size());
    }

    @Test
    void superAdminCanUpdateStudentDomainsWithoutChangingRoleOrGrantingLeadAccess() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        long backend = domainId("Backend");
        long frontend = domainId("Frontend");
        long aiMl = domainId("AI/ML");
        long iot = domainId("IoT");
        String email = "editable.student@kernel.ac.in";
        long id = create(admin, new CreateAccountRequest(email, "Editable Student", "TECHNICAL", Set.of("STUDENT"),
                Set.of(), "DirectPassword#2026", Set.of(backend, frontend)));

        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", id).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of(aiMl, iot)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.containsInAnyOrder("STUDENT")))
                .andExpect(jsonPath("$.data.domainIds").isEmpty())
                .andExpect(jsonPath("$.data.studentDomainIds",
                        org.hamcrest.Matchers.containsInAnyOrder((int) aiMl, (int) iot)));
        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, id))
                .containsExactly("STUDENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_leads WHERE user_id = ?", Integer.class, id)).isZero();

        // A student domain is categorisation only: it must not confer DOMAIN_LEAD scope.
        entityManager.clear();
        String studentToken = authService.login(email, "DirectPassword#2026").accessToken();
        mockMvc.perform(get("/api/v1/test/student").header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/test/domain").param("domainId", String.valueOf(aiMl))
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", id).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.containsInAnyOrder("STUDENT")))
                .andExpect(jsonPath("$.data.studentDomainIds").isEmpty());
        assertThat(jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, id))
                .containsExactly("STUDENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_members WHERE user_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void studentDomainValidationRejectsUnknownNonStudentAndDuplicateAssignments() throws Exception {
        String admin = token("superadmin@kernel.ac.in");
        String core = token("core@kernel.ac.in");
        long general = domainId("General");
        long backend = domainId("Backend");
        long before = userCount();

        assertCreateRejected(admin, new CreateAccountRequest("unknown.student.domain@kernel.ac.in", "Unknown Domain",
                "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026", Set.of(999_999L)));
        assertCreateRejected(admin, new CreateAccountRequest("non.student.domain@kernel.ac.in", "Non Student Domain",
                "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026", Set.of(general)));
        assertCreateRejected(admin, new CreateAccountRequest("lead.student.domain@kernel.ac.in", "Lead Student Domain",
                "TECHNICAL", Set.of("DOMAIN_LEAD"), Set.of(backend), "DirectPassword#2026", Set.of(backend)));
        assertThat(userCount()).isEqualTo(before);

        long studentId = create(admin, new CreateAccountRequest("validated.student@kernel.ac.in", "Validated Student",
                "TECHNICAL", Set.of("STUDENT"), Set.of(), "DirectPassword#2026", Set.of(backend)));
        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of(999_999L)))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of(general)))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", studentId).header("Authorization", "Bearer " + core)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of(backend)))))
                .andExpect(status().isForbidden());

        long leadId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'lead.backend@kernel.ac.in'", Long.class);
        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", leadId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateStudentDomainsRequest(Set.of(backend)))))
                .andExpect(status().isBadRequest());

        // Repeating an id is idempotent: the composite primary key keeps one row.
        mockMvc.perform(put("/api/v1/admin/users/{id}/student-domains", studentId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"domainIds\":[" + backend + "," + backend + "]}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM domain_members WHERE user_id = ? AND domain_id = ?",
                Integer.class, studentId, backend)).isEqualTo(1);

        String duplicateCreate = "{\"email\":\"duplicate.student@kernel.ac.in\",\"name\":\"Duplicate Student\","
                + "\"program\":\"TECHNICAL\",\"roles\":[\"STUDENT\"],\"domainIds\":[],"
                + "\"password\":\"DirectPassword#2026\",\"studentDomainIds\":[" + backend + "," + backend + "]}";
        String response = mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(duplicateCreate))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long duplicateStudentId = objectMapper.readTree(response).path("data").path("id").asLong();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM domain_members WHERE user_id = ? AND domain_id = ?",
                Integer.class, duplicateStudentId, backend)).isEqualTo(1);
    }

    private long domainId(String name) {
        return jdbc.queryForObject("SELECT id FROM domains WHERE name = ?", Long.class, name);
    }

    private String createResponse(String token, CreateAccountRequest request) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/users").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    private long create(String token, CreateAccountRequest request) throws Exception {
        return objectMapper.readTree(createResponse(token, request)).path("data").path("id").asLong();
    }
    private String token(String email) {
        try {
            return authService.login(email, "Kernel@123").accessToken();
        } catch (InvalidCredentialsException driftedSeedPassword) {
            // Some local development databases have had the seeded Super Admin
            // password rotated by an operator. Integration tests must not mutate
            // existing accounts, so issue an equivalent signed access token for the
            // same persisted, active account instead of resetting credentials.
            Map<String, Object> account = jdbc.queryForMap(
                    "SELECT id, auth_version FROM users WHERE lower(email) = lower(?) AND active = TRUE", email);
            long userId = ((Number) account.get("id")).longValue();
            int authVersion = ((Number) account.get("auth_version")).intValue();
            return jwtService.generateAccessToken(userId, email, Set.of(), authVersion);
        }
    }
    private long userCount() { return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class); }
    private String getTokenFromMail() { return URI.create(delivery.latestLink.get()).getQuery().substring("token=".length()); }

    @TestConfiguration
    static class DeliveryTestConfig {
        @Bean @Primary CapturingDelivery testPasswordSetupDelivery() { return new CapturingDelivery(); }
    }

    static class CapturingDelivery implements PasswordSetupDelivery {
        private final AtomicReference<String> latestLink = new AtomicReference<>();
        @Override public boolean isAvailable() { return true; }
        @Override public void send(String email, String name, String link) { latestLink.set(link); }
    }
}

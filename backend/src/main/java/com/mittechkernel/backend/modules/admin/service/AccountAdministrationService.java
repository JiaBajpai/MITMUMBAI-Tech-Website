package com.mittechkernel.backend.modules.admin.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.DeliveryUnavailableException;
import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.admin.dto.AccountResponse;
import com.mittechkernel.backend.modules.admin.dto.CreateAccountRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateAccountRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateRolesRequest;
import com.mittechkernel.backend.modules.admin.dto.UpdateStudentDomainsRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.keygen.KeyGenerators;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AccountAdministrationService {
    static final long ACTIVE_SUPER_ADMIN_LOCK_KEY = 734921842L;
    private static final Set<String> VALID_ROLES = Set.of("SUPER_ADMIN", "CORE_MEMBER", "DOMAIN_LEAD", "STUDENT");
    private final JdbcTemplate jdbc;
    private final CurrentUserService currentUserService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordSetupDelivery delivery;
    private final AuditLogWriter audit;
    private final String frontendBaseUrl;

    public AccountAdministrationService(JdbcTemplate jdbc, CurrentUserService currentUserService,
                                        PasswordEncoder passwordEncoder, PasswordSetupDelivery delivery,
                                        AuditLogWriter audit,
                                        @Value("${app.mail.frontend-base-url}") String frontendBaseUrl) {
        this.jdbc = jdbc;
        this.currentUserService = currentUserService;
        this.passwordEncoder = passwordEncoder;
        this.delivery = delivery;
        this.audit = audit;
        this.frontendBaseUrl = frontendBaseUrl;
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> list(String search) {
        CurrentUser actor = currentUserService.getCurrentUser();
        List<AccountResponse> accounts = jdbc.query(
                "SELECT id, email, name, program, active FROM users WHERE deleted_at IS NULL ORDER BY name, id",
                (rs, row) -> account(rs.getLong("id"), rs.getString("email"), rs.getString("name"), rs.getString("program"), rs.getBoolean("active")));
        String normalized = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        int activeSuperAdmins = activeSuperAdminCount();
        return accounts.stream()
                .filter(account -> isSuperAdmin(actor) || (account.roles().equals(List.of("STUDENT"))))
                .filter(account -> normalized.isEmpty() || (account.name() + " " + account.email() + " " + account.id()).toLowerCase(Locale.ROOT).contains(normalized))
                .map(account -> withDeletionProtection(account, actor, activeSuperAdmins))
                .toList();
    }

    @Transactional
    public AccountResponse create(CreateAccountRequest request) {
        CurrentUser actor = currentUserService.getCurrentUser();
        String email = normalizeEmail(request.email());
        if (emailExists(email)) throw new BadRequestException("An account with this email already exists");
        Set<String> roles = normalizeRoles(request.roles());
        List<Long> domainIds = request.domainIds() == null ? List.of() : request.domainIds().stream().distinct().sorted().toList();
        List<Long> studentDomainIds = request.studentDomainIds() == null ? List.of() : request.studentDomainIds().stream().distinct().sorted().toList();
        if (!isSuperAdmin(actor) && !roles.equals(Set.of("STUDENT"))) throw new ForbiddenException("Core Members may create student accounts only");
        if (!isSuperAdmin(actor) && request.password() != null) throw new ForbiddenException("Only Super Admins may set an initial password");
        if (!isSuperAdmin(actor) && !studentDomainIds.isEmpty()) throw new ForbiddenException("Only Super Admins may assign student domains");
        if (!roles.contains("STUDENT") && !studentDomainIds.isEmpty()) throw new BadRequestException("Student domains can only be assigned to STUDENT accounts");
        if (roles.contains("DOMAIN_LEAD") != !domainIds.isEmpty()) throw new BadRequestException("Domain Lead accounts must have at least one domain assignment");
        validateDomains(domainIds);
        validateStudentDomains(studentDomainIds);
        String program = normalizeProgram(request.program());

        long userId;
        if (request.password() != null) {
            // Direct provisioning: the Super Admin chooses the initial password, so the
            // member can sign in immediately and no setup-email round trip is needed.
            encodeValidInitialPassword(request.password());
            try {
                userId = jdbc.queryForObject("INSERT INTO users (email, name, password_hash, program, active, password_setup_required) VALUES (?, ?, ?, ?, TRUE, FALSE) RETURNING id",
                        Long.class, email, request.name().trim(), passwordEncoder.encode(request.password()), program);
            } catch (DuplicateKeyException duplicate) {
                throw new BadRequestException("An account with this email already exists");
            }
            insertRoles(userId, roles);
            for (Long domainId : domainIds) assignDomainRow(userId, domainId, actor.id());
            for (Long studentDomainId : studentDomainIds) insertStudentDomainRow(userId, studentDomainId);
            audit.record(actor.id(), "ACCOUNT_CREATE", userId, Map.of("roles", roles, "program", program, "initialPassword", "direct", "studentDomainIds", studentDomainIds));
        } else {
            // Historical flow: a random password is stored and a single-use setup link
            // is emailed to the account holder.
            requireMailDelivery();
            String randomPassword = HexFormat.of().formatHex(KeyGenerators.secureRandom(32).generateKey());
            try {
                userId = jdbc.queryForObject("INSERT INTO users (email, name, password_hash, program, active, password_setup_required) VALUES (?, ?, ?, ?, TRUE, TRUE) RETURNING id",
                        Long.class, email, request.name().trim(), passwordEncoder.encode(randomPassword), program);
            } catch (DuplicateKeyException duplicate) {
                throw new BadRequestException("An account with this email already exists");
            }
            insertRoles(userId, roles);
            for (Long domainId : domainIds) assignDomainRow(userId, domainId, actor.id());
            for (Long studentDomainId : studentDomainIds) insertStudentDomainRow(userId, studentDomainId);
            issuePasswordLink(userId, "INITIAL", Duration.ofHours(24));
            audit.record(actor.id(), "ACCOUNT_CREATE", userId, Map.of("roles", roles, "program", program, "studentDomainIds", studentDomainIds));
        }
        return getAccount(userId, actor);
    }

    /** Enforces the shared password policy and performs the BCrypt transform. */
    private void encodeValidInitialPassword(String password) {
        char[] chars = password.toCharArray();
        try {
            InitialSuperAdminBootstrapService.validatePassword(chars);
        } catch (IllegalArgumentException invalid) {
            throw new BadRequestException(invalid.getMessage());
        } finally {
            java.util.Arrays.fill(chars, '\0');
        }
    }

    @Transactional
    public AccountResponse update(long userId, UpdateAccountRequest request) {
        CurrentUser actor = currentUserService.getCurrentUser();
        AccountResponse existing = getAccount(userId, actor);
        if (request.email() == null && request.name() == null && request.program() == null && request.active() == null)
            throw new BadRequestException("At least one account field must be provided");
        if (!isSuperAdmin(actor) && !existing.roles().equals(List.of("STUDENT")))
            throw new ForbiddenException("Core Members may manage student accounts only");

        String email = request.email() == null ? existing.email() : normalizeEmail(request.email());
        if (!email.equals(existing.email()) && emailExists(email)) throw new BadRequestException("An account with this email already exists");
        boolean active = request.active() == null ? existing.active() : request.active();
        if (existing.roles().contains("SUPER_ADMIN") && existing.active() && !active) ensureNotLastActiveAdmin();
        String program = request.program() == null ? existing.program() : normalizeProgram(request.program());
        jdbc.update("UPDATE users SET email = ?, name = ?, program = ?, active = ?, updated_at = now() WHERE id = ?",
                email, request.name() == null ? existing.name() : request.name().trim(), program, active, userId);
        if (!active) jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
        audit.record(actor.id(), "ACCOUNT_UPDATE", userId, Map.of("emailChanged", !email.equals(existing.email()), "active", active, "program", program));
        return getAccount(userId, actor);
    }

    @Transactional
    public AccountResponse setRoles(long userId, UpdateRolesRequest request) {
        CurrentUser actor = currentUserService.getCurrentUser();
        if (!isSuperAdmin(actor)) throw new ForbiddenException("Only Super Admins may assign account roles");
        AccountResponse existing = getAccount(userId, actor);
        Set<String> next = normalizeRoles(request.roles());
        if (existing.roles().contains("SUPER_ADMIN") && existing.active() && !next.contains("SUPER_ADMIN")) ensureNotLastActiveAdmin();
        if (next.contains("DOMAIN_LEAD") && existing.domainIds().isEmpty()) throw new BadRequestException("Assign at least one domain before granting DOMAIN_LEAD");
        if (!next.contains("DOMAIN_LEAD")) jdbc.update("DELETE FROM domain_leads WHERE user_id = ?", userId);
        if (!next.contains("STUDENT")) deleteStudentDomainAssignments(userId);
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId);
        insertRoles(userId, next);
        audit.record(actor.id(), "ROLE_ASSIGN", userId, Map.of("roles", next));
        return getAccount(userId, actor);
    }

    @Transactional
    public AccountResponse setStudentDomains(long userId, UpdateStudentDomainsRequest request) {
        CurrentUser actor = currentUserService.getCurrentUser();
        if (!isSuperAdmin(actor)) throw new ForbiddenException("Only Super Admins may manage student domain assignments");
        AccountResponse existing = getAccount(userId, actor);
        if (!existing.roles().contains("STUDENT")) throw new BadRequestException("Student domains can only be assigned to STUDENT accounts");
        List<Long> studentDomainIds = request.domainIds() == null ? List.of() : request.domainIds().stream().distinct().sorted().toList();
        validateStudentDomains(studentDomainIds);
        deleteStudentDomainAssignments(userId);
        for (Long studentDomainId : studentDomainIds) insertStudentDomainRow(userId, studentDomainId);
        audit.record(actor.id(), "STUDENT_DOMAIN_UPDATE", userId, Map.of("domainIds", studentDomainIds));
        return getAccount(userId, actor);
    }

    @Transactional
    public AccountResponse assignDomainLead(long userId, long domainId) {
        CurrentUser actor = currentUserService.getCurrentUser();
        if (!isSuperAdmin(actor)) throw new ForbiddenException("Only Super Admins may manage domain-lead assignments");
        getAccount(userId, actor);
        validateDomains(List.of(domainId));
        assignDomainRow(userId, domainId, actor.id());
        if (!jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class, userId).contains("DOMAIN_LEAD"))
            jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'DOMAIN_LEAD')", userId);
        audit.record(actor.id(), "DOMAIN_LEAD_ASSIGN", userId, Map.of("domainId", domainId));
        return getAccount(userId, actor);
    }

    @Transactional
    public AccountResponse removeDomainLead(long userId, long domainId) {
        CurrentUser actor = currentUserService.getCurrentUser();
        if (!isSuperAdmin(actor)) throw new ForbiddenException("Only Super Admins may manage domain-lead assignments");
        getAccount(userId, actor);
        validateDomains(List.of(domainId));
        int changed = jdbc.update("DELETE FROM domain_leads WHERE user_id = ? AND domain_id = ?", userId, domainId);
        if (changed == 0) throw new ResourceNotFoundException("Domain lead assignment", domainId);
        boolean hasCurrentAssignments = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM domain_leads WHERE user_id = ? AND start_date <= CURRENT_DATE AND (end_date IS NULL OR end_date >= CURRENT_DATE))", Boolean.class, userId));
        if (!hasCurrentAssignments) jdbc.update("DELETE FROM user_roles WHERE user_id = ? AND role = 'DOMAIN_LEAD'", userId);
        audit.record(actor.id(), "DOMAIN_LEAD_REMOVE", userId, Map.of("domainId", domainId));
        return getAccount(userId, actor);
    }

    @Transactional
    public void issuePasswordReset(long userId) {
        CurrentUser actor = currentUserService.getCurrentUser();
        requireMailDelivery();
        AccountResponse account = getAccount(userId, actor);
        issuePasswordLink(userId, account.passwordSetupRequired() ? "INITIAL" : "RESET", Duration.ofMinutes(60));
        audit.record(actor.id(), "PASSWORD_RESET_ISSUED", userId, Map.of("delivery", "email"));
    }

    @Transactional
    public void completePasswordSetup(String token, String password) {
        String tokenHash = hashToken(token);
        List<Long> ids = jdbc.query("SELECT user_id FROM password_setup_tokens WHERE token_hash = ? AND expires_at > now() FOR UPDATE",
                (rs, row) -> rs.getLong(1), tokenHash);
        if (ids.isEmpty()) throw new BadRequestException("Password setup link is invalid or expired");
        long userId = ids.getFirst();
        Boolean active = jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, userId);
        if (!Boolean.TRUE.equals(active)) throw new BadRequestException("This account is inactive");
        jdbc.update("UPDATE users SET password_hash = ?, password_setup_required = FALSE, auth_version = auth_version + 1, updated_at = now() WHERE id = ?", passwordEncoder.encode(password), userId);
        jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
        audit.record(null, "PASSWORD_SETUP_COMPLETED", userId, Map.of("sessionRevocation", true));
    }

    private void issuePasswordLink(long userId, String purpose, Duration duration) {
        byte[] bytes = KeyGenerators.secureRandom(32).generateKey();
        String rawToken = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("DELETE FROM password_setup_tokens WHERE user_id = ?", userId);
        jdbc.update("INSERT INTO password_setup_tokens (user_id, token_hash, purpose, expires_at) VALUES (?, ?, ?, now() + (? * interval '1 second'))",
                userId, hashToken(rawToken), purpose, duration.toSeconds());
        AccountResponse account = accountById(userId);
        String link = UriComponentsBuilder.fromUriString(frontendBaseUrl).path("/set-password").queryParam("token", rawToken).build().toUriString();
        try {
            delivery.send(account.email(), account.name(), link);
        } catch (RuntimeException ex) {
            throw new DeliveryUnavailableException();
        }
    }

    private AccountResponse getAccount(long userId, CurrentUser actor) {
        AccountResponse account = accountById(userId);
        if (!isSuperAdmin(actor) && !account.roles().equals(List.of("STUDENT"))) throw new ForbiddenException("Core Members may manage student accounts only");
        return withDeletionProtection(account, actor, activeSuperAdminCount());
    }

    private AccountResponse accountById(long id) {
        List<AccountResponse> results = jdbc.query(
                "SELECT id, email, name, program, active, password_setup_required FROM users WHERE id = ? AND deleted_at IS NULL",
                (rs, row) -> account(rs.getLong("id"), rs.getString("email"), rs.getString("name"), rs.getString("program"), rs.getBoolean("active"), rs.getBoolean("password_setup_required")), id);
        if (results.isEmpty()) throw new ResourceNotFoundException("User", id);
        return results.getFirst();
    }

    private AccountResponse account(long id, String email, String name, String program, boolean active) {
        boolean setupRequired = Boolean.TRUE.equals(jdbc.queryForObject("SELECT password_setup_required FROM users WHERE id = ?", Boolean.class, id));
        return account(id, email, name, program, active, setupRequired);
    }

    private AccountResponse account(long id, String email, String name, String program, boolean active, boolean setupRequired) {
        List<String> roles = jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ? ORDER BY role", String.class, id);
        List<Long> domainIds = jdbc.queryForList("SELECT domain_id FROM domain_leads WHERE user_id = ? AND start_date <= CURRENT_DATE AND (end_date IS NULL OR end_date >= CURRENT_DATE) ORDER BY domain_id", Long.class, id);
        List<Long> studentDomainIds = roles.contains("STUDENT")
                ? jdbc.queryForList("SELECT dm.domain_id FROM domain_members dm JOIN domains d ON d.id = dm.domain_id WHERE dm.user_id = ? AND d.student_assignable = TRUE ORDER BY dm.domain_id", Long.class, id)
                : List.of();
        return new AccountResponse(id, email, name, program, active, roles, domainIds, studentDomainIds,
                setupRequired, false, null);
    }

    /**
     * Adds the server-computed deletion capability for the current actor. The
     * frontend uses this to explain why an account cannot be removed; the
     * deletion service re-checks the same rules under a database lock.
     */
    private AccountResponse withDeletionProtection(AccountResponse account, CurrentUser actor, int activeSuperAdmins) {
        if (!isSuperAdmin(actor)) {
            return new AccountResponse(account.id(), account.email(), account.name(), account.program(), account.active(),
                    account.roles(), account.domainIds(), account.studentDomainIds(), account.passwordSetupRequired(),
                    false, null);
        }
        boolean isSelf = account.id() == actor.id();
        boolean isLastActiveSuperAdmin = account.active() && account.roles().contains("SUPER_ADMIN") && activeSuperAdmins <= 1;
        boolean deletionProtected = isSelf || isLastActiveSuperAdmin;
        String reason = isSelf
                ? "You cannot delete the account you are signed in with."
                : isLastActiveSuperAdmin ? "The last active Super Admin cannot be deleted." : null;
        return new AccountResponse(account.id(), account.email(), account.name(), account.program(), account.active(),
                account.roles(), account.domainIds(), account.studentDomainIds(), account.passwordSetupRequired(),
                deletionProtected, reason);
    }

    private int activeSuperAdminCount() {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM users u
                JOIN user_roles r ON r.user_id = u.id
                WHERE u.active = TRUE AND u.deleted_at IS NULL AND r.role = 'SUPER_ADMIN'
                """, Integer.class);
        return count == null ? 0 : count;
    }

    private void assignDomainRow(long userId, long domainId, long actorId) {
        jdbc.update("INSERT INTO domain_leads (domain_id, user_id, start_date, end_date, assigned_by) VALUES (?, ?, CURRENT_DATE, NULL, ?) ON CONFLICT (domain_id, user_id) DO UPDATE SET start_date = CURRENT_DATE, end_date = NULL, assigned_by = EXCLUDED.assigned_by, created_at = now()",
                domainId, userId, actorId);
    }

    private void insertRoles(long userId, Set<String> roles) {
        for (String role : roles) jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, ?)", userId, role);
    }

    private void validateDomains(List<Long> domainIds) {
        for (Long id : domainIds) if (id == null || !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM domains WHERE id = ?)", Boolean.class, id)))
            throw new BadRequestException("A requested domain does not exist");
    }

    private void validateStudentDomains(List<Long> studentDomainIds) {
        for (Long id : studentDomainIds) if (id == null || !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM domains WHERE id = ? AND student_assignable = TRUE)", Boolean.class, id)))
            throw new BadRequestException("A requested student domain is not available");
    }

    private void insertStudentDomainRow(long userId, long domainId) {
        jdbc.update("INSERT INTO domain_members (domain_id, user_id) VALUES (?, ?) ON CONFLICT (domain_id, user_id) DO NOTHING", domainId, userId);
    }

    /**
     * Removes only student-selectable domain memberships so legacy/lead domain
     * memberships stored in the shared relation are preserved.
     */
    private void deleteStudentDomainAssignments(long userId) {
        jdbc.update("DELETE FROM domain_members dm USING domains d WHERE dm.domain_id = d.id AND dm.user_id = ? AND d.student_assignable = TRUE", userId);
    }

    private Set<String> normalizeRoles(Set<String> roles) {
        if (roles == null || roles.isEmpty()) throw new BadRequestException("At least one role is required");
        Set<String> normalized = roles.stream().map(role -> role == null ? "" : role.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(LinkedHashSet::new));
        if (!VALID_ROLES.containsAll(normalized)) throw new BadRequestException("One or more roles are invalid");
        return normalized;
    }

    private String normalizeEmail(String email) { return email.trim().toLowerCase(Locale.ROOT); }
    private String normalizeProgram(String program) {
        String normalized = program == null ? "TECHNICAL" : program.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("TECHNICAL", "FOUNDATION").contains(normalized)) throw new BadRequestException("Program must be TECHNICAL or FOUNDATION");
        return normalized;
    }
    private boolean emailExists(String email) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE lower(email) = ?)", Boolean.class, email)); }
    private boolean isSuperAdmin(CurrentUser actor) { return actor.roles().contains("SUPER_ADMIN"); }
    private void requireMailDelivery() { if (!delivery.isAvailable()) throw new DeliveryUnavailableException(); }
    private void ensureNotLastActiveAdmin() {
        // Serialize all operations that could remove an active Super Admin. Without a
        // transaction-scoped lock two administrators could each observe the other and
        // concurrently remove the final active assignment.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, ACTIVE_SUPER_ADMIN_LOCK_KEY);
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users u JOIN user_roles r ON r.user_id = u.id WHERE u.active = TRUE AND r.role = 'SUPER_ADMIN'", Integer.class);
        if (count == null || count <= 1) throw new BadRequestException("The last active Super Admin cannot be demoted or deactivated");
    }
    private String hashToken(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 is unavailable", impossible); }
    }
}

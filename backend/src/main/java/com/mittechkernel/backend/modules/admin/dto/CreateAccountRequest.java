package com.mittechkernel.backend.modules.admin.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * Administrative account creation request. A Super Admin may provision the
 * initial password directly through {@code password}; when it is omitted the
 * account keeps the historical single-use password setup link flow. The
 * plaintext password is consumed by the service and never stored, logged, or
 * echoed back.
 *
 * <p>{@code domainIds} are DOMAIN_LEAD authorization scopes, while
 * {@code studentDomainIds} are non-privileged student technical domains. The
 * two sets are validated independently and stored in separate relations.</p>
 */
public record CreateAccountRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 100) String name,
        @Pattern(regexp = "TECHNICAL|FOUNDATION") String program,
        @NotEmpty Set<String> roles,
        Set<Long> domainIds,
        @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters") String password,
        Set<Long> studentDomainIds
) {
    /** Historical constructor for callers that still use the emailed setup-link flow. */
    public CreateAccountRequest(String email, String name, String program, Set<String> roles, Set<Long> domainIds) {
        this(email, name, program, roles, domainIds, null, null);
    }

    /** Constructor preserving the direct-password flow while omitting student domains. */
    public CreateAccountRequest(String email, String name, String program, Set<String> roles, Set<Long> domainIds, String password) {
        this(email, name, program, roles, domainIds, password, null);
    }
}

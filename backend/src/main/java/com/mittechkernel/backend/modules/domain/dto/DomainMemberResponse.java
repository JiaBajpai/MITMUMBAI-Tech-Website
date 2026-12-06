package com.mittechkernel.backend.modules.domain.dto;

/**
 * A member eligible for domain-scoped task assignment. Exposes only
 * non-sensitive identity fields; passwords and internal state are never
 * included.
 */
public record DomainMemberResponse(
        Long id,
        String name,
        String email,
        String program,
        java.util.List<String> roles
) {
}

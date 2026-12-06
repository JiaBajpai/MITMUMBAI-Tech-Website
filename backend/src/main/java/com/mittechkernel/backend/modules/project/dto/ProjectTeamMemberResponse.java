package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;

public record ProjectTeamMemberResponse(
        Long id,
        Long userId,
        String fullName,
        String kernelId,
        String role,
        boolean registered,
        Instant createdAt
) {
}

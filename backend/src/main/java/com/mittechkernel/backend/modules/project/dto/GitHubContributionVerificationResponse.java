package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;

public record GitHubContributionVerificationResponse(
        Long id,
        Long contributionId,
        String decision,
        String reason,
        Long verifierId,
        String verifierName,
        String commitSha,
        Instant decidedAt
) {
}

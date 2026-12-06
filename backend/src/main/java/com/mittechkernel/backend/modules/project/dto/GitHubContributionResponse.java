package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;

public record GitHubContributionResponse(
        Long id,
        String sha,
        String message,
        String url,
        String authorLogin,
        Long authorGithubId,
        Instant committedAt,
        Long kernelUserId,
        Long repositoryId,
        Long githubRepoId,
        String repositoryFullName,
        String status,
        boolean verified,
        Instant verifiedAt,
        Long verifierId,
        String verifierName,
        Instant rejectedAt,
        String rejectionReason,
        Instant decidedAt
) {
}

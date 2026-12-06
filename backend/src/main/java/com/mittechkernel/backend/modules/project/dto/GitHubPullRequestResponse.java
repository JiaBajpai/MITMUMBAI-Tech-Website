package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;

public record GitHubPullRequestResponse(
        Long id,
        Long githubPrId,
        int number,
        String title,
        String authorLogin,
        Long authorGithubId,
        String htmlUrl,
        String state,
        boolean draft,
        boolean merged,
        Instant createdAt,
        Instant updatedAt,
        Instant mergedAt,
        Instant closedAt,
        Long repositoryId,
        Long githubRepoId,
        String repositoryFullName,
        Long kernelUserId
) {
}

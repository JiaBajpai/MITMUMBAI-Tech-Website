package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;

public record GitHubIssueResponse(
        Long id,
        Long githubIssueId,
        int number,
        String title,
        String authorLogin,
        Long authorGithubId,
        String htmlUrl,
        String state,
        Instant createdAt,
        Instant updatedAt,
        Instant closedAt,
        Long repositoryId,
        Long githubRepoId,
        String repositoryFullName,
        Long kernelUserId
) {
}

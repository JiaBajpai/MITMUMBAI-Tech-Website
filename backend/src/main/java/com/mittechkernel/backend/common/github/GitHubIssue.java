package com.mittechkernel.backend.common.github;

import java.time.Instant;

public record GitHubIssue(
        Long id,
        int number,
        String title,
        String authorLogin,
        Long authorGithubId,
        String htmlUrl,
        String state,
        Instant createdAt,
        Instant updatedAt,
        Instant closedAt
) {
}

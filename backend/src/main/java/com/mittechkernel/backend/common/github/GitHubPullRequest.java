package com.mittechkernel.backend.common.github;

import java.time.Instant;

public record GitHubPullRequest(
        Long id,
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
        Instant closedAt
) {
}

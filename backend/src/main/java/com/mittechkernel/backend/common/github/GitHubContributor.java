package com.mittechkernel.backend.common.github;

public record GitHubContributor(
        Long githubUserId,
        String login,
        String avatarUrl,
        int contributions
) {
}

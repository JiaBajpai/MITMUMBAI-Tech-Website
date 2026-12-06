package com.mittechkernel.backend.modules.project.dto;

public record GitHubContributorResponse(
        Long githubUserId,
        String login,
        String avatarUrl,
        int contributions,
        Long kernelUserId
) {
}

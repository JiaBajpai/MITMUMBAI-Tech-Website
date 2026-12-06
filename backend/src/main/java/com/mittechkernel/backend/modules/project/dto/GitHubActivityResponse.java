package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;
import java.util.List;

public record GitHubActivityResponse(
        Long projectId,
        Instant generatedAt,
        List<GitHubContributionResponse> recentCommits,
        List<GitHubPullRequestResponse> pullRequests,
        List<GitHubIssueResponse> issues,
        List<GitHubContributorResponse> contributors,
        List<GitHubLanguageResponse> languages,
        List<RepositorySyncState> repositories,
        List<String> warnings
) {
    public record RepositorySyncState(
            Long id,
            Long githubRepoId,
            String fullName,
            String defaultBranch,
            String language,
            String syncStatus,
            Instant lastSyncedAt,
            String syncError
    ) {
    }
}

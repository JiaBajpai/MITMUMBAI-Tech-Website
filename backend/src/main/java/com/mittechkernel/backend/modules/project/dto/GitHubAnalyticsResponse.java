package com.mittechkernel.backend.modules.project.dto;

import java.time.Instant;
import java.util.List;

public record GitHubAnalyticsResponse(
        Long projectId,
        Window window,
        Totals totals,
        List<ContributorBreakdown> contributors,
        List<RepositoryBreakdown> repositories,
        List<RecentActivity> recentActivity
) {
    public record Window(int days, Instant from, Instant to) {
    }

    public record Totals(
            long commits,
            long pullRequestsOpened,
            long pullRequestsMerged,
            long issuesOpened,
            long issuesClosed,
            long activeContributors,
            long mappedContributors,
            long unmappedContributors
    ) {
    }

    public record ContributorBreakdown(
            Long kernelUserId,
            String githubLogin,
            long commits,
            long pullRequestsOpened,
            long pullRequestsMerged,
            long issuesOpened,
            long issuesClosed
    ) {
    }

    public record RepositoryBreakdown(
            Long repositoryId,
            Long githubRepoId,
            String fullName,
            long commits,
            long pullRequestsOpened,
            long pullRequestsMerged,
            long issuesOpened,
            long issuesClosed
    ) {
    }

    public record RecentActivity(
            String type,
            String externalId,
            String title,
            String url,
            Instant occurredAt,
            String actorLogin,
            Long kernelUserId,
            String repositoryFullName
    ) {
    }
}

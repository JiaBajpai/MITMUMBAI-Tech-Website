package com.mittechkernel.backend.modules.user.dto;

import java.time.Instant;
import java.util.List;

public record GitHubMemberProfileResponse(
        Long userId,
        boolean connected,
        Long githubUserId,
        String username,
        String profileUrl,
        long totalContributions,
        long verifiedContributions,
        List<ProjectContribution> projects,
        List<RecentActivity> recentActivity
) {
    public record ProjectContribution(
            Long projectId,
            String projectName,
            String projectStatus,
            long contributions,
            long verifiedContributions
    ) {
    }

    public record RecentActivity(
            String type,
            String title,
            String url,
            Instant occurredAt,
            String repositoryFullName,
            Long projectId
    ) {
    }
}

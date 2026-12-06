package com.mittechkernel.backend.modules.task.dto;

import java.time.Instant;

public record TaskPullRequestResponse(
        Long associationId,
        Long taskId,
        Long projectId,
        Long repositoryLinkId,
        Long githubRepoId,
        String repositoryFullName,
        Long githubPrId,
        int number,
        String title,
        String authorLogin,
        String htmlUrl,
        String state,
        boolean draft,
        boolean merged,
        Instant createdAt,
        Instant mergedAt,
        Instant closedAt,
        Instant attachedAt,
        Long attachedBy
) {
}

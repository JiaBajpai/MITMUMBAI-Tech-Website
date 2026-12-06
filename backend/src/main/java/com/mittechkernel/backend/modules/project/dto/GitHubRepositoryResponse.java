package com.mittechkernel.backend.modules.project.dto;

import com.mittechkernel.backend.common.github.GitHubRepository;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;

import java.time.Instant;

public record GitHubRepositoryResponse(
        Long id,
        Long projectId,
        Long githubRepoId,
        String ownerLogin,
        String repoName,
        String fullName,
        String htmlUrl,
        String visibility,
        String defaultBranch,
        String language,
        Long linkedBy,
        Instant linkedAt,
        Instant unlinkedAt,
        Instant lastSyncedAt,
        String syncStatus,
        String syncError
) {
    public static GitHubRepositoryResponse from(ProjectGitHubRepository entity) {
        return new GitHubRepositoryResponse(
                entity.getId(),
                entity.getProjectId(),
                entity.getGithubRepoId(),
                entity.getOwnerLogin(),
                entity.getRepoName(),
                entity.getFullName(),
                entity.getHtmlUrl(),
                entity.getVisibility(),
                entity.getDefaultBranch(),
                entity.getLanguage(),
                entity.getLinkedBy(),
                entity.getLinkedAt(),
                entity.getUnlinkedAt(),
                entity.getLastSyncedAt(),
                entity.getSyncStatus(),
                entity.getSyncError()
        );
    }

    public static GitHubRepositoryResponse accessible(GitHubRepository repository,
                                                      ProjectGitHubRepository activeLink) {
        return new GitHubRepositoryResponse(
                activeLink == null ? null : activeLink.getId(),
                activeLink == null ? null : activeLink.getProjectId(),
                repository.id(),
                repository.ownerLogin(),
                repository.name(),
                repository.fullName(),
                repository.htmlUrl(),
                repository.visibility(),
                repository.defaultBranch(),
                repository.language(),
                activeLink == null ? null : activeLink.getLinkedBy(),
                activeLink == null ? null : activeLink.getLinkedAt(),
                null,
                activeLink == null ? null : activeLink.getLastSyncedAt(),
                activeLink == null ? null : activeLink.getSyncStatus(),
                activeLink == null ? null : activeLink.getSyncError()
        );
    }
}

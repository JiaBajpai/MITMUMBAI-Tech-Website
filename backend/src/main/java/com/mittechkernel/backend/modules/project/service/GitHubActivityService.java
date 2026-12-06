package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.modules.project.dto.GitHubActivityResponse;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubActivityRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubContributionRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
public class GitHubActivityService {

    private final ProjectGitHubRepositoryRepository linkRepository;
    private final GitHubActivityRepository activityRepository;
    private final GitHubContributionRepository contributionRepository;
    private final GitHubSyncService syncService;
    private final ProjectService projectService;

    public GitHubActivityService(ProjectGitHubRepositoryRepository linkRepository,
                                 GitHubActivityRepository activityRepository,
                                 GitHubContributionRepository contributionRepository,
                                 GitHubSyncService syncService,
                                 ProjectService projectService) {
        this.linkRepository = linkRepository;
        this.activityRepository = activityRepository;
        this.contributionRepository = contributionRepository;
        this.syncService = syncService;
        this.projectService = projectService;
    }

    @Transactional
    public GitHubActivityResponse getActivity(Long projectId, boolean refresh) {
        projectService.assertCanViewProject(projectId);
        if (refresh) {
            projectService.assertCanContributeToProject(projectId);
        }

        List<String> warnings = new ArrayList<>();
        List<ProjectGitHubRepository> links =
                linkRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);

        if (!links.isEmpty()) {
            boolean stale = links.stream().anyMatch(link -> !syncService.isFresh(link));
            if (refresh || stale) {
                GitHubSyncService.SyncResult result = syncService.syncProject(
                        projectId, refresh, refresh ? "MANUAL_REFRESH" : "ON_DEMAND");
                warnings.addAll(result.warnings());
                if (result.error() != null) {
                    warnings.add("GitHub is currently unavailable. Cached project activity is shown.");
                }
                links = linkRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
            }
        }

        for (ProjectGitHubRepository link : links) {
            if ("ERROR".equals(link.getSyncStatus()) || "PARTIAL".equals(link.getSyncStatus())) {
                warnings.add(link.getFullName() + ": " + (link.getSyncError() == null
                        ? "the last refresh was incomplete." : link.getSyncError()));
            }
        }

        Instant from = Instant.now().minus(90, ChronoUnit.DAYS);
        List<GitHubActivityResponse.RepositorySyncState> repositories = links.stream()
                .map(link -> new GitHubActivityResponse.RepositorySyncState(
                        link.getId(), link.getGithubRepoId(), link.getFullName(), link.getDefaultBranch(),
                        link.getLanguage(), link.getSyncStatus(), link.getLastSyncedAt(), link.getSyncError()))
                .toList();

        return new GitHubActivityResponse(
                projectId,
                Instant.now(),
                contributionRepository.findByProjectIdActive(projectId, 30),
                activityRepository.findPullRequests(projectId, from, 40),
                activityRepository.findIssues(projectId, from, 40),
                activityRepository.findContributors(projectId, 20),
                activityRepository.findLanguages(projectId, 10),
                repositories,
                List.copyOf(warnings)
        );
    }

    @Transactional
    public GitHubActivityResponse refresh(Long projectId) {
        return getActivity(projectId, true);
    }
}

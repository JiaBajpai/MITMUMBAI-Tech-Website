package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.modules.project.dto.GitHubAnalyticsResponse;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubAnalyticsRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class GitHubAnalyticsService {

    private final GitHubAnalyticsRepository analyticsRepository;
    private final ProjectGitHubRepositoryRepository linkRepository;
    private final GitHubSyncService syncService;
    private final ProjectService projectService;

    public GitHubAnalyticsService(GitHubAnalyticsRepository analyticsRepository,
                                  ProjectGitHubRepositoryRepository linkRepository,
                                  GitHubSyncService syncService,
                                  ProjectService projectService) {
        this.analyticsRepository = analyticsRepository;
        this.linkRepository = linkRepository;
        this.syncService = syncService;
        this.projectService = projectService;
    }

    @Transactional
    public GitHubAnalyticsResponse getProjectAnalytics(Long projectId, int days, boolean refresh) {
        if (days < 1 || days > 365) {
            throw new BadRequestException("days must be between 1 and 365");
        }
        projectService.assertCanViewProject(projectId);
        if (refresh) {
            projectService.assertCanContributeToProject(projectId);
        }

        List<ProjectGitHubRepository> links =
                linkRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        boolean stale = links.stream().anyMatch(link -> !syncService.isFresh(link));
        if (!links.isEmpty() && (refresh || stale)) {
            syncService.syncProject(projectId, refresh, refresh ? "ANALYTICS_REFRESH" : "ANALYTICS_ON_DEMAND");
        }

        Instant to = Instant.now();
        Instant from = to.minus(days, ChronoUnit.DAYS);
        return new GitHubAnalyticsResponse(
                projectId,
                new GitHubAnalyticsResponse.Window(days, from, to),
                analyticsRepository.totals(projectId, from),
                analyticsRepository.contributors(projectId, from, 25),
                analyticsRepository.repositories(projectId, from),
                analyticsRepository.recentActivity(projectId, from, 25)
        );
    }
}

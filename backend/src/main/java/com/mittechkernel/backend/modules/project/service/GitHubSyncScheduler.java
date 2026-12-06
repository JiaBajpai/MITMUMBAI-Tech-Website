package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Optional background refresh. Disabled by default so local/test environments do
 * not contact GitHub; enable with APP_GITHUB_SCHEDULED_SYNC_ENABLED=true.
 */
@Component
@ConditionalOnProperty(name = "app.github.scheduled-sync-enabled", havingValue = "true")
public class GitHubSyncScheduler {

    private final ProjectGitHubRepositoryRepository linkRepository;
    private final GitHubSyncService syncService;

    public GitHubSyncScheduler(ProjectGitHubRepositoryRepository linkRepository,
                               GitHubSyncService syncService) {
        this.linkRepository = linkRepository;
        this.syncService = syncService;
    }

    @Scheduled(
            fixedDelayString = "${app.github.scheduled-sync-interval-ms:900000}",
            initialDelayString = "${app.github.scheduled-sync-initial-delay-ms:60000}"
    )
    public void refreshStaleRepositories() {
        List<ProjectGitHubRepository> links = linkRepository.findByUnlinkedAtIsNullOrderByLastSyncedAtAsc();
        for (ProjectGitHubRepository link : links) {
            syncService.syncLinkBySystem(link.getId());
        }
    }
}

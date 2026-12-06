package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubCommit;
import com.mittechkernel.backend.common.github.GitHubContributor;
import com.mittechkernel.backend.common.github.GitHubIssue;
import com.mittechkernel.backend.common.github.GitHubProperties;
import com.mittechkernel.backend.common.github.GitHubPullRequest;
import com.mittechkernel.backend.common.github.GitHubRepository;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubActivityRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubContributionRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class GitHubSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubSyncService.class);
    private static final int MAX_ACTIVITY_ITEMS = 100;

    private final ProjectGitHubRepositoryRepository linkRepository;
    private final GitHubActivityRepository activityRepository;
    private final GitHubContributionRepository contributionRepository;
    private final GitHubConnectionService connectionService;
    private final CurrentUserService currentUserService;
    private final GitHubClient gitHubClient;
    private final GitHubProperties gitHubProperties;

    public GitHubSyncService(ProjectGitHubRepositoryRepository linkRepository,
                             GitHubActivityRepository activityRepository,
                             GitHubContributionRepository contributionRepository,
                             GitHubConnectionService connectionService,
                             CurrentUserService currentUserService,
                             GitHubClient gitHubClient,
                             GitHubProperties gitHubProperties) {
        this.linkRepository = linkRepository;
        this.activityRepository = activityRepository;
        this.contributionRepository = contributionRepository;
        this.connectionService = connectionService;
        this.currentUserService = currentUserService;
        this.gitHubClient = gitHubClient;
        this.gitHubProperties = gitHubProperties;
    }

    @Transactional
    public SyncResult syncProject(Long projectId, boolean force, String triggerSource) {
        List<ProjectGitHubRepository> links =
                linkRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        List<String> warnings = new ArrayList<>();
        RuntimeException firstError = null;
        boolean attempted = false;

        for (ProjectGitHubRepository link : links) {
            if (!force && isFresh(link)) {
                continue;
            }
            attempted = true;
            try {
                warnings.addAll(syncLink(link, triggerSource));
            } catch (RuntimeException ex) {
                if (firstError == null) {
                    firstError = ex;
                }
                warnings.add("GitHub activity for " + link.getFullName()
                        + " could not be refreshed. Cached activity is shown when available.");
                log.warn("GitHub sync failed for repository {}: {}", link.getFullName(), ex.getMessage());
            }
        }
        return new SyncResult(attempted, firstError, List.copyOf(warnings));
    }

    @Transactional
    public void syncLinkBySystem(Long linkId) {
        ProjectGitHubRepository link = linkRepository.findById(linkId).orElse(null);
        if (link == null || !link.isActive() || isFresh(link)) {
            return;
        }
        try {
            syncLink(link, "SCHEDULED");
        } catch (RuntimeException ex) {
            log.warn("Scheduled GitHub sync failed for repository {}: {}", link.getFullName(), ex.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public boolean isFresh(ProjectGitHubRepository link) {
        if (link.getLastSyncedAt() == null) {
            return false;
        }
        long ttl = Math.max(30, gitHubProperties.getSyncTtlSeconds());
        return link.getLastSyncedAt().plusSeconds(ttl).isAfter(Instant.now());
    }

    @Transactional
    public void refreshRepositoryMetadata(ProjectGitHubRepository link, String accessToken) {
        GitHubRepository repository = gitHubClient.getRepository(accessToken, link.getGithubRepoId());
        if (repository != null) {
            link.setDefaultBranch(repository.defaultBranch());
            link.setLanguage(repository.language());
            linkRepository.save(link);
        }
    }

    private List<String> syncLink(ProjectGitHubRepository link, String triggerSource) {
        List<String> warnings = new ArrayList<>();
        String accessToken;
        try {
            accessToken = resolveAccessToken(link, true);
        } catch (RuntimeException ex) {
            link.setSyncStatus("ERROR");
            link.setSyncError("GitHub authorization is unavailable for the member who linked this repository.");
            link.setLastSyncedAt(Instant.now());
            linkRepository.save(link);
            throw ex;
        }

        Long runId = activityRepository.startSyncRun(link, triggerSource);
        link.setSyncStatus("SYNCING");
        link.setSyncError(null);
        linkRepository.save(link);

        int commits = 0;
        int pullRequests = 0;
        int issues = 0;
        boolean partial = false;
        Instant startedAt = Instant.now();
        Instant since = link.getLastSyncedAt() == null
                ? null
                : link.getLastSyncedAt().minusSeconds(86_400);

        try {
            List<GitHubCommit> commitList = gitHubClient.listCommits(
                    accessToken, link.getOwnerLogin(), link.getRepoName(), since);
            for (GitHubCommit commit : commitList) {
                Long kernelUserId = contributionRepository.resolveKernelUser(commit.authorId());
                contributionRepository.upsert(link.getProjectId(), link.getId(), commit, kernelUserId);
            }
            commits = commitList.size();

            try {
                List<GitHubPullRequest> pullRequestList = gitHubClient.listPullRequests(
                        accessToken, link.getOwnerLogin(), link.getRepoName(), since);
                for (GitHubPullRequest pullRequest : pullRequestList) {
                    activityRepository.upsertPullRequest(link, pullRequest);
                    recordPullRequestEvents(link, pullRequest);
                }
                pullRequests = pullRequestList.size();
            } catch (RuntimeException ex) {
                partial = true;
                warnings.add(link.getFullName() + ": pull requests could not be refreshed.");
            }

            try {
                List<GitHubIssue> issueList = gitHubClient.listIssues(
                        accessToken, link.getOwnerLogin(), link.getRepoName(), since);
                for (GitHubIssue issue : issueList) {
                    activityRepository.upsertIssue(link, issue);
                    recordIssueEvents(link, issue);
                }
                issues = issueList.size();
            } catch (RuntimeException ex) {
                partial = true;
                warnings.add(link.getFullName() + ": issues could not be refreshed.");
            }

            try {
                List<GitHubContributor> contributors = gitHubClient.listContributors(
                        accessToken, link.getOwnerLogin(), link.getRepoName());
                activityRepository.replaceContributors(link, contributors);
            } catch (RuntimeException ex) {
                partial = true;
                warnings.add(link.getFullName() + ": contributor counts could not be refreshed.");
            }

            try {
                Map<String, Long> languages = gitHubClient.getLanguages(
                        accessToken, link.getOwnerLogin(), link.getRepoName());
                activityRepository.replaceLanguages(link, languages);
                if (link.getLanguage() == null && !languages.isEmpty()) {
                    link.setLanguage(languages.entrySet().stream()
                            .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null));
                }
            } catch (RuntimeException ex) {
                partial = true;
                warnings.add(link.getFullName() + ": language data could not be refreshed.");
            }

            link.setLastSyncedAt(Instant.now());
            link.setSyncStatus(partial ? "PARTIAL" : "SUCCESS");
            link.setSyncError(partial ? String.join(" ", warnings) : null);
            linkRepository.save(link);
            activityRepository.finishSyncRun(runId, partial ? "PARTIAL" : "SUCCESS",
                    commits, pullRequests, issues, partial ? String.join(" ", warnings) : null);
            return warnings;
        } catch (RuntimeException ex) {
            link.setLastSyncedAt(startedAt);
            link.setSyncStatus("ERROR");
            link.setSyncError(safeMessage(ex));
            linkRepository.save(link);
            activityRepository.finishSyncRun(runId, "ERROR", commits, pullRequests, issues, safeMessage(ex));
            throw ex;
        }
    }

    private void recordPullRequestEvents(ProjectGitHubRepository link, GitHubPullRequest pullRequest) {
        activityRepository.recordEvent(link, "PULL_REQUEST_OPENED",
                "pr:" + pullRequest.id() + ":opened", pullRequest.authorGithubId(),
                pullRequest.authorLogin(), pullRequest.createdAt(),
                "number=" + pullRequest.number() + ";title=" + pullRequest.title());
        if (pullRequest.merged() && pullRequest.mergedAt() != null) {
            activityRepository.recordEvent(link, "PULL_REQUEST_MERGED",
                    "pr:" + pullRequest.id() + ":merged", pullRequest.authorGithubId(),
                    pullRequest.authorLogin(), pullRequest.mergedAt(),
                    "number=" + pullRequest.number() + ";title=" + pullRequest.title());
        } else if (!"OPEN".equalsIgnoreCase(pullRequest.state()) && pullRequest.closedAt() != null) {
            activityRepository.recordEvent(link, "PULL_REQUEST_CLOSED",
                    "pr:" + pullRequest.id() + ":closed", pullRequest.authorGithubId(),
                    pullRequest.authorLogin(), pullRequest.closedAt(),
                    "number=" + pullRequest.number() + ";title=" + pullRequest.title());
        }
    }

    private void recordIssueEvents(ProjectGitHubRepository link, GitHubIssue issue) {
        activityRepository.recordEvent(link, "ISSUE_OPENED",
                "issue:" + issue.id() + ":opened", issue.authorGithubId(),
                issue.authorLogin(), issue.createdAt(),
                "number=" + issue.number() + ";title=" + issue.title());
        if (issue.closedAt() != null) {
            activityRepository.recordEvent(link, "ISSUE_CLOSED",
                    "issue:" + issue.id() + ":closed", issue.authorGithubId(),
                    issue.authorLogin(), issue.closedAt(),
                    "number=" + issue.number() + ";title=" + issue.title());
        }
    }

    private String resolveAccessToken(ProjectGitHubRepository link, boolean allowCurrentUserFallback) {
        try {
            return connectionService.requireAccessTokenForUser(link.getLinkedBy());
        } catch (ForbiddenException linkedUserUnavailable) {
            if (!allowCurrentUserFallback) {
                throw linkedUserUnavailable;
            }
            try {
                CurrentUser currentUser = currentUserService.getCurrentUser();
                if (!currentUser.id().equals(link.getLinkedBy())) {
                    return connectionService.requireAccessTokenForUser(currentUser.id());
                }
            } catch (RuntimeException ignored) {
                // Fall through to the original, actionable error.
            }
            throw linkedUserUnavailable;
        }
    }

    private String safeMessage(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return "GitHub activity synchronization failed.";
        }
        // Client errors are already written to avoid exposing tokens or response bodies.
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }

    public record SyncResult(boolean attempted, RuntimeException error, List<String> warnings) {
    }

    /** Small helper used by tests and diagnostics without exposing a service token. */
    public static Map<String, Long> topLanguages(Map<String, Long> languages, int limit) {
        Map<String, Long> sorted = new LinkedHashMap<>();
        languages.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(limit)
                .forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        return sorted;
    }
}

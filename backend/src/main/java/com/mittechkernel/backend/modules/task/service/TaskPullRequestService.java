package com.mittechkernel.backend.modules.task.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubProperties;
import com.mittechkernel.backend.common.github.GitHubPullRequest;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubActivityRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import com.mittechkernel.backend.modules.project.service.ProjectService;
import com.mittechkernel.backend.modules.task.dto.TaskPullRequestRequest;
import com.mittechkernel.backend.modules.task.dto.TaskPullRequestResponse;
import com.mittechkernel.backend.modules.task.dto.TaskResponse;
import com.mittechkernel.backend.modules.task.repository.TaskPullRequestRepository;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class TaskPullRequestService {

    private final TaskPullRequestRepository taskPullRequestRepository;
    private final TaskService taskService;
    private final ProjectService projectService;
    private final ProjectGitHubRepositoryRepository linkRepository;
    private final GitHubActivityRepository activityRepository;
    private final GitHubConnectionService connectionService;
    private final CurrentUserService currentUserService;
    private final GitHubClient gitHubClient;
    private final GitHubProperties gitHubProperties;

    public TaskPullRequestService(TaskPullRequestRepository taskPullRequestRepository,
                                  TaskService taskService,
                                  ProjectService projectService,
                                  ProjectGitHubRepositoryRepository linkRepository,
                                  GitHubActivityRepository activityRepository,
                                  GitHubConnectionService connectionService,
                                  CurrentUserService currentUserService,
                                  GitHubClient gitHubClient,
                                  GitHubProperties gitHubProperties) {
        this.taskPullRequestRepository = taskPullRequestRepository;
        this.taskService = taskService;
        this.projectService = projectService;
        this.linkRepository = linkRepository;
        this.activityRepository = activityRepository;
        this.connectionService = connectionService;
        this.currentUserService = currentUserService;
        this.gitHubClient = gitHubClient;
        this.gitHubProperties = gitHubProperties;
    }

    @Transactional
    public List<TaskPullRequestResponse> listForTask(Long taskId) {
        taskService.getTask(taskId);
        syncStale(taskId, false, true);
        return taskPullRequestRepository.findByTaskId(taskId);
    }

    @Transactional
    public List<TaskPullRequestResponse> syncForTask(Long taskId) {
        taskService.getTask(taskId);
        syncStale(taskId, true, false);
        return taskPullRequestRepository.findByTaskId(taskId);
    }

    @Transactional
    public TaskPullRequestResponse attach(Long taskId, TaskPullRequestRequest request) {
        TaskResponse task = taskService.getTask(taskId);
        if (request == null || request.githubRepoId() == null || request.number() == null) {
            throw new BadRequestException("A GitHub repository ID and pull request number are required");
        }
        if (task.projectId() == null) {
            throw new BadRequestException("Attach this task to a Kernel project before adding a pull request");
        }
        projectService.assertCanContributeToProject(task.projectId());

        ProjectGitHubRepository link = linkRepository
                .findByProjectIdAndGithubRepoIdAndUnlinkedAtIsNull(task.projectId(), request.githubRepoId())
                .orElseThrow(() -> new BadRequestException(
                        "The selected repository is not linked to this task's project"));

        CurrentUser currentUser = currentUserService.getCurrentUser();
        String accessToken = resolveToken(link, currentUser.id());
        GitHubPullRequest pullRequest = gitHubClient.getPullRequest(
                accessToken, link.getOwnerLogin(), link.getRepoName(), request.number());
        if (pullRequest == null || pullRequest.id() == null) {
            throw new BadRequestException("That pull request is not accessible in the linked repository");
        }

        Long pullRequestRowId = activityRepository.upsertPullRequest(link, pullRequest);
        if (taskPullRequestRepository.associationExists(taskId, pullRequest.id())) {
            throw new BadRequestException("That pull request is already attached to this task");
        }
        try {
            taskPullRequestRepository.attach(
                    taskId, task.projectId(), link.getId(), pullRequestRowId, currentUser.id());
        } catch (DataIntegrityViolationException conflict) {
            throw new BadRequestException("That pull request is already attached to this task");
        }
        return taskPullRequestRepository.findByTaskId(taskId).stream()
                .filter(item -> item.githubPrId().equals(pullRequest.id()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Task pull request", pullRequest.id()));
    }

    @Transactional
    public void detach(Long taskId, Long associationId) {
        TaskResponse task = taskService.getTask(taskId);
        if (task.projectId() != null) {
            projectService.assertCanContributeToProject(task.projectId());
        }
        if (taskPullRequestRepository.detach(taskId, associationId) != 1) {
            throw new ResourceNotFoundException("Task pull request", associationId);
        }
    }

    private void syncStale(Long taskId, boolean force, boolean swallowErrors) {
        RuntimeException firstError = null;
        long ttl = Math.max(30, gitHubProperties.getSyncTtlSeconds());
        for (TaskPullRequestRepository.SyncTarget target : taskPullRequestRepository.findSyncTargets(taskId)) {
            boolean stale = target.syncedAt() == null || target.syncedAt().plusSeconds(ttl).isBefore(Instant.now());
            if (!force && !stale) {
                continue;
            }
            try {
                ProjectGitHubRepository link = linkRepository.findById(target.repositoryLinkId()).orElse(null);
                if (link == null || !link.isActive()) {
                    continue;
                }
                CurrentUser currentUser = currentUserService.getCurrentUser();
                String accessToken = resolveToken(link, currentUser.id());
                GitHubPullRequest pullRequest = gitHubClient.getPullRequest(
                        accessToken, target.ownerLogin(), target.repoName(), target.number());
                if (pullRequest != null) {
                    activityRepository.upsertPullRequest(link, pullRequest);
                }
            } catch (RuntimeException ex) {
                if (firstError == null) {
                    firstError = ex;
                }
            }
        }
        if (firstError != null && !swallowErrors) {
            throw firstError;
        }
    }

    private String resolveToken(ProjectGitHubRepository link, Long currentUserId) {
        try {
            return connectionService.requireAccessTokenForUser(currentUserId);
        } catch (ForbiddenException currentUserUnavailable) {
            try {
                return connectionService.requireAccessTokenForUser(link.getLinkedBy());
            } catch (ForbiddenException linkedUserUnavailable) {
                throw new ForbiddenException(
                        "Connect GitHub or ask a connected project member to refresh pull requests.");
            }
        }
    }
}

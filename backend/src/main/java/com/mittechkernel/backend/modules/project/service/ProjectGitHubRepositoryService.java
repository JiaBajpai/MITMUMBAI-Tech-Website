package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubRepository;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.project.dto.GitHubRepositoryRequest;
import com.mittechkernel.backend.modules.project.dto.GitHubRepositoryResponse;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectGitHubRepositoryRepository;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ProjectGitHubRepositoryService {

    private final ProjectGitHubRepositoryRepository projectGitHubRepositoryRepository;
    private final CurrentUserService currentUserService;
    private final GitHubConnectionService gitHubConnectionService;
    private final GitHubClient gitHubClient;
    private final ProjectService projectService;

    public ProjectGitHubRepositoryService(ProjectGitHubRepositoryRepository projectGitHubRepositoryRepository,
                                         CurrentUserService currentUserService,
                                         GitHubConnectionService gitHubConnectionService,
                                         GitHubClient gitHubClient,
                                         ProjectService projectService) {
        this.projectGitHubRepositoryRepository = projectGitHubRepositoryRepository;
        this.currentUserService = currentUserService;
        this.gitHubConnectionService = gitHubConnectionService;
        this.gitHubClient = gitHubClient;
        this.projectService = projectService;
    }

    @Transactional(readOnly = true)
    public List<GitHubRepositoryResponse> listAccessibleRepositories() {
        CurrentUser currentUser = currentUserService.getCurrentUser();
        String accessToken = gitHubConnectionService.requireAccessTokenForUser(currentUser.id());
        List<GitHubRepository> repositories = gitHubClient.listAccessibleRepositories(accessToken);
        Map<Long, ProjectGitHubRepository> activeLinks = activeLinksByGitHubId(
                repositories.stream().map(GitHubRepository::id).filter(java.util.Objects::nonNull).toList());
        return repositories.stream()
                .map(repository -> GitHubRepositoryResponse.accessible(repository, activeLinks.get(repository.id())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<GitHubRepositoryResponse> listLinkedRepositories(Long projectId) {
        projectService.assertCanViewProject(projectId);
        return projectGitHubRepositoryRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId)
                .stream()
                .map(GitHubRepositoryResponse::from)
                .toList();
    }

    @Transactional
    public GitHubRepositoryResponse linkRepository(Long projectId, GitHubRepositoryRequest request) {
        if (request == null || request.githubRepoId() == null) {
            throw new BadRequestException("A GitHub repository ID is required");
        }

        projectService.assertCanManageProject(projectId);
        CurrentUser currentUser = currentUserService.getCurrentUser();

        if (projectGitHubRepositoryRepository.existsByProjectIdAndGithubRepoIdAndUnlinkedAtIsNull(
                projectId, request.githubRepoId())) {
            throw new BadRequestException("This GitHub repository is already linked to the project");
        }
        Optional<ProjectGitHubRepository> linkedElsewhere =
                projectGitHubRepositoryRepository.findByGithubRepoIdAndUnlinkedAtIsNull(request.githubRepoId());
        if (linkedElsewhere.isPresent()) {
            throw new BadRequestException("This GitHub repository is already linked to another project");
        }

        String accessToken = gitHubConnectionService.requireAccessTokenForUser(currentUser.id());
        GitHubRepository repository = gitHubClient.getRepository(accessToken, request.githubRepoId());
        if (repository == null || repository.id() == null || repository.fullName() == null) {
            throw new BadRequestException("The selected GitHub repository is not accessible to the connected GitHub account");
        }

        ProjectGitHubRepository linked = new ProjectGitHubRepository();
        linked.setProjectId(projectId);
        linked.setGithubRepoId(repository.id());
        linked.setOwnerLogin(repository.ownerLogin());
        linked.setRepoName(repository.name());
        linked.setFullName(repository.fullName());
        linked.setHtmlUrl(repository.htmlUrl());
        linked.setVisibility(repository.visibility());
        linked.setDefaultBranch(repository.defaultBranch());
        linked.setLanguage(repository.language());
        linked.setLinkedBy(currentUser.id());
        linked.setSyncStatus("NEVER");

        try {
            return GitHubRepositoryResponse.from(projectGitHubRepositoryRepository.save(linked));
        } catch (DataIntegrityViolationException conflict) {
            throw new BadRequestException("This GitHub repository is already linked to another project");
        }
    }

    /**
     * Legacy singular endpoint. It remains available for clients that have not yet
     * moved to the multi-repository endpoints, but refuses to guess when a project
     * has more than one active repository.
     */
    @Transactional(readOnly = true)
    public GitHubRepositoryResponse getLinkedRepository(Long projectId) {
        projectService.assertCanViewProject(projectId);
        List<ProjectGitHubRepository> linked =
                projectGitHubRepositoryRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        if (linked.isEmpty()) {
            throw new ResourceNotFoundException("Project GitHub repository", projectId);
        }
        return GitHubRepositoryResponse.from(linked.getFirst());
    }

    @Transactional(readOnly = true)
    public ProjectGitHubRepository requireLinkedRepositoryWithProjectAccess(Long projectId) {
        projectService.assertCanViewProject(projectId);
        List<ProjectGitHubRepository> linked =
                projectGitHubRepositoryRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        if (linked.isEmpty()) {
            throw new ResourceNotFoundException("Project GitHub repository", projectId);
        }
        return linked.getFirst();
    }

    @Transactional(readOnly = true)
    public List<ProjectGitHubRepository> requireLinkedRepositoriesWithProjectAccess(Long projectId) {
        projectService.assertCanViewProject(projectId);
        List<ProjectGitHubRepository> linked =
                projectGitHubRepositoryRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        if (linked.isEmpty()) {
            throw new ResourceNotFoundException("Project GitHub repository", projectId);
        }
        return linked;
    }

    @Transactional(readOnly = true)
    public ProjectGitHubRepository requireActiveRepository(Long projectId, Long linkId) {
        projectService.assertCanViewProject(projectId);
        return projectGitHubRepositoryRepository.findByIdAndProjectIdAndUnlinkedAtIsNull(linkId, projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Linked GitHub repository", linkId));
    }

    @Transactional
    public void unlinkRepository(Long projectId) {
        projectService.assertCanManageProject(projectId);
        List<ProjectGitHubRepository> linked =
                projectGitHubRepositoryRepository.findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(projectId);
        if (linked.isEmpty()) {
            throw new ResourceNotFoundException("Project GitHub repository", projectId);
        }
        if (linked.size() > 1) {
            throw new BadRequestException("This project has multiple repositories. Specify which linked repository to unlink.");
        }
        softUnlink(linked.getFirst());
    }

    @Transactional
    public void unlinkRepository(Long projectId, Long linkId) {
        projectService.assertCanManageProject(projectId);
        ProjectGitHubRepository linked = projectGitHubRepositoryRepository
                .findByIdAndProjectIdAndUnlinkedAtIsNull(linkId, projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Linked GitHub repository", linkId));
        softUnlink(linked);
    }

    private void softUnlink(ProjectGitHubRepository linked) {
        linked.setUnlinkedAt(Instant.now());
        linked.setUnlinkedBy(currentUserService.getCurrentUser().id());
        linked.setSyncStatus("UNLINKED");
        projectGitHubRepositoryRepository.save(linked);
    }

    private Map<Long, ProjectGitHubRepository> activeLinksByGitHubId(Collection<Long> githubRepoIds) {
        if (githubRepoIds.isEmpty()) {
            return Map.of();
        }
        return projectGitHubRepositoryRepository.findByGithubRepoIdInAndUnlinkedAtIsNull(githubRepoIds)
                .stream()
                .collect(Collectors.toMap(ProjectGitHubRepository::getGithubRepoId, Function.identity()));
    }
}

package com.mittechkernel.backend.modules.project.service;

import com.mittechkernel.backend.common.exception.BadRequestException;
import com.mittechkernel.backend.common.exception.ConflictException;
import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.common.exception.UpstreamServiceException;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.project.dto.GitHubContributionResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubContributionVerificationResponse;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import com.mittechkernel.backend.modules.project.repository.GitHubContributionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class GitHubContributionService {

    private final ProjectGitHubRepositoryService projectRepositoryService;
    private final GitHubContributionRepository contributionRepository;
    private final GitHubSyncService syncService;
    private final ProjectService projectService;
    private final CurrentUserService currentUserService;

    public GitHubContributionService(ProjectGitHubRepositoryService projectRepositoryService,
                                     GitHubContributionRepository contributionRepository,
                                     GitHubSyncService syncService,
                                     ProjectService projectService,
                                     CurrentUserService currentUserService) {
        this.projectRepositoryService = projectRepositoryService;
        this.contributionRepository = contributionRepository;
        this.syncService = syncService;
        this.projectService = projectService;
        this.currentUserService = currentUserService;
    }

    @Transactional
    public List<GitHubContributionResponse> syncAndList(Long projectId) {
        ProjectGitHubRepository repository = projectRepositoryService
                .requireLinkedRepositoryWithProjectAccess(projectId);
        long cached = contributionRepository.countByProjectId(projectId);
        if (!syncService.isFresh(repository)) {
            GitHubSyncService.SyncResult result = syncService.syncProject(projectId, false, "CONTRIBUTIONS");
            if (result.error() != null && cached == 0) {
                if (result.error() instanceof ForbiddenException forbidden) {
                    throw forbidden;
                }
                throw new UpstreamServiceException("GitHub commit retrieval failed");
            }
        }
        return contributionRepository.findByProjectId(projectId);
    }

    @Transactional
    public GitHubContributionResponse verify(Long projectId, Long contributionId, String reason) {
        projectService.assertCanVerifyContribution(projectId);
        GitHubContributionRepository.ContributionForVerification contribution =
                requireContribution(projectId, contributionId);
        validateContributionAuthor(projectId, contribution);

        if (isVerified(contribution)) {
            return response(contributionId);
        }

        Long verifierId = currentUserService.getCurrentUser().id();
        int updated = contributionRepository.markVerified(contributionId, verifierId);
        if (updated != 1) {
            GitHubContributionRepository.ContributionForVerification current =
                    requireContribution(projectId, contributionId);
            if (isVerified(current)) {
                return response(contributionId);
            }
            throw new ConflictException("The contribution changed while it was being verified. Refresh and try again.");
        }

        contributionRepository.recordDecision(contributionId, projectId, contribution.repositoryId(),
                contribution.sha(), "VERIFIED", blankToNull(reason), verifierId);
        return response(contributionId);
    }

    @Transactional
    public GitHubContributionResponse reject(Long projectId, Long contributionId, String reason) {
        projectService.assertCanVerifyContribution(projectId);
        if (reason == null || reason.isBlank()) {
            throw new BadRequestException("A rejection reason is required");
        }
        String rejectionReason = reason.trim();
        if (rejectionReason.length() > 2000) {
            throw new BadRequestException("Rejection reason must be at most 2000 characters");
        }

        GitHubContributionRepository.ContributionForVerification contribution =
                requireContribution(projectId, contributionId);
        if (isVerified(contribution)) {
            throw new ConflictException("A verified contribution cannot be rejected");
        }
        if ("REJECTED".equals(contribution.status())) {
            return response(contributionId);
        }

        Long verifierId = currentUserService.getCurrentUser().id();
        int updated = contributionRepository.markRejected(contributionId, verifierId, rejectionReason);
        if (updated != 1) {
            GitHubContributionRepository.ContributionForVerification current =
                    requireContribution(projectId, contributionId);
            if ("REJECTED".equals(current.status())) {
                return response(contributionId);
            }
            if (isVerified(current)) {
                throw new ConflictException("A verified contribution cannot be rejected");
            }
            throw new ConflictException("The contribution changed while it was being rejected. Refresh and try again.");
        }

        contributionRepository.recordDecision(contributionId, projectId, contribution.repositoryId(),
                contribution.sha(), "REJECTED", rejectionReason, verifierId);
        return response(contributionId);
    }

    @Transactional(readOnly = true)
    public List<GitHubContributionVerificationResponse> history(Long projectId, Long contributionId) {
        projectService.assertCanViewProject(projectId);
        GitHubContributionRepository.ContributionForVerification contribution =
                requireContribution(projectId, contributionId);
        return contributionRepository.findDecisionHistory(contribution.id());
    }

    private GitHubContributionRepository.ContributionForVerification requireContribution(
            Long projectId, Long contributionId) {
        List<ProjectGitHubRepository> linked = projectRepositoryService
                .requireLinkedRepositoriesWithProjectAccess(projectId);
        GitHubContributionRepository.ContributionForVerification contribution = contributionRepository
                .findForVerification(contributionId)
                .orElseThrow(() -> new ResourceNotFoundException("GitHub contribution", contributionId));
        boolean belongsToActiveLink = linked.stream()
                .anyMatch(link -> link.getId().equals(contribution.repositoryId()));
        if (!projectId.equals(contribution.projectId()) || !belongsToActiveLink) {
            throw new BadRequestException("Contribution does not belong to this project's linked repository");
        }
        return contribution;
    }

    private boolean isVerified(GitHubContributionRepository.ContributionForVerification contribution) {
        return contribution.verified() || "VERIFIED".equals(contribution.status());
    }

    private GitHubContributionResponse response(Long contributionId) {
        return contributionRepository.findById(contributionId)
                .orElseThrow(() -> new ResourceNotFoundException("GitHub contribution", contributionId));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public void validateContributionAuthor(Long projectId,
            GitHubContributionRepository.ContributionForVerification contribution) {
        if (contribution.userId() == null || contribution.githubAuthorId() == null
                || !contributionRepository.identityMatches(contribution.githubAuthorId(), contribution.userId())) {
            throw new BadRequestException("Contribution author is not linked to a Kernel user by GitHub ID");
        }
        projectService.assertUserProgramMatchesProject(projectId, contribution.userId());
        if (!contribution.sha().matches("[0-9a-f]{40}")) {
            throw new BadRequestException("Contribution has an invalid commit SHA");
        }
        if (!contributionRepository.isActiveMember(projectId, contribution.userId())) {
            throw new ForbiddenException("Contribution author must be an active project member");
        }
    }
}

package com.mittechkernel.backend.modules.project.repository;

import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProjectGitHubRepositoryRepository extends JpaRepository<ProjectGitHubRepository, Long> {

    List<ProjectGitHubRepository> findByProjectIdAndUnlinkedAtIsNullOrderByLinkedAtAsc(Long projectId);

    Optional<ProjectGitHubRepository> findByIdAndProjectIdAndUnlinkedAtIsNull(Long id, Long projectId);

    Optional<ProjectGitHubRepository> findByProjectIdAndGithubRepoIdAndUnlinkedAtIsNull(Long projectId, Long githubRepoId);

    Optional<ProjectGitHubRepository> findByGithubRepoIdAndUnlinkedAtIsNull(Long githubRepoId);

    List<ProjectGitHubRepository> findByGithubRepoIdInAndUnlinkedAtIsNull(Collection<Long> githubRepoIds);

    List<ProjectGitHubRepository> findByUnlinkedAtIsNullOrderByLastSyncedAtAsc();

    boolean existsByProjectIdAndGithubRepoIdAndUnlinkedAtIsNull(Long projectId, Long githubRepoId);
}

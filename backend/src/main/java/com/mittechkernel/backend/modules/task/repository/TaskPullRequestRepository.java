package com.mittechkernel.backend.modules.task.repository;

import com.mittechkernel.backend.modules.task.dto.TaskPullRequestResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class TaskPullRequestRepository {

    private final JdbcTemplate jdbcTemplate;

    public TaskPullRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean associationExists(Long taskId, Long githubPrId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM task_pull_requests tpr
                    JOIN github_pull_requests p ON p.id = tpr.github_pull_request_id
                    WHERE tpr.task_id = ? AND p.github_pr_id = ?
                )
                """, Boolean.class, taskId, githubPrId));
    }

    public Long attach(Long taskId, Long projectId, Long repositoryLinkId, Long githubPrId, Long attachedBy) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO task_pull_requests (
                    task_id, project_id, project_github_repository_id, github_pull_request_id,
                    attached_by, attached_at
                ) VALUES (?, ?, ?, ?, ?, now())
                RETURNING id
                """, Long.class, taskId, projectId, repositoryLinkId, githubPrId, attachedBy);
    }

    public List<TaskPullRequestResponse> findByTaskId(Long taskId) {
        return jdbcTemplate.query("""
                SELECT tpr.id AS association_id, tpr.task_id, tpr.project_id,
                       tpr.project_github_repository_id, r.github_repo_id, r.full_name,
                       p.github_pr_id, p.pr_number, p.title, p.author_login, p.html_url,
                       p.state, p.draft, p.merged, p.created_at_github, p.merged_at, p.closed_at,
                       tpr.attached_at, tpr.attached_by, p.synced_at
                FROM task_pull_requests tpr
                JOIN project_github_repositories r ON r.id = tpr.project_github_repository_id
                JOIN github_pull_requests p ON p.id = tpr.github_pull_request_id
                WHERE tpr.task_id = ?
                ORDER BY p.created_at_github DESC, tpr.id DESC
                """, (rs, rowNum) -> new TaskPullRequestResponse(
                rs.getLong("association_id"), rs.getLong("task_id"), rs.getLong("project_id"),
                rs.getLong("project_github_repository_id"), rs.getLong("github_repo_id"),
                rs.getString("full_name"), rs.getLong("github_pr_id"), rs.getInt("pr_number"),
                rs.getString("title"), rs.getString("author_login"), rs.getString("html_url"),
                rs.getString("state"), rs.getBoolean("draft"), rs.getBoolean("merged"),
                instant(rs, "created_at_github"), instant(rs, "merged_at"), instant(rs, "closed_at"),
                instant(rs, "attached_at"), rs.getLong("attached_by")), taskId);
    }

    public List<SyncTarget> findSyncTargets(Long taskId) {
        return jdbcTemplate.query("""
                SELECT tpr.id AS association_id, tpr.project_github_repository_id, tpr.project_id,
                       r.owner_login, r.repo_name, p.github_pr_id, p.pr_number, p.synced_at
                FROM task_pull_requests tpr
                JOIN project_github_repositories r ON r.id = tpr.project_github_repository_id
                JOIN github_pull_requests p ON p.id = tpr.github_pull_request_id
                WHERE tpr.task_id = ? AND r.unlinked_at IS NULL
                """, (rs, rowNum) -> new SyncTarget(
                rs.getLong("association_id"), rs.getLong("project_github_repository_id"),
                rs.getLong("project_id"), rs.getString("owner_login"), rs.getString("repo_name"),
                rs.getLong("github_pr_id"), rs.getInt("pr_number"), instant(rs, "synced_at")), taskId);
    }

    public Optional<TaskPullRequestResponse> findByIdAndTask(Long associationId, Long taskId) {
        return findByTaskId(taskId).stream()
                .filter(item -> item.associationId().equals(associationId))
                .findFirst();
    }

    public int detach(Long taskId, Long associationId) {
        return jdbcTemplate.update("DELETE FROM task_pull_requests WHERE id = ? AND task_id = ?",
                associationId, taskId);
    }

    public record SyncTarget(Long associationId, Long repositoryLinkId, Long projectId, String ownerLogin,
                             String repoName, Long githubPrId, int number, Instant syncedAt) {
    }

    private Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}

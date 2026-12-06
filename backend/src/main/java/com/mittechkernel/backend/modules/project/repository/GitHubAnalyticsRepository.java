package com.mittechkernel.backend.modules.project.repository;

import com.mittechkernel.backend.modules.project.dto.GitHubAnalyticsResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
public class GitHubAnalyticsRepository {

    private final JdbcTemplate jdbcTemplate;

    public GitHubAnalyticsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public GitHubAnalyticsResponse.Totals totals(Long projectId, Instant from) {
        Timestamp fromTs = Timestamp.from(from);
        Long commits = scalar("""
                SELECT count(*) FROM github_contributions c
                JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                WHERE c.project_id = ? AND r.unlinked_at IS NULL AND c.committed_at >= ?
                """, projectId, fromTs);
        Long opened = scalar("""
                SELECT count(*) FROM github_pull_requests p
                JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                WHERE p.project_id = ? AND r.unlinked_at IS NULL AND p.created_at_github >= ?
                """, projectId, fromTs);
        Long merged = scalar("""
                SELECT count(*) FROM github_pull_requests p
                JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                WHERE p.project_id = ? AND r.unlinked_at IS NULL AND p.merged_at >= ?
                """, projectId, fromTs);
        Long issuesOpened = scalar("""
                SELECT count(*) FROM github_issues i
                JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                WHERE i.project_id = ? AND r.unlinked_at IS NULL AND i.created_at_github >= ?
                """, projectId, fromTs);
        Long issuesClosed = scalar("""
                SELECT count(*) FROM github_issues i
                JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                WHERE i.project_id = ? AND r.unlinked_at IS NULL AND i.closed_at >= ?
                """, projectId, fromTs);

        List<ActorCounts> actors = jdbcTemplate.query("""
                WITH actors AS (
                    SELECT c.github_author_id AS github_id
                    FROM github_contributions c
                    JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                    WHERE c.project_id = ? AND r.unlinked_at IS NULL AND c.committed_at >= ?
                      AND c.github_author_id IS NOT NULL
                    UNION
                    SELECT p.author_github_id FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    WHERE p.project_id = ? AND r.unlinked_at IS NULL AND p.created_at_github >= ?
                      AND p.author_github_id IS NOT NULL
                    UNION
                    SELECT i.author_github_id FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    WHERE i.project_id = ? AND r.unlinked_at IS NULL AND i.created_at_github >= ?
                      AND i.author_github_id IS NOT NULL
                )
                SELECT a.github_id, g.user_id
                FROM actors a LEFT JOIN github_identities g ON g.github_user_id = a.github_id
                """, (rs, rowNum) -> new ActorCounts(
                rs.getLong("github_id"), rs.getObject("user_id", Long.class)),
                projectId, fromTs, projectId, fromTs, projectId, fromTs);

        long active = actors.size();
        long mapped = actors.stream().filter(actor -> actor.kernelUserId() != null).count();
        return new GitHubAnalyticsResponse.Totals(
                value(commits), value(opened), value(merged), value(issuesOpened), value(issuesClosed),
                active, mapped, active - mapped);
    }

    public List<GitHubAnalyticsResponse.ContributorBreakdown> contributors(Long projectId, Instant from, int limit) {
        Timestamp fromTs = Timestamp.from(from);
        return jdbcTemplate.query("""
                SELECT actor_user_id, MAX(login) AS login,
                       SUM(commits) AS commits, SUM(pr_opened) AS pr_opened,
                       SUM(pr_merged) AS pr_merged, SUM(issues_opened) AS issues_opened,
                       SUM(issues_closed) AS issues_closed
                FROM (
                    SELECT c.user_id AS actor_user_id, c.github_author_login AS login,
                           1::bigint AS commits, 0::bigint AS pr_opened, 0::bigint AS pr_merged,
                           0::bigint AS issues_opened, 0::bigint AS issues_closed
                    FROM github_contributions c
                    JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                    WHERE c.project_id = ? AND r.unlinked_at IS NULL
                      AND c.committed_at >= ? AND c.user_id IS NOT NULL
                    UNION ALL
                    SELECT g.user_id, p.author_login, 0, 1, 0, 0, 0
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = p.author_github_id
                    WHERE p.project_id = ? AND r.unlinked_at IS NULL
                      AND p.created_at_github >= ? AND g.user_id IS NOT NULL
                    UNION ALL
                    SELECT g.user_id, p.author_login, 0, 0, 1, 0, 0
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = p.author_github_id
                    WHERE p.project_id = ? AND r.unlinked_at IS NULL
                      AND p.merged_at >= ? AND g.user_id IS NOT NULL
                    UNION ALL
                    SELECT g.user_id, i.author_login, 0, 0, 0, 1, 0
                    FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = i.author_github_id
                    WHERE i.project_id = ? AND r.unlinked_at IS NULL
                      AND i.created_at_github >= ? AND g.user_id IS NOT NULL
                    UNION ALL
                    SELECT g.user_id, i.author_login, 0, 0, 0, 0, 1
                    FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = i.author_github_id
                    WHERE i.project_id = ? AND r.unlinked_at IS NULL
                      AND i.closed_at >= ? AND g.user_id IS NOT NULL
                ) activity
                GROUP BY actor_user_id
                ORDER BY SUM(commits) + SUM(pr_merged) + SUM(pr_opened) + SUM(issues_opened) DESC, actor_user_id ASC
                LIMIT ?
                """, (rs, rowNum) -> new GitHubAnalyticsResponse.ContributorBreakdown(
                rs.getLong("actor_user_id"), rs.getString("login"), rs.getLong("commits"),
                rs.getLong("pr_opened"), rs.getLong("pr_merged"),
                rs.getLong("issues_opened"), rs.getLong("issues_closed")),
                projectId, fromTs, projectId, fromTs, projectId, fromTs,
                projectId, fromTs, projectId, fromTs, limit);
    }

    public List<GitHubAnalyticsResponse.RepositoryBreakdown> repositories(Long projectId, Instant from) {
        Timestamp fromTs = Timestamp.from(from);
        return jdbcTemplate.query("""
                SELECT r.id, r.github_repo_id, r.full_name,
                       (SELECT count(*) FROM github_contributions c
                        WHERE c.project_github_repository_id = r.id AND c.committed_at >= ?) AS commits,
                       (SELECT count(*) FROM github_pull_requests p
                        WHERE p.project_github_repository_id = r.id AND p.created_at_github >= ?) AS pr_opened,
                       (SELECT count(*) FROM github_pull_requests p
                        WHERE p.project_github_repository_id = r.id AND p.merged_at >= ?) AS pr_merged,
                       (SELECT count(*) FROM github_issues i
                        WHERE i.project_github_repository_id = r.id AND i.created_at_github >= ?) AS issues_opened,
                       (SELECT count(*) FROM github_issues i
                        WHERE i.project_github_repository_id = r.id AND i.closed_at >= ?) AS issues_closed
                FROM project_github_repositories r
                WHERE r.project_id = ? AND r.unlinked_at IS NULL
                ORDER BY r.full_name ASC
                """, (rs, rowNum) -> new GitHubAnalyticsResponse.RepositoryBreakdown(
                rs.getLong("id"), rs.getLong("github_repo_id"), rs.getString("full_name"),
                rs.getLong("commits"), rs.getLong("pr_opened"), rs.getLong("pr_merged"),
                rs.getLong("issues_opened"), rs.getLong("issues_closed")),
                fromTs, fromTs, fromTs, fromTs, fromTs, projectId);
    }

    public List<GitHubAnalyticsResponse.RecentActivity> recentActivity(Long projectId, Instant from, int limit) {
        Timestamp fromTs = Timestamp.from(from);
        return jdbcTemplate.query("""
                SELECT * FROM (
                    SELECT 'PULL_REQUEST_OPENED' AS type, p.github_pr_id::text AS external_id,
                           p.title, p.html_url AS url, p.created_at_github AS occurred_at,
                           p.author_login, g.user_id AS kernel_user_id, r.full_name AS repository_full_name
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = p.author_github_id
                    WHERE p.project_id = ? AND r.unlinked_at IS NULL
                    UNION ALL
                    SELECT 'PULL_REQUEST_MERGED', p.github_pr_id::text, p.title, p.html_url,
                           p.merged_at, p.author_login, g.user_id, r.full_name
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = p.author_github_id
                    WHERE p.project_id = ? AND r.unlinked_at IS NULL AND p.merged_at IS NOT NULL
                    UNION ALL
                    SELECT 'ISSUE_OPENED', i.github_issue_id::text, i.title, i.html_url,
                           i.created_at_github, i.author_login, g.user_id, r.full_name
                    FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = i.author_github_id
                    WHERE i.project_id = ? AND r.unlinked_at IS NULL
                    UNION ALL
                    SELECT 'ISSUE_CLOSED', i.github_issue_id::text, i.title, i.html_url,
                           i.closed_at, i.author_login, g.user_id, r.full_name
                    FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    LEFT JOIN github_identities g ON g.github_user_id = i.author_github_id
                    WHERE i.project_id = ? AND r.unlinked_at IS NULL AND i.closed_at IS NOT NULL
                ) activity
                WHERE occurred_at >= ?
                ORDER BY occurred_at DESC
                LIMIT ?
                """, (rs, rowNum) -> new GitHubAnalyticsResponse.RecentActivity(
                rs.getString("type"), rs.getString("external_id"), rs.getString("title"),
                rs.getString("url"), rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("author_login"), rs.getObject("kernel_user_id", Long.class),
                rs.getString("repository_full_name")),
                projectId, projectId, projectId, projectId, fromTs, limit);
    }

    private Long scalar(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Long.class, args);
    }

    private long value(Long value) {
        return value == null ? 0 : value;
    }

    private record ActorCounts(Long githubId, Long kernelUserId) {
    }
}

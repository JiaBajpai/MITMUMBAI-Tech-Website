package com.mittechkernel.backend.modules.project.repository;

import com.mittechkernel.backend.common.github.GitHubContributor;
import com.mittechkernel.backend.common.github.GitHubIssue;
import com.mittechkernel.backend.common.github.GitHubPullRequest;
import com.mittechkernel.backend.modules.project.dto.GitHubContributorResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubIssueResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubLanguageResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubPullRequestResponse;
import com.mittechkernel.backend.modules.project.entity.ProjectGitHubRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class GitHubActivityRepository {

    private final JdbcTemplate jdbcTemplate;

    public GitHubActivityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Long upsertPullRequest(ProjectGitHubRepository link, GitHubPullRequest pullRequest) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO github_pull_requests (
                    github_pr_id, project_id, project_github_repository_id, pr_number, title,
                    author_login, author_github_id, html_url, state, draft, merged,
                    created_at_github, updated_at_github, merged_at, closed_at, synced_at,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now(), now())
                ON CONFLICT (project_github_repository_id, github_pr_id) DO UPDATE SET
                    title = EXCLUDED.title,
                    author_login = EXCLUDED.author_login,
                    author_github_id = EXCLUDED.author_github_id,
                    html_url = EXCLUDED.html_url,
                    state = EXCLUDED.state,
                    draft = EXCLUDED.draft,
                    merged = EXCLUDED.merged,
                    updated_at_github = EXCLUDED.updated_at_github,
                    merged_at = EXCLUDED.merged_at,
                    closed_at = EXCLUDED.closed_at,
                    synced_at = now(),
                    updated_at = now()
                RETURNING id
                """, Long.class,
                pullRequest.id(), link.getProjectId(), link.getId(), pullRequest.number(), pullRequest.title(),
                pullRequest.authorLogin(), pullRequest.authorGithubId(), pullRequest.htmlUrl(),
                pullRequest.state(), pullRequest.draft(), pullRequest.merged(),
                Timestamp.from(pullRequest.createdAt()),
                timestamp(pullRequest.updatedAt()), timestamp(pullRequest.mergedAt()), timestamp(pullRequest.closedAt()));
    }

    public Long upsertIssue(ProjectGitHubRepository link, GitHubIssue issue) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO github_issues (
                    github_issue_id, project_id, project_github_repository_id, issue_number, title,
                    author_login, author_github_id, html_url, state, created_at_github,
                    updated_at_github, closed_at, synced_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now(), now())
                ON CONFLICT (project_github_repository_id, github_issue_id) DO UPDATE SET
                    title = EXCLUDED.title,
                    author_login = EXCLUDED.author_login,
                    author_github_id = EXCLUDED.author_github_id,
                    html_url = EXCLUDED.html_url,
                    state = EXCLUDED.state,
                    updated_at_github = EXCLUDED.updated_at_github,
                    closed_at = EXCLUDED.closed_at,
                    synced_at = now(),
                    updated_at = now()
                RETURNING id
                """, Long.class,
                issue.id(), link.getProjectId(), link.getId(), issue.number(), issue.title(),
                issue.authorLogin(), issue.authorGithubId(), issue.htmlUrl(), issue.state(),
                Timestamp.from(issue.createdAt()), timestamp(issue.updatedAt()), timestamp(issue.closedAt()));
    }

    public void replaceContributors(ProjectGitHubRepository link, List<GitHubContributor> contributors) {
        jdbcTemplate.update("DELETE FROM github_repository_contributors WHERE project_github_repository_id = ?",
                link.getId());
        for (GitHubContributor contributor : contributors) {
            jdbcTemplate.update("""
                    INSERT INTO github_repository_contributors (
                        project_id, project_github_repository_id, github_user_id, login,
                        avatar_url, contributions, synced_at
                    ) VALUES (?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (project_github_repository_id, github_user_id) DO UPDATE SET
                        login = EXCLUDED.login,
                        avatar_url = EXCLUDED.avatar_url,
                        contributions = EXCLUDED.contributions,
                        synced_at = now()
                    """, link.getProjectId(), link.getId(), contributor.githubUserId(), contributor.login(),
                    contributor.avatarUrl(), contributor.contributions());
        }
    }

    public void replaceLanguages(ProjectGitHubRepository link, Map<String, Long> languages) {
        jdbcTemplate.update("DELETE FROM github_repository_languages WHERE project_github_repository_id = ?",
                link.getId());
        languages.forEach((language, bytes) -> jdbcTemplate.update("""
                INSERT INTO github_repository_languages (
                    project_id, project_github_repository_id, language, bytes, synced_at
                ) VALUES (?, ?, ?, ?, now())
                ON CONFLICT (project_github_repository_id, language) DO UPDATE SET
                    bytes = EXCLUDED.bytes,
                    synced_at = now()
                """, link.getProjectId(), link.getId(), language, bytes));
    }

    public void recordEvent(ProjectGitHubRepository link, String eventType, String externalId,
                            Long actorGithubId, String actorLogin, Instant occurredAt, String metadata) {
        Long kernelUserId = resolveKernelUser(actorGithubId);
        jdbcTemplate.update("""
                INSERT INTO github_activity_events (
                    project_id, project_github_repository_id, event_type, external_id,
                    github_actor_id, github_actor_login, kernel_user_id, occurred_at, metadata, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (project_github_repository_id, event_type, external_id) DO UPDATE SET
                    kernel_user_id = COALESCE(github_activity_events.kernel_user_id, EXCLUDED.kernel_user_id),
                    github_actor_login = EXCLUDED.github_actor_login
                """, link.getProjectId(), link.getId(), eventType, externalId,
                actorGithubId, actorLogin, kernelUserId, Timestamp.from(occurredAt), metadata);
    }

    public Long startSyncRun(ProjectGitHubRepository link, String triggerSource) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO github_sync_runs (
                    project_id, project_github_repository_id, started_at, status, trigger_source
                ) VALUES (?, ?, now(), 'RUNNING', ?)
                RETURNING id
                """, Long.class, link.getProjectId(), link.getId(), triggerSource);
    }

    public void finishSyncRun(Long runId, String status, int commits, int pullRequests, int issues,
                              String errorMessage) {
        jdbcTemplate.update("""
                UPDATE github_sync_runs
                SET finished_at = now(), status = ?, commits_synced = ?, pull_requests_synced = ?,
                    issues_synced = ?, error_message = ?
                WHERE id = ?
                """, status, commits, pullRequests, issues, truncate(errorMessage), runId);
    }

    public List<GitHubPullRequestResponse> findPullRequests(Long projectId, Instant from, int limit) {
        String source = """
                SELECT p.id, p.github_pr_id, p.pr_number, p.title, p.author_login, p.author_github_id,
                       p.html_url, p.state, p.draft, p.merged, p.created_at_github, p.updated_at_github,
                       p.merged_at, p.closed_at, r.id AS repository_id, r.github_repo_id, r.full_name,
                       i.user_id AS kernel_user_id
                FROM github_pull_requests p
                JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                LEFT JOIN github_identities i ON i.github_user_id = p.author_github_id
                WHERE p.project_id = ? AND r.unlinked_at IS NULL
                """;
        if (from != null) {
            source += " AND p.created_at_github >= ?";
        }
        source += " ORDER BY p.created_at_github DESC, p.id DESC LIMIT ?";
        Object[] args = from == null
                ? new Object[]{projectId, limit}
                : new Object[]{projectId, Timestamp.from(from), limit};
        return jdbcTemplate.query(source, this::mapPullRequest, args);
    }

    public Optional<GitHubPullRequestResponse> findPullRequest(Long projectId, Long githubPrId) {
        List<GitHubPullRequestResponse> matches = jdbcTemplate.query("""
                SELECT p.id, p.github_pr_id, p.pr_number, p.title, p.author_login, p.author_github_id,
                       p.html_url, p.state, p.draft, p.merged, p.created_at_github, p.updated_at_github,
                       p.merged_at, p.closed_at, r.id AS repository_id, r.github_repo_id, r.full_name,
                       i.user_id AS kernel_user_id
                FROM github_pull_requests p
                JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                LEFT JOIN github_identities i ON i.github_user_id = p.author_github_id
                WHERE p.project_id = ? AND p.github_pr_id = ?
                """, this::mapPullRequest, projectId, githubPrId);
        return matches.stream().findFirst();
    }

    public List<GitHubIssueResponse> findIssues(Long projectId, Instant from, int limit) {
        String source = """
                SELECT i.id, i.github_issue_id, i.issue_number, i.title, i.author_login, i.author_github_id,
                       i.html_url, i.state, i.created_at_github, i.updated_at_github, i.closed_at,
                       r.id AS repository_id, r.github_repo_id, r.full_name,
                       g.user_id AS kernel_user_id
                FROM github_issues i
                JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                LEFT JOIN github_identities g ON g.github_user_id = i.author_github_id
                WHERE i.project_id = ? AND r.unlinked_at IS NULL
                """;
        if (from != null) {
            source += " AND i.created_at_github >= ?";
        }
        source += " ORDER BY i.created_at_github DESC, i.id DESC LIMIT ?";
        Object[] args = from == null
                ? new Object[]{projectId, limit}
                : new Object[]{projectId, Timestamp.from(from), limit};
        return jdbcTemplate.query(source, this::mapIssue, args);
    }

    public List<GitHubContributorResponse> findContributors(Long projectId, int limit) {
        return jdbcTemplate.query("""
                SELECT c.github_user_id, MAX(c.login) AS login, MAX(c.avatar_url) AS avatar_url,
                       SUM(c.contributions)::int AS contributions, g.user_id AS kernel_user_id
                FROM github_repository_contributors c
                JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                LEFT JOIN github_identities g ON g.github_user_id = c.github_user_id
                WHERE c.project_id = ? AND r.unlinked_at IS NULL
                GROUP BY c.github_user_id, g.user_id
                ORDER BY contributions DESC, login ASC
                LIMIT ?
                """, (rs, rowNum) -> new GitHubContributorResponse(
                rs.getLong("github_user_id"), rs.getString("login"), rs.getString("avatar_url"),
                rs.getInt("contributions"), rs.getObject("kernel_user_id", Long.class)), projectId, limit);
    }

    public List<GitHubLanguageResponse> findLanguages(Long projectId, int limit) {
        return jdbcTemplate.query("""
                SELECT l.language AS language, SUM(l.bytes) AS bytes
                FROM github_repository_languages l
                JOIN project_github_repositories r ON r.id = l.project_github_repository_id
                WHERE l.project_id = ? AND r.unlinked_at IS NULL
                GROUP BY l.language
                ORDER BY bytes DESC, language ASC
                LIMIT ?
                """, (rs, rowNum) -> new GitHubLanguageResponse(rs.getString("language"), rs.getLong("bytes")),
                projectId, limit);
    }

    public Long resolveKernelUser(Long githubUserId) {
        if (githubUserId == null) {
            return null;
        }
        return jdbcTemplate.query("SELECT user_id FROM github_identities WHERE github_user_id = ?",
                rs -> rs.next() ? rs.getLong("user_id") : null, githubUserId);
    }

    private GitHubPullRequestResponse mapPullRequest(ResultSet rs, int rowNum) throws SQLException {
        return new GitHubPullRequestResponse(
                rs.getLong("id"), rs.getLong("github_pr_id"), rs.getInt("pr_number"), rs.getString("title"),
                rs.getString("author_login"), rs.getObject("author_github_id", Long.class),
                rs.getString("html_url"), rs.getString("state"), rs.getBoolean("draft"), rs.getBoolean("merged"),
                instant(rs, "created_at_github"), instant(rs, "updated_at_github"),
                instant(rs, "merged_at"), instant(rs, "closed_at"),
                rs.getLong("repository_id"), rs.getLong("github_repo_id"), rs.getString("full_name"),
                rs.getObject("kernel_user_id", Long.class));
    }

    private GitHubIssueResponse mapIssue(ResultSet rs, int rowNum) throws SQLException {
        return new GitHubIssueResponse(
                rs.getLong("id"), rs.getLong("github_issue_id"), rs.getInt("issue_number"), rs.getString("title"),
                rs.getString("author_login"), rs.getObject("author_github_id", Long.class),
                rs.getString("html_url"), rs.getString("state"),
                instant(rs, "created_at_github"), instant(rs, "updated_at_github"), instant(rs, "closed_at"),
                rs.getLong("repository_id"), rs.getLong("github_repo_id"), rs.getString("full_name"),
                rs.getObject("kernel_user_id", Long.class));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}

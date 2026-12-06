package com.mittechkernel.backend.modules.user.service;

import com.mittechkernel.backend.common.exception.ForbiddenException;
import com.mittechkernel.backend.common.security.CurrentUser;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.user.dto.GitHubMemberProfileResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Service
public class MemberGitHubProfileService {

    private final JdbcTemplate jdbcTemplate;
    private final CurrentUserService currentUserService;

    public MemberGitHubProfileService(JdbcTemplate jdbcTemplate, CurrentUserService currentUserService) {
        this.jdbcTemplate = jdbcTemplate;
        this.currentUserService = currentUserService;
    }

    @Transactional(readOnly = true)
    public GitHubMemberProfileResponse getMyProfile() {
        return profileFor(currentUserService.getCurrentUser().id());
    }

    @Transactional(readOnly = true)
    public GitHubMemberProfileResponse getProfile(Long userId) {
        CurrentUser currentUser = currentUserService.getCurrentUser();
        if (!currentUser.id().equals(userId) && !isPrivileged(currentUser)) {
            throw new ForbiddenException("You do not have permission to view another member's GitHub activity");
        }
        return profileFor(userId);
    }

    private GitHubMemberProfileResponse profileFor(Long userId) {
        Identity identity = jdbcTemplate.query("""
                SELECT github_user_id, github_login FROM github_identities WHERE user_id = ?
                """, rs -> rs.next()
                ? new Identity(rs.getLong("github_user_id"), rs.getString("github_login"))
                : null, userId);

        if (identity == null) {
            return new GitHubMemberProfileResponse(
                    userId, false, null, null, null, 0, 0, List.of(), List.of());
        }

        long total = count("""
                SELECT count(*) FROM github_contributions c
                JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                WHERE c.user_id = ? AND r.unlinked_at IS NULL
                """, userId);
        long verified = count("""
                SELECT count(*) FROM github_contributions c
                JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                WHERE c.user_id = ? AND r.unlinked_at IS NULL AND c.verified = true
                """, userId);

        List<GitHubMemberProfileResponse.ProjectContribution> projects = jdbcTemplate.query("""
                SELECT p.id, p.name, p.status, count(c.id) AS contributions,
                       count(c.id) FILTER (WHERE c.verified = true) AS verified_contributions
                FROM github_contributions c
                JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                JOIN projects p ON p.id = c.project_id
                WHERE c.user_id = ? AND r.unlinked_at IS NULL
                GROUP BY p.id, p.name, p.status
                ORDER BY contributions DESC, p.name ASC
                """, (rs, rowNum) -> new GitHubMemberProfileResponse.ProjectContribution(
                rs.getLong("id"), rs.getString("name"), rs.getString("status"),
                rs.getLong("contributions"), rs.getLong("verified_contributions")), userId);

        List<GitHubMemberProfileResponse.RecentActivity> recent = jdbcTemplate.query("""
                SELECT * FROM (
                    SELECT 'COMMIT' AS type, c.commit_message AS title, c.commit_url AS url,
                           c.committed_at AS occurred_at, r.full_name AS repository_full_name,
                           c.project_id
                    FROM github_contributions c
                    JOIN project_github_repositories r ON r.id = c.project_github_repository_id
                    WHERE c.user_id = ? AND r.unlinked_at IS NULL
                    UNION ALL
                    SELECT 'PULL_REQUEST', p.title, p.html_url, p.created_at_github, r.full_name, p.project_id
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    WHERE p.author_github_id = ? AND r.unlinked_at IS NULL
                    UNION ALL
                    SELECT 'PULL_REQUEST_MERGED', p.title, p.html_url, p.merged_at, r.full_name, p.project_id
                    FROM github_pull_requests p
                    JOIN project_github_repositories r ON r.id = p.project_github_repository_id
                    WHERE p.author_github_id = ? AND r.unlinked_at IS NULL AND p.merged_at IS NOT NULL
                    UNION ALL
                    SELECT 'ISSUE', i.title, i.html_url, i.created_at_github, r.full_name, i.project_id
                    FROM github_issues i
                    JOIN project_github_repositories r ON r.id = i.project_github_repository_id
                    WHERE i.author_github_id = ? AND r.unlinked_at IS NULL
                ) activity
                ORDER BY occurred_at DESC
                LIMIT 20
                """, (rs, rowNum) -> new GitHubMemberProfileResponse.RecentActivity(
                rs.getString("type"), rs.getString("title"), rs.getString("url"),
                instant(rs, "occurred_at"), rs.getString("repository_full_name"),
                rs.getObject("project_id", Long.class)),
                userId, identity.githubUserId(), identity.githubUserId(), identity.githubUserId());

        return new GitHubMemberProfileResponse(
                userId,
                true,
                identity.githubUserId(),
                identity.login(),
                "https://github.com/" + identity.login(),
                total,
                verified,
                projects,
                recent
        );
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private boolean isPrivileged(CurrentUser currentUser) {
        return currentUser.roles().contains("SUPER_ADMIN") || currentUser.roles().contains("CORE_MEMBER");
    }

    private record Identity(Long githubUserId, String login) {
    }
}

package com.mittechkernel.backend.modules.project.repository;

import com.mittechkernel.backend.common.github.GitHubCommit;
import com.mittechkernel.backend.modules.project.dto.GitHubContributionResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubContributionVerificationResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class GitHubContributionRepository {

    private static final String CONTRIBUTION_SELECT = """
            SELECT c.id, c.commit_sha, c.commit_message, c.commit_url, c.github_author_login,
                   c.github_author_id, c.committed_at, c.user_id,
                   c.project_github_repository_id, r.github_repo_id, r.full_name AS repository_full_name,
                   c.verification_status, c.verified, c.verified_at, c.verified_by,
                   COALESCE(c.verified_by, c.rejected_by) AS decider_id,
                   COALESCE(verifier.name, rejector.name) AS decider_name,
                   c.rejected_at, c.rejected_by, c.verification_reason,
                   COALESCE(c.verified_at, c.rejected_at) AS decided_at
            FROM github_contributions c
            JOIN project_github_repositories r ON r.id = c.project_github_repository_id
            LEFT JOIN users verifier ON verifier.id = c.verified_by
            LEFT JOIN users rejector ON rejector.id = c.rejected_by
            """;

    private final JdbcTemplate jdbcTemplate;

    public GitHubContributionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void upsert(Long projectId, Long repositoryRowId, GitHubCommit commit, Long kernelUserId) {
        jdbcTemplate.update("""
                INSERT INTO github_contributions (
                    project_id, project_github_repository_id, user_id, github_author_id,
                    github_author_login, commit_sha, commit_url, commit_message,
                    committed_at, verification_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', now(), now())
                ON CONFLICT (project_github_repository_id, commit_sha) DO UPDATE SET
                    user_id = EXCLUDED.user_id,
                    github_author_id = EXCLUDED.github_author_id,
                    github_author_login = EXCLUDED.github_author_login,
                    commit_url = EXCLUDED.commit_url,
                    commit_message = EXCLUDED.commit_message,
                    committed_at = EXCLUDED.committed_at,
                    updated_at = now()
                WHERE github_contributions.verified = false
                """, projectId, repositoryRowId, kernelUserId, commit.authorId(),
                commit.authorLogin() == null ? "" : commit.authorLogin(), commit.sha(),
                commit.url(), commit.message(), Timestamp.from(commit.committedAt()));
    }

    public List<GitHubContributionResponse> findByProjectId(Long projectId) {
        return jdbcTemplate.query(CONTRIBUTION_SELECT + """
                WHERE c.project_id = ?
                ORDER BY c.committed_at DESC, c.id DESC
                """, (rs, rowNum) -> mapContribution(rs), projectId);
    }

    public List<GitHubContributionResponse> findByProjectIdActive(Long projectId, int limit) {
        return jdbcTemplate.query(CONTRIBUTION_SELECT + """
                WHERE c.project_id = ? AND r.unlinked_at IS NULL
                ORDER BY c.committed_at DESC, c.id DESC
                LIMIT ?
                """, (rs, rowNum) -> mapContribution(rs), projectId, limit);
    }

    public Optional<GitHubContributionResponse> findById(Long contributionId) {
        return jdbcTemplate.query(CONTRIBUTION_SELECT + " WHERE c.id = ?",
                (rs, rowNum) -> mapContribution(rs), contributionId).stream().findFirst();
    }

    public long countByProjectId(Long projectId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_contributions WHERE project_id = ?", Long.class, projectId);
        return count == null ? 0 : count;
    }

    public Optional<ContributionForVerification> findForVerification(Long contributionId) {
        return jdbcTemplate.query("""
                SELECT c.id, c.project_id, c.project_github_repository_id, c.user_id,
                       c.github_author_id, c.commit_sha, c.verified, c.verification_status,
                       c.verification_reason, c.verified_by, c.verified_at, c.rejected_by, c.rejected_at
                FROM github_contributions c WHERE c.id = ?
                """, rs -> rs.next() ? Optional.of(mapForVerification(rs)) : Optional.empty(), contributionId);
    }

    public Optional<ContributionForVerification> findByRepositoryAndSha(Long repositoryId, String sha) {
        return jdbcTemplate.query("""
                SELECT c.id, c.project_id, c.project_github_repository_id, c.user_id,
                       c.github_author_id, c.commit_sha, c.verified, c.verification_status,
                       c.verification_reason, c.verified_by, c.verified_at, c.rejected_by, c.rejected_at
                FROM github_contributions c
                WHERE c.project_github_repository_id = ? AND c.commit_sha = ?
                """, rs -> rs.next() ? Optional.of(mapForVerification(rs)) : Optional.empty(), repositoryId, sha);
    }

    public boolean isActiveMember(Long projectId, Long userId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM project_members WHERE project_id = ? AND user_id = ? AND status = 'ACTIVE')",
                Boolean.class, projectId, userId));
    }

    public boolean hasVerifiedContributions(Long repositoryId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM github_contributions WHERE project_github_repository_id = ? AND verified = true)",
                Boolean.class, repositoryId));
    }

    public boolean identityMatches(Long githubAuthorId, Long userId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM github_identities WHERE github_user_id = ? AND user_id = ?)",
                Boolean.class, githubAuthorId, userId));
    }

    /**
     * Marks a contribution verified. Retained for the existing task-completion
     * verification flow; commit verification also records an append-only decision.
     */
    public int markVerified(Long contributionId, Long verifierId) {
        return jdbcTemplate.update("""
                UPDATE github_contributions
                SET verified = true, verified_by = ?, verified_at = now(),
                    verification_status = 'VERIFIED', rejected_by = NULL, rejected_at = NULL,
                    verification_reason = NULL, updated_at = now()
                WHERE id = ? AND verified = false
                """, verifierId, contributionId);
    }

    public int markRejected(Long contributionId, Long verifierId, String reason) {
        return jdbcTemplate.update("""
                UPDATE github_contributions
                SET verified = false, verified_by = NULL, verified_at = NULL,
                    verification_status = 'REJECTED', rejected_by = ?, rejected_at = now(),
                    verification_reason = ?, updated_at = now()
                WHERE id = ? AND verified = false AND verification_status = 'PENDING'
                """, verifierId, reason, contributionId);
    }

    public void recordDecision(Long contributionId, Long projectId, Long repositoryId, String commitSha,
                               String decision, String reason, Long verifierId) {
        jdbcTemplate.update("""
                INSERT INTO github_contribution_verification_decisions (
                    contribution_id, project_id, project_github_repository_id, commit_sha,
                    decision, reason, verifier_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, contributionId, projectId, repositoryId, commitSha, decision, reason, verifierId);
    }

    public List<GitHubContributionVerificationResponse> findDecisionHistory(Long contributionId) {
        return jdbcTemplate.query("""
                SELECT d.id, d.contribution_id, d.decision, d.reason, d.verifier_id,
                       u.name AS verifier_name, d.commit_sha, d.decided_at
                FROM github_contribution_verification_decisions d
                LEFT JOIN users u ON u.id = d.verifier_id
                WHERE d.contribution_id = ?
                ORDER BY d.decided_at DESC, d.id DESC
                """, (rs, rowNum) -> new GitHubContributionVerificationResponse(
                rs.getLong("id"),
                rs.getLong("contribution_id"),
                rs.getString("decision"),
                rs.getString("reason"),
                rs.getLong("verifier_id"),
                rs.getString("verifier_name"),
                rs.getString("commit_sha"),
                rs.getTimestamp("decided_at").toInstant()), contributionId);
    }

    public Long resolveKernelUser(Long githubAuthorId) {
        if (githubAuthorId == null) {
            return null;
        }
        return jdbcTemplate.query("SELECT user_id FROM github_identities WHERE github_user_id = ?",
                rs -> rs.next() ? rs.getLong("user_id") : null, githubAuthorId);
    }

    private GitHubContributionResponse mapContribution(ResultSet rs) throws SQLException {
        Timestamp verifiedAt = rs.getTimestamp("verified_at");
        Timestamp rejectedAt = rs.getTimestamp("rejected_at");
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        return new GitHubContributionResponse(
                rs.getLong("id"),
                rs.getString("commit_sha"),
                rs.getString("commit_message"),
                rs.getString("commit_url"),
                rs.getString("github_author_login"),
                rs.getObject("github_author_id", Long.class),
                rs.getTimestamp("committed_at").toInstant(),
                rs.getObject("user_id", Long.class),
                rs.getLong("project_github_repository_id"),
                rs.getObject("github_repo_id", Long.class),
                rs.getString("repository_full_name"),
                rs.getString("verification_status"),
                rs.getBoolean("verified"),
                verifiedAt == null ? null : verifiedAt.toInstant(),
                rs.getObject("decider_id", Long.class),
                rs.getString("decider_name"),
                rejectedAt == null ? null : rejectedAt.toInstant(),
                rs.getString("verification_reason"),
                decidedAt == null ? null : decidedAt.toInstant());
    }

    private ContributionForVerification mapForVerification(ResultSet rs) throws SQLException {
        Timestamp verifiedAt = rs.getTimestamp("verified_at");
        Timestamp rejectedAt = rs.getTimestamp("rejected_at");
        return new ContributionForVerification(
                rs.getLong("id"),
                rs.getLong("project_id"),
                rs.getLong("project_github_repository_id"),
                rs.getObject("user_id", Long.class),
                rs.getObject("github_author_id", Long.class),
                rs.getString("commit_sha"),
                rs.getBoolean("verified"),
                rs.getString("verification_status"),
                rs.getString("verification_reason"),
                rs.getObject("verified_by", Long.class),
                verifiedAt == null ? null : verifiedAt.toInstant(),
                rs.getObject("rejected_by", Long.class),
                rejectedAt == null ? null : rejectedAt.toInstant());
    }

    public record ContributionForVerification(
            Long id,
            Long projectId,
            Long repositoryId,
            Long userId,
            Long githubAuthorId,
            String sha,
            boolean verified,
            String status,
            String reason,
            Long verifiedBy,
            Instant verifiedAt,
            Long rejectedBy,
            Instant rejectedAt
    ) {
    }
}

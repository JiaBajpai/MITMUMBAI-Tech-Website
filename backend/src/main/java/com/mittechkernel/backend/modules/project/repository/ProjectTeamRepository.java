package com.mittechkernel.backend.modules.project.repository;

import com.mittechkernel.backend.modules.project.dto.ProjectTeamMemberResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public class ProjectTeamRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProjectTeamRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ProjectTeamMemberResponse> findByProjectId(Long projectId) {
        return jdbcTemplate.query("""
                SELECT id, user_id, full_name, kernel_id, role, created_at
                FROM project_team_members
                WHERE project_id = ?
                ORDER BY CASE role WHEN 'LEADER' THEN 0 ELSE 1 END, created_at ASC, id ASC
                """, (rs, rowNum) -> new ProjectTeamMemberResponse(
                rs.getLong("id"),
                rs.getObject("user_id", Long.class),
                rs.getString("full_name"),
                rs.getString("kernel_id"),
                rs.getString("role"),
                rs.getObject("user_id", Long.class) != null,
                rs.getTimestamp("created_at").toInstant()), projectId);
    }

    public Optional<ProjectTeamMemberResponse> findLeaderByProjectId(Long projectId) {
        return findByProjectId(projectId).stream()
                .filter(member -> "LEADER".equals(member.role()))
                .findFirst();
    }

    public boolean isTeamLeader(Long projectId, Long userId) {
        if (userId == null) {
            return false;
        }
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM project_team_members
                    WHERE project_id = ? AND user_id = ? AND role = 'LEADER'
                )
                """, Boolean.class, projectId, userId));
    }

    public Optional<RegisteredAccount> findAccountByKernelId(String normalizedKernelId) {
        return jdbcTemplate.query("""
                SELECT id, name, email, active
                FROM users
                WHERE lower(email) = ?
                """, rs -> rs.next() ? Optional.of(new RegisteredAccount(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("email"),
                rs.getBoolean("active"))) : Optional.empty(), normalizedKernelId);
    }

    public void replaceTeam(Long projectId, TeamEntry leader, List<TeamEntry> members) {
        jdbcTemplate.update("DELETE FROM project_team_members WHERE project_id = ?", projectId);
        insert(projectId, leader);
        for (TeamEntry member : members) {
            insert(projectId, member);
        }
    }

    private void insert(Long projectId, TeamEntry entry) {
        jdbcTemplate.update("""
                INSERT INTO project_team_members (project_id, user_id, full_name, kernel_id, role)
                VALUES (?, ?, ?, ?, ?)
                """, projectId, entry.userId(), entry.fullName(), entry.kernelId(), entry.role());
    }

    public record RegisteredAccount(Long id, String name, String email, boolean active) {
    }

    public record TeamEntry(Long userId, String fullName, String kernelId, String role) {
    }
}

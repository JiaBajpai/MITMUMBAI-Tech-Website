package com.mittechkernel.backend.modules.domain.service;

import com.mittechkernel.backend.common.exception.ResourceNotFoundException;
import com.mittechkernel.backend.modules.domain.dto.DomainMemberResponse;
import com.mittechkernel.backend.modules.domain.dto.DomainResponse;
import com.mittechkernel.backend.modules.domain.entity.Domain;
import com.mittechkernel.backend.modules.domain.repository.DomainRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class DomainService {

    private final DomainRepository domainRepository;
    private final JdbcTemplate jdbcTemplate;

    public DomainService(DomainRepository domainRepository, JdbcTemplate jdbcTemplate) {
        this.domainRepository = domainRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public List<DomainResponse> getAllDomains() {
        return domainRepository.findAllByOrderByDisplayOrderAsc()
                .stream()
                .map(DomainResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public DomainResponse getDomain(Long id) {
        Domain domain = domainRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Domain", id));
        return DomainResponse.from(domain);
    }

    @Transactional(readOnly = true)
    public List<DomainResponse> getAssignedLeadDomains(long userId) {
        return jdbcTemplate.query("""
                        SELECT d.id, d.name, d.description, d.display_order, d.student_assignable
                        FROM domain_leads dl
                        JOIN domains d ON d.id = dl.domain_id
                        WHERE dl.user_id = ?
                          AND dl.start_date <= CURRENT_DATE
                          AND (dl.end_date IS NULL OR dl.end_date >= CURRENT_DATE)
                        ORDER BY d.display_order, d.id
                        """,
                (rs, row) -> new DomainResponse(rs.getLong("id"), rs.getString("name"),
                        rs.getString("description"), rs.getInt("display_order"),
                        rs.getBoolean("student_assignable")),
                userId);
    }

    /**
     * Active members currently assigned to the domain through the existing
     * domain_members relation. Used for domain-scoped task assignment.
     */
    @Transactional(readOnly = true)
    public List<DomainMemberResponse> getActiveMembers(Long domainId) {
        if (!Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM domains WHERE id = ?)", Boolean.class, domainId))) {
            throw new ResourceNotFoundException("Domain", domainId);
        }
        return jdbcTemplate.query("""
                        SELECT u.id, u.name, u.email, u.program,
                               COALESCE((SELECT array_agg(r.role ORDER BY r.role)
                                         FROM user_roles r WHERE r.user_id = u.id), '{}') AS roles
                        FROM domain_members m
                        JOIN users u ON u.id = m.user_id
                        WHERE m.domain_id = ?
                          AND u.active = TRUE
                        ORDER BY u.name, u.id
                        """,
                (rs, row) -> new DomainMemberResponse(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("email"),
                        rs.getString("program"),
                        List.of(rs.getArray("roles") == null ? new String[0] : (String[]) rs.getArray("roles").getArray())),
                domainId);
    }
}

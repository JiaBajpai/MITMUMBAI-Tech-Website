package com.mittechkernel.backend.modules.domain.controller;

import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.common.security.CurrentUserService;
import com.mittechkernel.backend.modules.domain.dto.DomainMemberResponse;
import com.mittechkernel.backend.modules.domain.dto.DomainResponse;
import com.mittechkernel.backend.modules.domain.service.DomainService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class DomainController {

    private final DomainService domainService;
    private final CurrentUserService currentUserService;

    public DomainController(DomainService domainService, CurrentUserService currentUserService) {
        this.domainService = domainService;
        this.currentUserService = currentUserService;
    }

    @GetMapping("/domains")
    public ResponseEntity<ApiResponse<List<DomainResponse>>> listDomains(HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(domainService.getAllDomains(), request));
    }

    /**
     * Domains where the authenticated user currently holds a domain-lead
     * assignment. Identity and assignment are resolved server side.
     */
    @GetMapping("/domains/lead")
    public ResponseEntity<ApiResponse<List<DomainResponse>>> leadDomains(HttpServletRequest request) {
        long userId = currentUserService.getCurrentUser().id();
        return ResponseEntity.ok(ApiResponse.success(domainService.getAssignedLeadDomains(userId), request));
    }

    /**
     * Members eligible for domain-scoped task assignment. Domain Leads may list
     * members only for their own currently assigned domains; privileged
     * administrative roles may list any domain's members.
     */
    @GetMapping("/domains/{id}/members")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'CORE_MEMBER') "
            + "or (hasRole('DOMAIN_LEAD') and @domainAuthorizationService.hasCurrentUserDomainAccess(#domainId))")
    public ResponseEntity<ApiResponse<List<DomainMemberResponse>>> domainMembers(@PathVariable("id") Long domainId,
                                                                                HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(domainService.getActiveMembers(domainId), request));
    }

    @GetMapping("/domains/{id}")
    @PreAuthorize("hasRole('DOMAIN_LEAD') and @domainAuthorizationService.hasCurrentUserDomainAccess(#domainId)")
    public ResponseEntity<ApiResponse<DomainResponse>> getDomain(@PathVariable("id") Long domainId,
                                                                HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(domainService.getDomain(domainId), request));
    }
}

package com.mittechkernel.backend.modules.project.controller;

import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubAnalyticsResponse;
import com.mittechkernel.backend.modules.project.service.GitHubAnalyticsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/github/analytics")
@PreAuthorize("isAuthenticated()")
public class GitHubAnalyticsController {

    private final GitHubAnalyticsService analyticsService;

    public GitHubAnalyticsController(GitHubAnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<GitHubAnalyticsResponse>> getAnalytics(
            @PathVariable Long projectId,
            @RequestParam(name = "days", defaultValue = "30") int days,
            HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                analyticsService.getProjectAnalytics(projectId, days, false), request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<GitHubAnalyticsResponse>> refresh(
            @PathVariable Long projectId,
            @RequestParam(name = "days", defaultValue = "30") int days,
            HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                analyticsService.getProjectAnalytics(projectId, days, true), request));
    }
}

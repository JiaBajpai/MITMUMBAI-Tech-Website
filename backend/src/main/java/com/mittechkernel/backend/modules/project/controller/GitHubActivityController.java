package com.mittechkernel.backend.modules.project.controller;

import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.modules.project.dto.GitHubActivityResponse;
import com.mittechkernel.backend.modules.project.service.GitHubActivityService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/github/activity")
@PreAuthorize("isAuthenticated()")
public class GitHubActivityController {

    private final GitHubActivityService activityService;

    public GitHubActivityController(GitHubActivityService activityService) {
        this.activityService = activityService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<GitHubActivityResponse>> getActivity(
            @PathVariable Long projectId, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(activityService.getActivity(projectId, false), request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<GitHubActivityResponse>> refresh(
            @PathVariable Long projectId, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(activityService.refresh(projectId), request));
    }
}

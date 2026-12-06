package com.mittechkernel.backend.modules.user.controller;

import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.modules.user.dto.GitHubMemberProfileResponse;
import com.mittechkernel.backend.modules.user.service.MemberGitHubProfileService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("isAuthenticated()")
public class MemberGitHubProfileController {

    private final MemberGitHubProfileService memberGitHubProfileService;

    public MemberGitHubProfileController(MemberGitHubProfileService memberGitHubProfileService) {
        this.memberGitHubProfileService = memberGitHubProfileService;
    }

    @GetMapping("/me/github/profile")
    public ResponseEntity<ApiResponse<GitHubMemberProfileResponse>> getMyProfile(HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(memberGitHubProfileService.getMyProfile(), request));
    }

    @GetMapping("/users/{userId}/github")
    public ResponseEntity<ApiResponse<GitHubMemberProfileResponse>> getProfile(
            @PathVariable Long userId, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(memberGitHubProfileService.getProfile(userId), request));
    }
}

package com.mittechkernel.backend.modules.project.dto;

public record GitHubLanguageResponse(
        String language,
        long bytes
) {
}

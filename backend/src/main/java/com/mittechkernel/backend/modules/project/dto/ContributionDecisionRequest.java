package com.mittechkernel.backend.modules.project.dto;

import jakarta.validation.constraints.Size;

public record ContributionDecisionRequest(
        @Size(max = 2000, message = "Decision reason must be at most 2000 characters")
        String reason
) {
}

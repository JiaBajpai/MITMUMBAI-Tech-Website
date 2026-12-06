package com.mittechkernel.backend.modules.task.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record TaskPullRequestRequest(
        @NotNull(message = "githubRepoId is required") Long githubRepoId,
        @NotNull(message = "number is required") @Min(value = 1, message = "number must be positive") Integer number
) {
}

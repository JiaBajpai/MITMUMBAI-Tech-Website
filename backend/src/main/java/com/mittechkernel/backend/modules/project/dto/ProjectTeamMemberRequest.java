package com.mittechkernel.backend.modules.project.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProjectTeamMemberRequest(
        @NotBlank(message = "Full name is required")
        @Size(max = 100, message = "Full name must be at most 100 characters")
        String fullName,

        @NotBlank(message = "Kernel ID is required")
        @Email(message = "Kernel ID must be a valid registered email address")
        @Size(max = 255, message = "Kernel ID must be at most 255 characters")
        String kernelId
) {
}

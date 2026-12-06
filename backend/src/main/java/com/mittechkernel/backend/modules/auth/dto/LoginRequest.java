package com.mittechkernel.backend.modules.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * The JSON field stays {@code email} for backward compatibility. A Kernel ID
 * is the registered Kernel email address, matched case-insensitively.
 */
public record LoginRequest(
        @NotBlank(message = "Kernel ID is required")
        @Email(message = "Kernel ID must be a valid registered email address")
        String email,

        @NotBlank(message = "Password is required")
        String password
) {
}

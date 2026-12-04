package com.mittechkernel.backend.modules.admin.dto;

import jakarta.validation.constraints.NotNull;

import java.util.Set;

/** Replace the student technical domains assigned to a STUDENT account. */
public record UpdateStudentDomainsRequest(@NotNull Set<Long> domainIds) {
}

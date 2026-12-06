package com.mittechkernel.backend.modules.task.dto;

import com.mittechkernel.backend.modules.task.entity.Task;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * A task's domain is owned by its session (sessions.domain_id is NOT NULL), so
 * the response reports the derived domain id instead of duplicating it on the
 * task row.
 */
public record TaskResponse(
        Long id,
        Long sessionId,
        Long projectId,
        Long domainId,
        String title,
        List<String> requirements,
        Instant deadline,
        boolean verificationRequired,
        Long assigneeId,
        String status
) {
    public static TaskResponse from(Task task, Long domainId) {
        return new TaskResponse(
                task.getId(),
                task.getSessionId(),
                task.getProjectId(),
                domainId,
                task.getTitle(),
                task.getRequirements() == null ? List.of() : Arrays.stream(task.getRequirements()).toList(),
                task.getDeadline(),
                task.isVerificationRequired(),
                task.getAssigneeId(),
                task.getStatus()
        );
    }
}

package com.mittechkernel.backend.modules.task.controller;

import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.modules.task.dto.TaskPullRequestRequest;
import com.mittechkernel.backend.modules.task.dto.TaskPullRequestResponse;
import com.mittechkernel.backend.modules.task.service.TaskPullRequestService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/tasks/{taskId}/pull-requests")
@PreAuthorize("isAuthenticated()")
public class TaskPullRequestController {

    private final TaskPullRequestService taskPullRequestService;

    public TaskPullRequestController(TaskPullRequestService taskPullRequestService) {
        this.taskPullRequestService = taskPullRequestService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<TaskPullRequestResponse>>> list(
            @PathVariable Long taskId, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                taskPullRequestService.listForTask(taskId), request));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<TaskPullRequestResponse>> attach(
            @PathVariable Long taskId,
            @Valid @RequestBody TaskPullRequestRequest pullRequest,
            HttpServletRequest request) {
        TaskPullRequestResponse response = taskPullRequestService.attach(taskId, pullRequest);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(response, request, HttpStatus.CREATED.value()));
    }

    @PostMapping("/sync")
    public ResponseEntity<ApiResponse<List<TaskPullRequestResponse>>> sync(
            @PathVariable Long taskId, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(taskPullRequestService.syncForTask(taskId), request));
    }

    @DeleteMapping("/{associationId}")
    public ResponseEntity<Void> detach(@PathVariable Long taskId, @PathVariable Long associationId) {
        taskPullRequestService.detach(taskId, associationId);
        return ResponseEntity.noContent().build();
    }
}

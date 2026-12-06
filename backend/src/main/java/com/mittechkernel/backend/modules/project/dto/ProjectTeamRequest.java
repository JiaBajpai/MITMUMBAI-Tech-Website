package com.mittechkernel.backend.modules.project.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record ProjectTeamRequest(
        @NotNull(message = "Exactly one team leader is required")
        @Valid
        ProjectTeamMemberRequest teamLeader,

        @Valid
        List<ProjectTeamMemberRequest> teamMembers
) {
    public List<ProjectTeamMemberRequest> membersOrEmpty() {
        return teamMembers == null ? List.of() : teamMembers;
    }
}

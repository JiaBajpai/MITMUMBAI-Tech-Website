package com.mittechkernel.backend.modules.project.dto;

/**
 * Server-computed project capabilities. The frontend uses these for button
 * visibility only; every write path re-checks the same rules.
 */
public record ProjectPermissions(
        boolean canManage,
        boolean canReview,
        boolean canVerifyContributions,
        boolean canManageTeam,
        boolean canContribute,
        boolean canArchive,
        boolean isCreator,
        boolean isTeamLeader
) {
}

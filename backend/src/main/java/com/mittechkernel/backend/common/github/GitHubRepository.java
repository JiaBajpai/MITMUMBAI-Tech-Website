package com.mittechkernel.backend.common.github;

public record GitHubRepository(
        Long id,
        String ownerLogin,
        String name,
        String fullName,
        String htmlUrl,
        String visibility,
        String defaultBranch,
        String language
) {
    /** Keeps older callers and test fixtures source-compatible. */
    public GitHubRepository(Long id, String ownerLogin, String name, String fullName, String htmlUrl, String visibility) {
        this(id, ownerLogin, name, fullName, htmlUrl, visibility, null, null);
    }
}

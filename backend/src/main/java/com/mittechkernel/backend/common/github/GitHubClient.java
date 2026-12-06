package com.mittechkernel.backend.common.github;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface GitHubClient {

    String exchangeCodeForAccessToken(String code, String redirectUri, String codeVerifier);

    GitHubIdentity getAuthenticatedUser(String accessToken);

    List<GitHubRepository> listAccessibleRepositories(String accessToken);

    GitHubRepository getRepository(String accessToken, Long repositoryId);

    List<GitHubCommit> listCommits(String accessToken, String owner, String repository);

    /**
     * Incremental commit lookup. Implementations may use the timestamp to avoid
     * re-reading the full history; the default keeps lightweight test clients working.
     */
    default List<GitHubCommit> listCommits(String accessToken, String owner, String repository, Instant since) {
        return listCommits(accessToken, owner, repository);
    }

    default List<GitHubPullRequest> listPullRequests(String accessToken, String owner, String repository, Instant since) {
        return List.of();
    }

    default GitHubPullRequest getPullRequest(String accessToken, String owner, String repository, int number) {
        return null;
    }

    default List<GitHubIssue> listIssues(String accessToken, String owner, String repository, Instant since) {
        return List.of();
    }

    default List<GitHubContributor> listContributors(String accessToken, String owner, String repository) {
        return List.of();
    }

    default Map<String, Long> getLanguages(String accessToken, String owner, String repository) {
        return Map.of();
    }
}

package com.mittechkernel.backend.common.github;

import com.mittechkernel.backend.common.exception.UpstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DefaultGitHubClient implements GitHubClient {

    private final RestClient restClient;
    private final RestClient oauthRestClient;
    private final GitHubProperties gitHubProperties;

    public DefaultGitHubClient(RestClient restClient, RestClient oauthRestClient, GitHubProperties gitHubProperties) {
        this.restClient = restClient;
        this.oauthRestClient = oauthRestClient;
        this.gitHubProperties = gitHubProperties;
    }

    @Override
    public String exchangeCodeForAccessToken(String code, String redirectUri, String codeVerifier) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("GitHub authorization code is required");
        }
        if (redirectUri == null || redirectUri.isBlank() || codeVerifier == null || codeVerifier.isBlank()) {
            throw new IllegalArgumentException("GitHub redirect URI and PKCE verifier are required");
        }

        try {
            String body = String.format(
                    "client_id=%s&client_secret=%s&code=%s&redirect_uri=%s&code_verifier=%s",
                    urlEncode(gitHubProperties.getClientId()),
                    urlEncode(gitHubProperties.getClientSecret()),
                    urlEncode(code),
                    urlEncode(redirectUri),
                    urlEncode(codeVerifier)
            );

            ResponseEntity<Map> response = oauthRestClient.post()
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .header("Accept", MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .retrieve()
                    .toEntity(Map.class);

            Map payload = response.getBody();
            if (payload == null || payload.get("access_token") == null) {
                throw new IllegalStateException("GitHub OAuth token exchange failed");
            }
            return payload.get("access_token").toString();
        } catch (RestClientException ex) {
            throw new UpstreamServiceException("GitHub authorization could not be completed. Verify the OAuth app credentials and callback URL.");
        }
    }

    @Override
    public GitHubIdentity getAuthenticatedUser(String accessToken) {
        requireToken(accessToken);
        try {
            Map<String, Object> payload = restClient.get()
                    .uri("/user")
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(mapType());
            if (payload == null) {
                throw new IllegalStateException("GitHub user profile lookup failed");
            }
            return new GitHubIdentity(
                    asLong(payload.get("id")),
                    asString(payload.get("login")),
                    asString(payload.get("name")),
                    asString(payload.get("email")),
                    asString(payload.get("avatar_url")),
                    asString(payload.get("html_url"))
            );
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub account details could not be retrieved.");
        }
    }

    @Override
    public List<GitHubRepository> listAccessibleRepositories(String accessToken) {
        requireToken(accessToken);
        try {
            List<Map<String, Object>> payload = restClient.get()
                    .uri("/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member")
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(listType());
            if (payload == null || payload.isEmpty()) {
                return List.of();
            }
            List<GitHubRepository> repositories = new ArrayList<>();
            for (Map<String, Object> repository : payload) {
                repositories.add(toGitHubRepository(repository));
            }
            return List.copyOf(repositories);
        } catch (RestClientException ex) {
            throw apiFailure(ex,
                    "GitHub could not return accessible repositories. Confirm the GitHub authorization and organization access policy.");
        }
    }

    @Override
    public GitHubRepository getRepository(String accessToken, Long repositoryId) {
        if (repositoryId == null) {
            throw new IllegalArgumentException("GitHub repository ID is required");
        }
        return listAccessibleRepositories(accessToken).stream()
                .filter(repository -> repository.id().equals(repositoryId))
                .findFirst()
                .orElse(null);
    }

    @Override
    public List<GitHubCommit> listCommits(String accessToken, String owner, String repository) {
        return listCommits(accessToken, owner, repository, null);
    }

    @Override
    public List<GitHubCommit> listCommits(String accessToken, String owner, String repository, Instant since) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        String uri = "/repos/{owner}/{repo}/commits?per_page=100&page=1"
                + (since == null ? "" : "&since={since}");
        try {
            List<Map<String, Object>> payload = since == null
                    ? restClient.get().uri(uri, owner, repository).header("Authorization", "Bearer " + accessToken)
                            .retrieve().body(listType())
                    : restClient.get().uri(uri, owner, repository, since.toString()).header("Authorization", "Bearer " + accessToken)
                            .retrieve().body(listType());
            if (payload == null || payload.isEmpty()) {
                return List.of();
            }
            List<GitHubCommit> commits = new ArrayList<>();
            for (Map<String, Object> item : payload) {
                Map<String, Object> commit = asMap(item.get("commit"));
                Map<String, Object> authorData = asMap(commit.get("author"));
                Map<String, Object> author = asMap(item.get("author"));
                Object dateValue = authorData.get("date");
                if (item.get("sha") == null || item.get("html_url") == null || dateValue == null) {
                    continue;
                }
                commits.add(new GitHubCommit(
                        item.get("sha").toString(),
                        item.get("html_url").toString(),
                        commit.get("message") == null ? "" : commit.get("message").toString(),
                        Instant.parse(dateValue.toString()),
                        asLong(author.get("id")),
                        asString(author.get("login"))
                ));
            }
            return List.copyOf(commits);
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub commit lookup failed. Confirm the account can read this repository.");
        }
    }

    @Override
    public List<GitHubPullRequest> listPullRequests(String accessToken, String owner, String repository, Instant since) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        try {
            List<Map<String, Object>> payload = restClient.get()
                    .uri("/repos/{owner}/{repo}/pulls?state=all&per_page=100&sort=updated&direction=desc",
                            owner, repository)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(listType());
            if (payload == null || payload.isEmpty()) {
                return List.of();
            }
            List<GitHubPullRequest> pullRequests = new ArrayList<>();
            for (Map<String, Object> item : payload) {
                GitHubPullRequest pullRequest = toPullRequest(item);
                if (pullRequest == null) {
                    continue;
                }
                if (since != null && pullRequest.updatedAt() != null && pullRequest.updatedAt().isBefore(since)) {
                    continue;
                }
                pullRequests.add(pullRequest);
            }
            return List.copyOf(pullRequests);
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub pull requests could not be retrieved for this repository.");
        }
    }

    @Override
    public GitHubPullRequest getPullRequest(String accessToken, String owner, String repository, int number) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        try {
            Map<String, Object> payload = restClient.get()
                    .uri("/repos/{owner}/{repo}/pulls/{number}", owner, repository, number)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(mapType());
            return payload == null ? null : toPullRequest(payload);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                return null;
            }
            throw apiFailure(ex, "GitHub pull request details could not be retrieved.");
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub pull request details could not be retrieved.");
        }
    }

    @Override
    public List<GitHubIssue> listIssues(String accessToken, String owner, String repository, Instant since) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        try {
            List<Map<String, Object>> payload = restClient.get()
                    .uri("/repos/{owner}/{repo}/issues?state=all&per_page=100&sort=updated&direction=desc",
                            owner, repository)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(listType());
            if (payload == null || payload.isEmpty()) {
                return List.of();
            }
            List<GitHubIssue> issues = new ArrayList<>();
            for (Map<String, Object> item : payload) {
                // GitHub's issues endpoint also returns pull requests; activity for those
                // is stored in github_pull_requests and must not be double counted.
                if (item.get("pull_request") != null) {
                    continue;
                }
                Map<String, Object> user = asMap(item.get("user"));
                Object createdAt = item.get("created_at");
                if (item.get("id") == null || item.get("number") == null || item.get("html_url") == null
                        || createdAt == null) {
                    continue;
                }
                Instant updatedAt = asInstant(item.get("updated_at"));
                if (since != null && updatedAt != null && updatedAt.isBefore(since)) {
                    continue;
                }
                issues.add(new GitHubIssue(
                        asLong(item.get("id")),
                        ((Number) item.get("number")).intValue(),
                        item.get("title") == null ? "" : item.get("title").toString(),
                        asString(user.get("login")),
                        asLong(user.get("id")),
                        item.get("html_url").toString(),
                        item.get("state") == null ? "OPEN" : item.get("state").toString().toUpperCase(),
                        Instant.parse(createdAt.toString()),
                        updatedAt,
                        asInstant(item.get("closed_at"))
                ));
            }
            return List.copyOf(issues);
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub issues could not be retrieved for this repository.");
        }
    }

    @Override
    public List<GitHubContributor> listContributors(String accessToken, String owner, String repository) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        try {
            List<Map<String, Object>> payload = restClient.get()
                    .uri("/repos/{owner}/{repo}/contributors?per_page=100&anon=false", owner, repository)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(listType());
            if (payload == null || payload.isEmpty()) {
                return List.of();
            }
            List<GitHubContributor> contributors = new ArrayList<>();
            for (Map<String, Object> item : payload) {
                Long id = asLong(item.get("id"));
                String login = asString(item.get("login"));
                if (id == null || login == null) {
                    continue;
                }
                contributors.add(new GitHubContributor(
                        id,
                        login,
                        asString(item.get("avatar_url")),
                        item.get("contributions") instanceof Number number ? number.intValue() : 0
                ));
            }
            return List.copyOf(contributors);
        } catch (RestClientException ex) {
            // GitHub returns 202 while the contributor cache is being built. Treat it
            // as an empty, retryable response rather than failing the whole sync.
            if (ex instanceof RestClientResponseException response && response.getStatusCode().value() == 202) {
                return List.of();
            }
            throw apiFailure(ex, "GitHub contributors could not be retrieved for this repository.");
        }
    }

    @Override
    public Map<String, Long> getLanguages(String accessToken, String owner, String repository) {
        requireToken(accessToken);
        requireRepository(owner, repository);
        try {
            Map<String, Object> payload = restClient.get()
                    .uri("/repos/{owner}/{repo}/languages", owner, repository)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(mapType());
            if (payload == null || payload.isEmpty()) {
                return Map.of();
            }
            Map<String, Long> languages = new LinkedHashMap<>();
            payload.forEach((language, bytes) -> {
                if (bytes instanceof Number number) {
                    languages.put(language, number.longValue());
                }
            });
            return Map.copyOf(languages);
        } catch (RestClientException ex) {
            throw apiFailure(ex, "GitHub repository languages could not be retrieved.");
        }
    }

    private GitHubPullRequest toPullRequest(Map<String, Object> item) {
        Map<String, Object> user = asMap(item.get("user"));
        Object createdAt = item.get("created_at");
        if (item.get("id") == null || item.get("number") == null || item.get("html_url") == null || createdAt == null) {
            return null;
        }
        boolean merged = Boolean.TRUE.equals(item.get("merged_at") != null);
        String rawState = item.get("state") == null ? "open" : item.get("state").toString();
        String state = merged ? "MERGED" : rawState.toUpperCase();
        return new GitHubPullRequest(
                asLong(item.get("id")),
                ((Number) item.get("number")).intValue(),
                item.get("title") == null ? "" : item.get("title").toString(),
                asString(user.get("login")),
                asLong(user.get("id")),
                item.get("html_url").toString(),
                state,
                Boolean.TRUE.equals(item.get("draft")),
                merged,
                Instant.parse(createdAt.toString()),
                asInstant(item.get("updated_at")),
                asInstant(item.get("merged_at")),
                asInstant(item.get("closed_at"))
        );
    }

    private GitHubRepository toGitHubRepository(Map<String, Object> repository) {
        Map<String, Object> owner = asMap(repository.get("owner"));
        String ownerLogin = asString(owner.get("login"));
        String fullName = asString(repository.get("full_name"));
        String name = asString(repository.get("name"));
        String htmlUrl = asString(repository.get("html_url"));
        Boolean isPrivate = repository.get("private") instanceof Boolean value ? value : false;

        return new GitHubRepository(
                asLong(repository.get("id")),
                ownerLogin,
                name,
                fullName,
                htmlUrl,
                isPrivate ? "PRIVATE" : "PUBLIC",
                asString(repository.get("default_branch")),
                asString(repository.get("language"))
        );
    }

    private UpstreamServiceException apiFailure(RestClientException ex, String fallbackMessage) {
        if (ex instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            if (status == 401) {
                return new UpstreamServiceException("GitHub authorization has expired or was revoked. Reconnect the GitHub account.");
            }
            if (status == 403 || status == 429) {
                return new UpstreamServiceException("GitHub rate limit or repository permission prevented this request. Retry later or reconnect with the required repository scope.");
            }
            if (status >= 500) {
                return new UpstreamServiceException("GitHub is temporarily unavailable. Cached project activity will remain available.");
            }
        }
        return new UpstreamServiceException(fallbackMessage);
    }

    private void requireToken(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("GitHub access token is required");
        }
    }

    private void requireRepository(String owner, String repository) {
        if (owner == null || owner.isBlank() || repository == null || repository.isBlank()) {
            throw new IllegalArgumentException("GitHub repository owner and name are required");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private Class<Map<String, Object>> mapType() {
        return (Class<Map<String, Object>>) (Class<?>) Map.class;
    }

    @SuppressWarnings("unchecked")
    private Class<List<Map<String, Object>>> listType() {
        return (Class<List<Map<String, Object>>>) (Class<?>) List.class;
    }

    private Long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private Instant asInstant(Object value) {
        return value == null ? null : Instant.parse(value.toString());
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

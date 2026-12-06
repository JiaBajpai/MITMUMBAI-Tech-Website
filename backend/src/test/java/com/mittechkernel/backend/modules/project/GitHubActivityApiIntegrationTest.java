package com.mittechkernel.backend.modules.project;

import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubCommit;
import com.mittechkernel.backend.common.github.GitHubContributor;
import com.mittechkernel.backend.common.github.GitHubIdentity;
import com.mittechkernel.backend.common.github.GitHubIssue;
import com.mittechkernel.backend.common.github.GitHubPullRequest;
import com.mittechkernel.backend.common.github.GitHubRepository;
import com.mittechkernel.backend.modules.project.repository.ProjectRepository;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.github.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
class GitHubActivityApiIntegrationTest {

    private static final String SHA_A = "a".repeat(40);
    private static final String SHA_B = "b".repeat(40);
    private static final long KNOWN_GITHUB_USER_ID = 99L;
    private static final long UNMAPPED_GITHUB_USER_ID = 777L;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private GitHubConnectionService connectionService;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private StubGitHubClient gitHubClient;

    private MockMvc mockMvc;
    private Long studentId;
    private Long projectId;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        String token = login("student@kernel.ac.in");
        studentId = currentUserId(token);
        connectionService.disconnectUser(studentId);
        gitHubClient.reset();
    }

    @AfterEach
    void cleanUp() {
        if (projectId != null) {
            projectRepository.deleteById(projectId);
            projectId = null;
        }
        connectionService.disconnectUser(studentId);
    }

    @Test
    void activitySyncPersistsCommitsPullRequestsIssuesContributorsAndLanguages() throws Exception {
        String token = connectAndLink();

        String response = mockMvc.perform(get("/api/v1/projects/{id}/github/activity", projectId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recentCommits[*].sha", hasItems(SHA_A, SHA_B)))
                .andExpect(jsonPath("$.data.pullRequests.length()").value(2))
                .andExpect(jsonPath("$.data.pullRequests[0].githubPrId").exists())
                .andExpect(jsonPath("$.data.issues.length()").value(1))
                .andExpect(jsonPath("$.data.contributors[0].login").value("kernel-user"))
                .andExpect(jsonPath("$.data.languages[0].language").value("Java"))
                .andExpect(jsonPath("$.data.repositories[0].syncStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.data.warnings.length()").value(0))
                .andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain("stub-access-token", "ciphertext");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_pull_requests WHERE project_id = ?", Integer.class, projectId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_issues WHERE project_id = ?", Integer.class, projectId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_activity_events WHERE project_id = ?", Integer.class, projectId)).isGreaterThan(0);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_sync_runs WHERE project_id = ? AND status = 'SUCCESS'",
                Integer.class, projectId)).isEqualTo(1);

        // Repeated refresh updates the same rows instead of duplicating activity.
        mockMvc.perform(post("/api/v1/projects/{id}/github/activity/refresh", projectId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_pull_requests WHERE project_id = ?", Integer.class, projectId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_issues WHERE project_id = ?", Integer.class, projectId)).isEqualTo(1);
    }

    @Test
    void analyticsKeepOpenedAndMergedPullRequestsSeparateAndExcludeUnmappedContributorsFromMemberTotals() throws Exception {
        String token = connectAndLink();
        syncActivity(token);

        mockMvc.perform(get("/api/v1/projects/{id}/github/analytics", projectId).param("days", "90")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.window.days").value(90))
                .andExpect(jsonPath("$.data.totals.commits").value(2))
                .andExpect(jsonPath("$.data.totals.pullRequestsOpened").value(2))
                .andExpect(jsonPath("$.data.totals.pullRequestsMerged").value(1))
                .andExpect(jsonPath("$.data.totals.issuesOpened").value(1))
                .andExpect(jsonPath("$.data.totals.issuesClosed").value(1))
                .andExpect(jsonPath("$.data.totals.activeContributors").value(2))
                .andExpect(jsonPath("$.data.totals.mappedContributors").value(1))
                .andExpect(jsonPath("$.data.totals.unmappedContributors").value(1))
                .andExpect(jsonPath("$.data.contributors.length()").value(1))
                .andExpect(jsonPath("$.data.contributors[0].kernelUserId").value(studentId.intValue()))
                .andExpect(jsonPath("$.data.contributors[0].commits").value(1))
                .andExpect(jsonPath("$.data.contributors[0].pullRequestsOpened").value(2))
                .andExpect(jsonPath("$.data.repositories[0].commits").value(2));
    }

    @Test
    void memberProfileOnlyShowsIdentityMappedActivity() throws Exception {
        String token = connectAndLink();
        syncActivity(token);

        mockMvc.perform(get("/api/v1/me/github/profile")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connected").value(true))
                .andExpect(jsonPath("$.data.githubUserId").value(KNOWN_GITHUB_USER_ID))
                .andExpect(jsonPath("$.data.username").value("kernel-user"))
                .andExpect(jsonPath("$.data.profileUrl").value("https://github.com/kernel-user"))
                .andExpect(jsonPath("$.data.totalContributions").value(1))
                .andExpect(jsonPath("$.data.projects.length()").value(1))
                .andExpect(jsonPath("$.data.projects[0].projectId").value(projectId.intValue()))
                .andExpect(jsonPath("$.data.recentActivity[*].type",
                        hasItems("COMMIT", "PULL_REQUEST", "PULL_REQUEST_MERGED", "ISSUE")));

        // Another member's GitHub activity is not readable without the existing admin roles.
        String outsiderToken = login("faculty@kernel.ac.in");
        mockMvc.perform(get("/api/v1/users/{userId}/github", studentId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void projectAccessIsRequiredForActivityAndAnalytics() throws Exception {
        String token = connectAndLink();
        syncActivity(token);

        String outsiderToken = login("faculty@kernel.ac.in");
        mockMvc.perform(get("/api/v1/projects/{id}/github/activity", projectId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/projects/{id}/github/analytics", projectId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void unlinkingExcludesHistoryFromCurrentTotalsButRelinkingRestoresActivity() throws Exception {
        String token = connectAndLink();
        long linkId = jdbcTemplate.queryForObject("""
                SELECT id FROM project_github_repositories
                WHERE project_id = ? AND unlinked_at IS NULL
                """, Long.class, projectId);
        syncActivity(token);

        mockMvc.perform(get("/api/v1/projects/{id}/github/analytics", projectId).param("days", "90")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totals.commits").value(2));

        mockMvc.perform(delete("/api/v1/projects/{id}/github/repositories/{linkId}", projectId, linkId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT unlinked_at IS NOT NULL FROM project_github_repositories WHERE id = ?",
                Boolean.class, linkId)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM github_pull_requests WHERE project_github_repository_id = ?",
                Integer.class, linkId)).isEqualTo(2);

        mockMvc.perform(get("/api/v1/projects/{id}/github/analytics", projectId).param("days", "90")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totals.commits").value(0))
                .andExpect(jsonPath("$.data.totals.pullRequestsOpened").value(0))
                .andExpect(jsonPath("$.data.repositories.length()").value(0))
                .andExpect(jsonPath("$.data.contributors.length()").value(0));

        // Re-linking the same repository creates a fresh active link without deleting old rows.
        long newLinkId = linkRepository(token, projectId, 1234L);
        assertThat(newLinkId).isNotEqualTo(linkId);
        mockMvc.perform(get("/api/v1/projects/{id}/github/analytics", projectId).param("days", "90")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totals.commits").value(2))
                .andExpect(jsonPath("$.data.totals.pullRequestsOpened").value(2))
                .andExpect(jsonPath("$.data.repositories.length()").value(1));
    }

    private String connectAndLink() throws Exception {
        String token = login("student@kernel.ac.in");
        connectionService.connectUser(studentId, "stub-access-token",
                new GitHubIdentity(KNOWN_GITHUB_USER_ID, "kernel-user", "Kernel User", null, null, null));
        projectId = createProject(token);
        linkRepository(token, projectId, 1234L);
        return token;
    }

    private void syncActivity(String token) throws Exception {
        mockMvc.perform(post("/api/v1/projects/{id}/github/activity/refresh", projectId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private long linkRepository(String token, Long id, Long repositoryId) throws Exception {
        String response = mockMvc.perform(post("/api/v1/projects/{id}/github/repositories", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoId\":" + repositoryId + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("id").asLong();
    }

    private Long createProject(String token) throws Exception {
        Long domainId = jdbcTemplate.queryForObject("SELECT id FROM domains WHERE name = 'Backend'", Long.class);
        String body = "{\"name\":\"Activity test " + UUID.randomUUID()
                + "\",\"domainId\":" + domainId
                + ",\"program\":\"TECHNICAL\",\"problem\":\"test\",\"solution\":\"test\","
                + "\"technologies\":[\"Java\"],\"requiredSkills\":[\"Spring\"],\"expectedMembers\":3}";
        String created = mockMvc.perform(post("/api/v1/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(created).path("data").path("id").asLong();
    }

    private String login(String email) throws Exception {
        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Kernel@123\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("accessToken").asText();
    }

    private Long currentUserId(String token) throws Exception {
        String response = mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("id").asLong();
    }

    @TestConfiguration
    static class TestConfig {
        @Bean @Primary StubGitHubClient stubGitHubClient() { return new StubGitHubClient(); }
    }

    static class StubGitHubClient implements GitHubClient {
        private static final Instant COMMIT_MAPPED_AT = Instant.parse("2026-10-01T10:00:00Z");
        private static final Instant COMMIT_UNMAPPED_AT = Instant.parse("2026-10-02T10:00:00Z");
        private static final Instant PR_OPENED_AT = Instant.parse("2026-10-03T10:00:00Z");
        private static final Instant PR_MERGED_AT = Instant.parse("2026-10-05T10:00:00Z");
        private static final Instant ISSUE_OPENED_AT = Instant.parse("2026-10-04T10:00:00Z");

        @Override public String exchangeCodeForAccessToken(String code, String redirectUri, String codeVerifier) {
            return "stub-access-token";
        }
        @Override public GitHubIdentity getAuthenticatedUser(String accessToken) {
            return new GitHubIdentity(KNOWN_GITHUB_USER_ID, "kernel-user", "Kernel User", null, null, null);
        }
        @Override public List<GitHubRepository> listAccessibleRepositories(String accessToken) {
            return List.of(new GitHubRepository(1234L, "kernel-org", "alpha-repo", "kernel-org/alpha-repo",
                    "https://github.com/kernel-org/alpha-repo", "PUBLIC", "main", "Java"));
        }
        @Override public GitHubRepository getRepository(String accessToken, Long repositoryId) {
            return listAccessibleRepositories(accessToken).stream()
                    .filter(repository -> repository.id().equals(repositoryId)).findFirst().orElse(null);
        }
        @Override public List<GitHubCommit> listCommits(String accessToken, String owner, String repository) {
            return listCommits(accessToken, owner, repository, null);
        }
        @Override public List<GitHubCommit> listCommits(String accessToken, String owner, String repository, Instant since) {
            return List.of(
                    new GitHubCommit(SHA_A, "https://github.com/kernel-org/alpha-repo/commit/" + SHA_A,
                            "Known author commit", COMMIT_MAPPED_AT, KNOWN_GITHUB_USER_ID, "kernel-user"),
                    new GitHubCommit(SHA_B, "https://github.com/kernel-org/alpha-repo/commit/" + SHA_B,
                            "Unmapped author commit", COMMIT_UNMAPPED_AT, UNMAPPED_GITHUB_USER_ID, "outsider"));
        }
        @Override public List<GitHubPullRequest> listPullRequests(String accessToken, String owner,
                                                                  String repository, Instant since) {
            return List.of(
                    new GitHubPullRequest(1001L, 1, "Open feature", "kernel-user", KNOWN_GITHUB_USER_ID,
                            "https://github.com/kernel-org/alpha-repo/pull/1", "OPEN", false, false,
                            PR_OPENED_AT, PR_OPENED_AT, null, null),
                    new GitHubPullRequest(1002L, 2, "Merged feature", "kernel-user", KNOWN_GITHUB_USER_ID,
                            "https://github.com/kernel-org/alpha-repo/pull/2", "MERGED", false, true,
                            PR_OPENED_AT, PR_MERGED_AT, PR_MERGED_AT, PR_MERGED_AT));
        }
        @Override public List<GitHubIssue> listIssues(String accessToken, String owner,
                                                      String repository, Instant since) {
            return List.of(new GitHubIssue(2001L, 5, "Reported bug", "kernel-user", KNOWN_GITHUB_USER_ID,
                    "https://github.com/kernel-org/alpha-repo/issues/5", "CLOSED",
                    ISSUE_OPENED_AT, PR_MERGED_AT, PR_MERGED_AT));
        }
        @Override public List<GitHubContributor> listContributors(String accessToken, String owner, String repository) {
            return List.of(new GitHubContributor(KNOWN_GITHUB_USER_ID, "kernel-user", null, 10),
                    new GitHubContributor(UNMAPPED_GITHUB_USER_ID, "outsider", null, 2));
        }
        @Override public Map<String, Long> getLanguages(String accessToken, String owner, String repository) {
            return Map.of("Java", 12_000L);
        }
        void reset() {
        }
    }
}

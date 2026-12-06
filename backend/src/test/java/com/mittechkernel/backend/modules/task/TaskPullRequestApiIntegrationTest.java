package com.mittechkernel.backend.modules.task;

import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubCommit;
import com.mittechkernel.backend.common.github.GitHubIdentity;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.github.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
class TaskPullRequestApiIntegrationTest {

    private static final long GITHUB_USER_ID = 99L;
    private static final long GITHUB_PR_ID = 5001L;
    private static final int GITHUB_PR_NUMBER = 42;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private GitHubConnectionService connectionService;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private StubGitHubClient gitHubClient;

    private MockMvc mockMvc;
    private Long studentId;
    private Long projectId;
    private Long taskId;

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
        if (taskId != null) {
            jdbcTemplate.update("DELETE FROM tasks WHERE id = ?", taskId);
            taskId = null;
        }
        if (projectId != null) {
            projectRepository.deleteById(projectId);
            projectId = null;
        }
        connectionService.disconnectUser(studentId);
    }

    @Test
    void pullRequestCanBeAttachedOnceAndStatusSynchronizesWithoutChangingTaskCompletion() throws Exception {
        String studentToken = connectLinkAndCreateTask();

        mockMvc.perform(get("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(attachBody(GITHUB_PR_NUMBER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.githubPrId").value(GITHUB_PR_ID))
                .andExpect(jsonPath("$.data.number").value(GITHUB_PR_NUMBER))
                .andExpect(jsonPath("$.data.merged").value(false))
                .andExpect(jsonPath("$.data.repositoryFullName").value("kernel-org/alpha-repo"));

        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(attachBody(GITHUB_PR_NUMBER)))
                .andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM task_pull_requests WHERE task_id = ?", Integer.class, taskId)).isEqualTo(1);

        // A repository that is not linked to the task's project must be rejected.
        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoId\":4321,\"number\":42}"))
                .andExpect(status().isBadRequest());

        // Merging the pull request only updates its status; the task is still open.
        gitHubClient.merged = true;
        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests/sync", taskId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].merged").value(true))
                .andExpect(jsonPath("$.data[0].state").value("MERGED"));
        mockMvc.perform(get("/api/v1/tasks/{id}", taskId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        // Task completion stays an explicit action even when the PR is merged.
        mockMvc.perform(post("/api/v1/tasks/{id}/complete", taskId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"https://github.com/kernel-org/alpha-repo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        gitHubClient.merged = true;
        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests/sync", taskId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/tasks/{id}", taskId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        mockMvc.perform(delete("/api/v1/tasks/{id}/pull-requests/{associationId}", taskId,
                        associationId(studentToken))
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isNoContent());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM task_pull_requests WHERE task_id = ?", Integer.class, taskId)).isZero();
    }

    @Test
    void contributionPermissionAndGitHubConnectionAreRequiredToAttachPullRequests() throws Exception {
        String studentToken = connectLinkAndCreateTask();
        String outsiderToken = login("faculty@kernel.ac.in");

        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(attachBody(GITHUB_PR_NUMBER)))
                .andExpect(status().isForbidden());

        connectionService.disconnectUser(studentId);
        mockMvc.perform(post("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(attachBody(GITHUB_PR_NUMBER)))
                .andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM task_pull_requests WHERE task_id = ?", Integer.class, taskId)).isZero();
    }

    private String connectLinkAndCreateTask() throws Exception {
        String studentToken = login("student@kernel.ac.in");
        connectionService.connectUser(studentId, "stub-access-token",
                new GitHubIdentity(GITHUB_USER_ID, "kernel-user", null, null, null, null));
        projectId = createProject(studentToken);
        linkRepository(studentToken, projectId);

        Long sessionId = jdbcTemplate.queryForObject("""
                SELECT s.id FROM sessions s
                JOIN domains d ON d.id = s.domain_id
                WHERE d.name = 'Backend'
                ORDER BY s.id LIMIT 1
                """, Long.class);
        String leadToken = login("lead.backend@kernel.ac.in");
        String body = "{\"sessionId\":" + sessionId + ",\"projectId\":" + projectId
                + ",\"title\":\"PR task " + UUID.randomUUID()
                + "\",\"requirements\":[\"Attach a pull request\"],"
                + "\"verificationRequired\":false,\"assigneeId\":" + studentId + "}";
        String created = mockMvc.perform(post("/api/v1/tasks")
                        .header("Authorization", "Bearer " + leadToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        taskId = objectMapper.readTree(created).path("data").path("id").asLong();
        return studentToken;
    }

    private Long createProject(String token) throws Exception {
        Long domainId = jdbcTemplate.queryForObject("SELECT id FROM domains WHERE name = 'Backend'", Long.class);
        String body = "{\"name\":\"PR task project " + UUID.randomUUID()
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

    private void linkRepository(String token, Long id) throws Exception {
        mockMvc.perform(post("/api/v1/projects/{id}/github/repositories", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoId\":1234}"))
                .andExpect(status().isCreated());
    }

    private String attachBody(int number) {
        return "{\"githubRepoId\":1234,\"number\":" + number + "}";
    }

    private Long associationId(String token) throws Exception {
        String response = mockMvc.perform(get("/api/v1/tasks/{id}/pull-requests", taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").get(0).path("associationId").asLong();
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
        volatile boolean merged;

        @Override public String exchangeCodeForAccessToken(String code, String redirectUri, String codeVerifier) {
            return "stub-access-token";
        }
        @Override public GitHubIdentity getAuthenticatedUser(String accessToken) {
            return new GitHubIdentity(GITHUB_USER_ID, "kernel-user", null, null, null, null);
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
            return List.of();
        }
        @Override public GitHubPullRequest getPullRequest(String accessToken, String owner,
                                                          String repository, int number) {
            if (number != GITHUB_PR_NUMBER) {
                return null;
            }
            Instant created = Instant.parse("2026-10-01T09:00:00Z");
            Instant mergedAt = merged ? Instant.parse("2026-10-04T12:00:00Z") : null;
            return new GitHubPullRequest(GITHUB_PR_ID, GITHUB_PR_NUMBER, "Task linked PR",
                    "kernel-user", GITHUB_USER_ID, "https://github.com/kernel-org/alpha-repo/pull/42",
                    merged ? "MERGED" : "OPEN", false, merged, created,
                    mergedAt == null ? created : mergedAt, mergedAt, mergedAt);
        }
        void reset() {
            merged = false;
        }
    }
}

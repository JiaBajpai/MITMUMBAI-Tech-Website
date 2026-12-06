package com.mittechkernel.backend.modules.user;

import com.mittechkernel.backend.common.exception.UpstreamServiceException;
import com.mittechkernel.backend.common.github.GitHubClient;
import com.mittechkernel.backend.common.github.GitHubCommit;
import com.mittechkernel.backend.common.github.GitHubIdentity;
import com.mittechkernel.backend.common.github.GitHubRepository;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Reproduces the reported two-account OAuth scenario without talking to GitHub.
 *
 * <p>Two throwaway application users are created for every test so the real Super Admin
 * connection in the local database is never modified. A snapshot of the Super Admin
 * connection is compared before and after each test to prove it is preserved.</p>
 */
@SpringBootTest(properties = {
        "app.github.client-id=integration-client-id",
        "app.github.client-secret=integration-client-secret",
        "app.github.redirect-uri=http://localhost:8080/api/v1/github/oauth/callback",
        "app.github.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class GitHubOAuthOwnershipIntegrationTest {

    private static final long SHARED_GITHUB_ID = 9_100_000_001L;
    private static final long JANE_GITHUB_ID = 9_100_000_002L;
    private static final String PASSWORD_HASH =
            "$2b$12$0ZSBSEuc6v6CIZVeer94iukz/fusV5cPQtMjBRPLyq9V7f5ma1mJ6";
    private static final String TEST_EMAIL_PREFIX = "github-oauth-test-";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StubGitHubClient gitHubClient;

    private MockMvc mockMvc;
    private final Map<Long, String> emails = new ConcurrentHashMap<>();
    private Long ownerId;
    private Long janeId;
    private String ownerToken;
    private String janeToken;
    private List<String> superAdminConnectionBefore;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        deleteTestUsers();
        ownerId = createUser();
        janeId = createUser();
        ownerToken = login(emails.get(ownerId));
        janeToken = login(emails.get(janeId));
        gitHubClient.reset();
        superAdminConnectionBefore = superAdminConnectionSnapshot();
    }

    @AfterEach
    void tearDown() {
        deleteTestUsers();
        assertThat(superAdminConnectionSnapshot())
                .as("the existing Super Admin GitHub connection must be preserved")
                .isEqualTo(superAdminConnectionBefore);
    }

    @Test
    void callbackWorksWithoutJwtAndBindsConnectionToInitiatingUser() throws Exception {
        Initiated owner = initiate(ownerToken);

        MvcResult result = callback(owner, "shared-code", owner.state());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentType()).contains(MediaType.TEXT_HTML_VALUE);
        assertThat(result.getResponse().getContentAsString())
                .contains("GitHub connected", "kernel:github-oauth", "postMessage");
        assertThat(identityId(ownerId)).isEqualTo(SHARED_GITHUB_ID);
        assertThat(identityId(janeId)).isNull();
        assertThat(gitHubClient.exchangeCount).isEqualTo(1);
    }

    @Test
    void sameGithubIdentityCannotBeTakenOverByAnotherApplicationUser() throws Exception {
        Initiated owner = initiate(ownerToken);
        assertThat(callback(owner, "shared-code", owner.state()).getResponse().getStatus()).isEqualTo(200);
        String ownerCiphertext = credentialCiphertext(ownerId);

        Initiated jane = initiate(janeToken);
        MvcResult conflict = callback(jane, "shared-code", jane.state());

        assertThat(conflict.getResponse().getStatus()).isEqualTo(409);
        assertThat(conflict.getResponse().getContentAsString())
                .contains("GitHub connection failed", "already connected to another MIT TECH KERNEL account");
        assertThat(identityId(janeId)).isNull();
        assertThat(identityId(ownerId)).isEqualTo(SHARED_GITHUB_ID);
        assertThat(credentialCiphertext(ownerId)).isEqualTo(ownerCiphertext);
    }

    @Test
    void differentGithubIdentitiesCanBeConnectedIndependently() throws Exception {
        Initiated owner = initiate(ownerToken);
        assertThat(callback(owner, "shared-code", owner.state()).getResponse().getStatus()).isEqualTo(200);
        String ownerCiphertext = credentialCiphertext(ownerId);

        Initiated jane = initiate(janeToken);
        assertThat(callback(jane, "jane-code", jane.state()).getResponse().getStatus()).isEqualTo(200);

        assertThat(identityId(ownerId)).isEqualTo(SHARED_GITHUB_ID);
        assertThat(identityId(janeId)).isEqualTo(JANE_GITHUB_ID);
        assertThat(credentialCiphertext(ownerId)).isEqualTo(ownerCiphertext);
        assertThat(credentialCiphertext(janeId)).isNotBlank();
    }

    @Test
    void missingMismatchedAndReplayedStateAreRejected() throws Exception {
        Initiated owner = initiate(ownerToken);

        MvcResult missingState = mockMvc.perform(get("/api/v1/github/oauth/callback")
                        .session(owner.session()).param("code", "shared-code"))
                .andReturn();
        assertThat(missingState.getResponse().getStatus()).isEqualTo(400);
        assertThat(missingState.getResponse().getContentAsString()).contains("state is required");

        MvcResult mismatched = callback(owner, "shared-code", "attacker-state");
        assertThat(mismatched.getResponse().getStatus()).isEqualTo(400);
        assertThat(mismatched.getResponse().getContentAsString()).contains("Invalid GitHub callback state");

        assertThat(callback(owner, "shared-code", owner.state()).getResponse().getStatus()).isEqualTo(200);

        MvcResult replayed = callback(owner, "shared-code", owner.state());
        assertThat(replayed.getResponse().getStatus()).isEqualTo(400);
        assertThat(replayed.getResponse().getContentAsString()).contains("Invalid GitHub callback state");
        assertThat(gitHubClient.exchangeCount).isEqualTo(1);
    }

    @Test
    void disconnectOnlyRemovesTheCurrentUsersConnection() throws Exception {
        Initiated owner = initiate(ownerToken);
        assertThat(callback(owner, "shared-code", owner.state()).getResponse().getStatus()).isEqualTo(200);
        Initiated jane = initiate(janeToken);
        assertThat(callback(jane, "jane-code", jane.state()).getResponse().getStatus()).isEqualTo(200);

        mockMvc.perform(delete("/api/v1/me/github/connect")
                        .header("Authorization", "Bearer " + janeToken))
                .andExpect(status().isNoContent());

        assertThat(identityId(ownerId)).isEqualTo(SHARED_GITHUB_ID);
        assertThat(identityId(janeId)).isNull();
        mockMvc.perform(get("/api/v1/me/github/status")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connected").value(true));
        mockMvc.perform(get("/api/v1/me/github/status")
                        .header("Authorization", "Bearer " + janeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connected").value(false));
    }

    @Test
    void upstreamFailureDoesNotPersistAPartialConnection() throws Exception {
        Initiated owner = initiate(ownerToken);

        MvcResult result = callback(owner, "upstream-failure", owner.state());

        assertThat(result.getResponse().getStatus()).isEqualTo(502);
        assertThat(result.getResponse().getContentAsString()).contains("GitHub connection failed");
        assertThat(identityId(ownerId)).isNull();
        assertThat(credentialCiphertext(ownerId)).isNull();
    }

    @Test
    void existingSuperAdminConnectionSurvivesOtherUsersOAuthFlows() throws Exception {
        assumeTrue(!superAdminConnectionBefore.isEmpty(), "no existing Super Admin connection to preserve");

        Initiated owner = initiate(ownerToken);
        assertThat(callback(owner, "shared-code", owner.state()).getResponse().getStatus()).isEqualTo(200);
        Initiated jane = initiate(janeToken);
        assertThat(callback(jane, "jane-code", jane.state()).getResponse().getStatus()).isEqualTo(200);

        assertThat(superAdminConnectionSnapshot()).isEqualTo(superAdminConnectionBefore);
    }

    private record Initiated(String state, MockHttpSession session) {
    }

    private Initiated initiate(String token) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/me/github/connect")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        return new Initiated(body.path("data").path("state").asText(), session);
    }

    private MvcResult callback(Initiated initiated, String code, String state) throws Exception {
        var request = get("/api/v1/github/oauth/callback")
                .session(initiated.session())
                .param("code", code);
        if (state != null) request.param("state", state);
        return mockMvc.perform(request).andReturn();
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

    private Long createUser() {
        String email = TEST_EMAIL_PREFIX + UUID.randomUUID() + "@example.test";
        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, name, password_hash, program, active)
                VALUES (?, 'GitHub OAuth Test User', ?, 'TECHNICAL', TRUE)
                RETURNING id
                """, Long.class, email, PASSWORD_HASH);
        jdbcTemplate.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'STUDENT')", id);
        emails.put(id, email);
        return id;
    }

    private void deleteTestUsers() {
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE ?", TEST_EMAIL_PREFIX + "%@example.test");
    }

    private Long identityId(Long userId) {
        return jdbcTemplate.query("SELECT github_user_id FROM github_identities WHERE user_id = ?",
                (org.springframework.jdbc.core.ResultSetExtractor<Long>) rs -> rs.next() ? rs.getLong(1) : null, userId);
    }

    private String credentialCiphertext(Long userId) {
        return jdbcTemplate.query(
                "SELECT encode(access_token_ciphertext, 'base64') FROM github_credentials WHERE user_id = ?",
                (org.springframework.jdbc.core.ResultSetExtractor<String>) rs -> rs.next() ? rs.getString(1) : null, userId);
    }

    private List<String> superAdminConnectionSnapshot() {
        return jdbcTemplate.query("""
                SELECT u.id::text || '|' || gi.github_user_id::text || '|' || gi.github_login || '|' ||
                       gi.updated_at::text || '|' || COALESCE(encode(gc.access_token_ciphertext, 'base64'), '')
                FROM users u
                JOIN github_identities gi ON gi.user_id = u.id
                LEFT JOIN github_credentials gc ON gc.user_id = u.id
                WHERE u.email = 'superadmin@kernel.ac.in'
                ORDER BY gi.github_user_id
                """, (rs, rowNum) -> rs.getString(1));
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        StubGitHubClient stubGitHubClient() {
            return new StubGitHubClient();
        }
    }

    static class StubGitHubClient implements GitHubClient {
        volatile int exchangeCount;

        void reset() {
            exchangeCount = 0;
        }

        @Override
        public String exchangeCodeForAccessToken(String code, String redirectUri, String codeVerifier) {
            exchangeCount++;
            if ("upstream-failure".equals(code)) {
                throw new UpstreamServiceException("GitHub authorization could not be completed.");
            }
            return "token-" + code;
        }

        @Override
        public GitHubIdentity getAuthenticatedUser(String accessToken) {
            if (accessToken.endsWith("jane-code")) {
                return new GitHubIdentity(JANE_GITHUB_ID, "jane-login", "Jane Doe", null, null,
                        "https://github.com/jane-login");
            }
            return new GitHubIdentity(SHARED_GITHUB_ID, "shared-login", "Shared Account", null, null,
                    "https://github.com/shared-login");
        }

        @Override
        public List<GitHubRepository> listAccessibleRepositories(String accessToken) {
            return List.of();
        }

        @Override
        public GitHubRepository getRepository(String accessToken, Long repositoryId) {
            return null;
        }

        @Override
        public List<GitHubCommit> listCommits(String accessToken, String owner, String repository) {
            return List.of();
        }
    }
}

package com.mittechkernel.backend.modules.user.controller;

import com.mittechkernel.backend.common.exception.ApiException;
import com.mittechkernel.backend.common.response.ApiResponse;
import com.mittechkernel.backend.modules.user.dto.GitHubConnectionResponse;
import com.mittechkernel.backend.modules.user.dto.GitHubConnectionStatusResponse;
import com.mittechkernel.backend.modules.user.service.GitHubConnectionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1")
public class GitHubConnectionController {

    private final GitHubConnectionService gitHubConnectionService;
    private final List<String> postMessageOrigins;

    public GitHubConnectionController(GitHubConnectionService gitHubConnectionService,
                                      @Value("${app.cors.allowed-origins}") List<String> allowedOrigins) {
        this.gitHubConnectionService = gitHubConnectionService;
        this.postMessageOrigins = allowedOrigins.stream()
                .filter(origin -> origin.startsWith("http://") || origin.startsWith("https://"))
                .toList();
    }

    @PostMapping("/me/github/connect")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<GitHubConnectionResponse>> connect(HttpServletRequest request,
                                                                        HttpSession session) {
        GitHubConnectionResponse response = gitHubConnectionService.initiateConnection(session);
        return ResponseEntity.ok(ApiResponse.success(response, request));
    }

    @GetMapping("/me/github/status")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<GitHubConnectionStatusResponse>> status(HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.success(gitHubConnectionService.getStatus(), request));
    }

    @DeleteMapping("/me/github/connect")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> disconnect() {
        gitHubConnectionService.disconnectCurrentUser();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/github/oauth/callback")
    public ResponseEntity<String> callback(@RequestParam(required = false) String code,
                                           @RequestParam(required = false) String state,
                                           @RequestParam(required = false) String error,
                                           HttpSession session) {
        try {
            gitHubConnectionService.validateCallback(code, state, error, session);
            return callbackPage(200, true, "Your GitHub account is now connected.");
        } catch (ApiException failure) {
            return callbackPage(failure.getStatus(), false, failure.getMessage());
        }
    }

    private ResponseEntity<String> callbackPage(int status, boolean success, String message) {
        String title = success ? "GitHub connected" : "GitHub connection failed";
        String targets = postMessageOrigins.stream()
                .map(origin -> "\"" + escapeJavaScript(origin) + "\"")
                .collect(Collectors.joining(","));
        String html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + title + "</title></head>"
                + "<body><main><h1>" + title + "</h1><p>" + escapeHtml(message) + "</p>"
                + "<p>You can close this window and return to MIT TECH KERNEL.</p></main>"
                + "<script>(function(){var targets=[" + targets + "];"
                + "var payload={type:'kernel:github-oauth',status:'" + (success ? "success" : "error") + "'};"
                + "if(window.opener){for(var i=0;i<targets.length;i++){try{window.opener.postMessage(payload,targets[i]);}catch(e){}}"
                + "window.setTimeout(function(){window.close();},100);}})();</script></body></html>";
        return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML)
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'")
                .body(html);
    }

    private String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private String escapeJavaScript(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "").replace("\n", "");
    }
}

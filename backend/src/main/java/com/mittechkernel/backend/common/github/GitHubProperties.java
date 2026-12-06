package com.mittechkernel.backend.common.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.github")
public class GitHubProperties {

    private String clientId = "";
    private String clientSecret = "";
    private String redirectUri = "http://localhost:8080/api/v1/github/oauth/callback";
    private String scope = "read:user";
    private String oauthAuthorizeUrl = "https://github.com/login/oauth/authorize";
    private String oauthTokenUrl = "https://github.com/login/oauth/access_token";
    private String apiUrl = "https://api.github.com";
    private String tokenEncryptionKey = "";
    private long syncTtlSeconds = 300;
    private boolean scheduledSyncEnabled = false;
    private long scheduledSyncIntervalMs = 900000;

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    public String getRedirectUri() {
        return redirectUri;
    }

    public void setRedirectUri(String redirectUri) {
        this.redirectUri = redirectUri;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getOauthAuthorizeUrl() {
        return oauthAuthorizeUrl;
    }

    public void setOauthAuthorizeUrl(String oauthAuthorizeUrl) {
        this.oauthAuthorizeUrl = oauthAuthorizeUrl;
    }

    public String getOauthTokenUrl() {
        return oauthTokenUrl;
    }

    public void setOauthTokenUrl(String oauthTokenUrl) {
        this.oauthTokenUrl = oauthTokenUrl;
    }

    public String getApiUrl() {
        return apiUrl;
    }

    public void setApiUrl(String apiUrl) {
        this.apiUrl = apiUrl;
    }

    public String getTokenEncryptionKey() {
        return tokenEncryptionKey;
    }

    public void setTokenEncryptionKey(String tokenEncryptionKey) {
        this.tokenEncryptionKey = tokenEncryptionKey;
    }

    public long getSyncTtlSeconds() {
        return syncTtlSeconds;
    }

    public void setSyncTtlSeconds(long syncTtlSeconds) {
        this.syncTtlSeconds = syncTtlSeconds;
    }

    public boolean isScheduledSyncEnabled() {
        return scheduledSyncEnabled;
    }

    public void setScheduledSyncEnabled(boolean scheduledSyncEnabled) {
        this.scheduledSyncEnabled = scheduledSyncEnabled;
    }

    public long getScheduledSyncIntervalMs() {
        return scheduledSyncIntervalMs;
    }

    public void setScheduledSyncIntervalMs(long scheduledSyncIntervalMs) {
        this.scheduledSyncIntervalMs = scheduledSyncIntervalMs;
    }
}

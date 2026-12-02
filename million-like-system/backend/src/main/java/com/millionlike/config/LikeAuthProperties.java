package com.millionlike.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 鉴权配置：
 * - mode=static：本地演示静态令牌 userId -> token；
 * - mode=jwt：生产资源服务器模式，令牌由外部 IdP 签发；
 * - revocation-*：基于 Redis 的后端可控吊销配置。
 */
@Component
@ConfigurationProperties(prefix = "like.auth")
public class LikeAuthProperties {

    private String mode = "static";
    private boolean revocationEnabled = true;
    private long revocationTtlSeconds = 86400L;
    private long revocationCacheTtlMs = 5000L;
    private Jwt jwt = new Jwt();
    private Map<String, String> tokens = new LinkedHashMap<>();

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public boolean isRevocationEnabled() {
        return revocationEnabled;
    }

    public void setRevocationEnabled(boolean revocationEnabled) {
        this.revocationEnabled = revocationEnabled;
    }

    public long getRevocationTtlSeconds() {
        return revocationTtlSeconds;
    }

    public void setRevocationTtlSeconds(long revocationTtlSeconds) {
        this.revocationTtlSeconds = revocationTtlSeconds;
    }

    public long getRevocationCacheTtlMs() {
        return revocationCacheTtlMs;
    }

    public void setRevocationCacheTtlMs(long revocationCacheTtlMs) {
        this.revocationCacheTtlMs = revocationCacheTtlMs;
    }

    public Jwt getJwt() {
        return jwt;
    }

    public void setJwt(Jwt jwt) {
        this.jwt = jwt;
    }

    public Map<String, String> getTokens() {
        return tokens;
    }

    public void setTokens(Map<String, String> tokens) {
        this.tokens = tokens;
    }

    public String resolveUserId(String token) {
        for (Map.Entry<String, String> entry : tokens.entrySet()) {
            if (entry.getValue().equals(token)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public static class Jwt {
        private String audience = "million-like";

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }
    }
}

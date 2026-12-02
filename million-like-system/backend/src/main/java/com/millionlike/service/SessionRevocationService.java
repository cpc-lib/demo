package com.millionlike.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.millionlike.config.LikeAuthProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/**
 * 后端可控吊销：
 * Redis 记录 userId 的吊销生效时间，早于该时间签发的 JWT 全部失效。
 * 本地短 TTL 缓存降低每请求 Redis 开销；吊销时主动刷新本节点缓存。
 */
@Service
public class SessionRevocationService {

    private static final String KEY_PREFIX = "auth:revoked-before:";

    private final StringRedisTemplate redisTemplate;
    private final LikeAuthProperties properties;
    private final Cache<String, Long> revokedBeforeCache;

    public SessionRevocationService(StringRedisTemplate redisTemplate, LikeAuthProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.revokedBeforeCache = Caffeine.newBuilder()
                .maximumSize(100_000)
                .expireAfterWrite(Duration.ofMillis(Math.max(1000L, properties.getRevocationCacheTtlMs())))
                .build();
    }

    public void revokeAllBefore(String userId, Instant effectiveAt) {
        long epochSecond = effectiveAt.getEpochSecond();
        redisTemplate.opsForValue().set(
                KEY_PREFIX + userId,
                String.valueOf(epochSecond),
                Duration.ofSeconds(Math.max(60L, properties.getRevocationTtlSeconds()))
        );
        revokedBeforeCache.put(userId, epochSecond);
    }

    public boolean isRevoked(String userId, Instant issuedAt) {
        if (issuedAt == null) {
            // 缺少签发时间无法判断，按不安全处理
            return true;
        }
        long revokedBefore = revokedBefore(userId);
        return revokedBefore > 0 && issuedAt.getEpochSecond() <= revokedBefore;
    }

    private long revokedBefore(String userId) {
        Long cached = revokedBeforeCache.getIfPresent(userId);
        if (cached != null) {
            return cached;
        }
        String raw = redisTemplate.opsForValue().get(KEY_PREFIX + userId);
        long value = 0L;
        if (raw != null) {
            try {
                value = Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
                value = 0L;
            }
        }
        revokedBeforeCache.put(userId, value);
        return value;
    }
}

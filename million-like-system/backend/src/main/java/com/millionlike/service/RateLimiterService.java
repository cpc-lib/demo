package com.millionlike.service;

import com.millionlike.config.LikeEngineProperties;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 用户维度轻量级令牌桶限流（防刷赞脚本与突发恶意流量）
 */
@Service
public class RateLimiterService {

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;

        Bucket(double capacity, long now) {
            this.tokens = capacity;
            this.lastRefillNanos = now;
        }
    }

    private final int limitPerSec;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong rejectedCount = new AtomicLong(0);

    public RateLimiterService(LikeEngineProperties properties) {
        this.limitPerSec = Math.max(1, properties.getUserRateLimitPerSec());
    }

    public boolean tryAcquire(String userId) {
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(userId, k -> new Bucket(limitPerSec, now));
        synchronized (bucket) {
            double elapsedSec = (now - bucket.lastRefillNanos) / 1_000_000_000.0;
            if (elapsedSec > 0) {
                bucket.tokens = Math.min(limitPerSec, bucket.tokens + elapsedSec * limitPerSec);
                bucket.lastRefillNanos = now;
            }
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                return true;
            }
            rejectedCount.incrementAndGet();
            return false;
        }
    }

    public long getRejectedCount() {
        return rejectedCount.get();
    }
}

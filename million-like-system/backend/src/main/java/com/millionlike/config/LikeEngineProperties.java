package com.millionlike.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "like.engine")
public class LikeEngineProperties {

    private String mode = "local";
    private int shardCount = 64;
    private int countShardCount = 16;
    private long flushIntervalMs = 2000L;
    private int flushBatchSize = 500;
    private long l1CacheTtlMs = 1500L;
    private int userRateLimitPerSec = 8;
    private int reconcileBatchSize = 200;

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public int getShardCount() {
        return shardCount;
    }

    public void setShardCount(int shardCount) {
        this.shardCount = shardCount;
    }

    public int getCountShardCount() {
        return countShardCount;
    }

    public void setCountShardCount(int countShardCount) {
        this.countShardCount = countShardCount;
    }

    public long getFlushIntervalMs() {
        return flushIntervalMs;
    }

    public void setFlushIntervalMs(long flushIntervalMs) {
        this.flushIntervalMs = flushIntervalMs;
    }

    public int getFlushBatchSize() {
        return flushBatchSize;
    }

    public void setFlushBatchSize(int flushBatchSize) {
        this.flushBatchSize = flushBatchSize;
    }

    public long getL1CacheTtlMs() {
        return l1CacheTtlMs;
    }

    public void setL1CacheTtlMs(long l1CacheTtlMs) {
        this.l1CacheTtlMs = l1CacheTtlMs;
    }

    public int getUserRateLimitPerSec() {
        return userRateLimitPerSec;
    }

    public void setUserRateLimitPerSec(int userRateLimitPerSec) {
        this.userRateLimitPerSec = userRateLimitPerSec;
    }

    public int getReconcileBatchSize() {
        return reconcileBatchSize;
    }

    public void setReconcileBatchSize(int reconcileBatchSize) {
        this.reconcileBatchSize = reconcileBatchSize;
    }
}

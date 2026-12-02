package com.millionlike.dto;

public record StressTestResult(
        long targetId,
        int totalRequests,
        int uniqueUsers,
        int concurrency,
        int effectiveChanges,
        int idempotentSkips,
        long elapsedMs,
        double qps,
        double p95Ms,
        double p99Ms,
        long finalLikeCount,
        int pendingBufferSize
) {
}

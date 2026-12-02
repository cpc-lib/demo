package com.millionlike.dto;

import com.millionlike.engine.WriteBehindFlushService;

import java.util.List;

public record SystemMetricsDto(
        String engineMode,
        int shardCount,
        long totalReadRequests,
        long totalWriteRequests,
        long rateLimitedRequests,
        double l1CacheHitRate,
        long l1CacheSize,
        int pendingBufferSize,
        long totalEnqueuedOps,
        long totalCoalescedOps,
        long totalFlushBatches,
        long totalDbRecordsWritten,
        double peakShavingRatio,
        List<WriteBehindFlushService.FlushLogEntry> recentFlushes
) {
}

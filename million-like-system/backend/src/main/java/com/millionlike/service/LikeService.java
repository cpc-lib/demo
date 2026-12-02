package com.millionlike.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import com.millionlike.config.LikeEngineProperties;
import com.millionlike.domain.ContentItemEntity;
import com.millionlike.domain.LikeCountEntity;
import com.millionlike.dto.*;
import com.millionlike.engine.LikeStorageEngine;
import com.millionlike.engine.WriteBehindFlushService;
import com.millionlike.repository.ContentItemRepository;
import com.millionlike.repository.LikeCountRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class LikeService {

    private final LikeStorageEngine storageEngine;
    private final WriteBehindFlushService flushService;
    private final RateLimiterService rateLimiterService;
    private final Cache<String, Long> l1CountCache;
    private final ContentItemRepository contentRepository;
    private final LikeCountRepository likeCountRepository;
    private final LikeEngineProperties properties;

    private final AtomicLong totalReadRequests = new AtomicLong(0);
    private final AtomicLong totalWriteRequests = new AtomicLong(0);

    public LikeService(
            LikeStorageEngine storageEngine,
            WriteBehindFlushService flushService,
            RateLimiterService rateLimiterService,
            Cache<String, Long> l1CountCache,
            ContentItemRepository contentRepository,
            LikeCountRepository likeCountRepository,
            LikeEngineProperties properties
    ) {
        this.storageEngine = storageEngine;
        this.flushService = flushService;
        this.rateLimiterService = rateLimiterService;
        this.l1CountCache = l1CountCache;
        this.contentRepository = contentRepository;
        this.likeCountRepository = likeCountRepository;
        this.properties = properties;
    }

    /**
     * 核心点赞 / 取消点赞入口：
     * 1. 用户级令牌桶防刷限流
     * 2. L2 存储引擎原子切换 (Redis Lua / 分片内存)
     * 3. 同步刷新 L1 Caffeine 热点计数缓存
     * 4. 异步写入 Write-Behind 聚合缓冲，削峰批量落库
     */
    public LikeActionResponse toggleLike(String userId, LikeActionRequest req, boolean bypassRateLimit) {
        totalWriteRequests.incrementAndGet();
        if (!bypassRateLimit && !rateLimiterService.tryAcquire(userId)) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "操作过于频繁，已触发用户级防刷限流，请稍后再试"
            );
        }

        long startNs = System.nanoTime();
        LikeStorageEngine.ToggleResult result = storageEngine.toggleLike(
                req.bizType(), req.targetId(), userId, req.like()
        );

        String cacheKey = cacheKey(req.bizType(), req.targetId());
        l1CountCache.put(cacheKey, result.currentCount());

        if (result.changed()) {
            flushService.enqueue(req.bizType(), req.targetId(), userId, result.liked(), result.currentCount());
        }

        double latencyMs = (System.nanoTime() - startNs) / 1_000_000.0;
        return new LikeActionResponse(
                req.bizType(),
                req.targetId(),
                userId,
                result.liked(),
                result.changed(),
                result.currentCount(),
                result.shardIndex(),
                round2(latencyMs)
        );
    }

    /**
     * 批量查询内容列表的点赞状态与点赞数（先走 L1 Caffeine 热点计数，未命中再批量回源 L2）
     */
    public List<FeedItemDto> getFeedWithLikeStatus(String userId) {
        totalReadRequests.incrementAndGet();
        List<ContentItemEntity> items = contentRepository.findAllByOrderByIdAsc();
        if (items.isEmpty()) {
            return List.of();
        }

        String bizType = "POST";
        List<Long> targetIds = items.stream().map(ContentItemEntity::getId).toList();

        // L1 热点计数优先命中
        Map<Long, Long> counts = new HashMap<>(targetIds.size());
        List<Long> missedIds = new ArrayList<>();
        for (Long id : targetIds) {
            Long cached = l1CountCache.getIfPresent(cacheKey(bizType, id));
            if (cached != null) {
                counts.put(id, cached);
            } else {
                missedIds.add(id);
            }
        }
        if (!missedIds.isEmpty()) {
            Map<Long, Long> fromL2 = storageEngine.batchGetCounts(bizType, missedIds);
            for (Long id : missedIds) {
                long val = fromL2.getOrDefault(id, 0L);
                counts.put(id, val);
                l1CountCache.put(cacheKey(bizType, id), val);
            }
        }

        Map<Long, Boolean> likedMap = storageEngine.batchIsLiked(bizType, targetIds, userId);

        List<FeedItemDto> result = new ArrayList<>(items.size());
        for (ContentItemEntity item : items) {
            long persistedCount = likeCountRepository
                    .findByBizTypeAndTargetId(item.getBizType(), item.getId())
                    .map(LikeCountEntity::getLikeCount)
                    .orElse(0L);

            result.add(new FeedItemDto(
                    item.getId(),
                    item.getBizType(),
                    item.getTitle(),
                    item.getSummary(),
                    item.getAuthor(),
                    item.getTag(),
                    item.getCreatedAt(),
                    counts.getOrDefault(item.getId(), 0L),
                    likedMap.getOrDefault(item.getId(), false),
                    persistedCount
            ));
        }
        return result;
    }

    /**
     * 内置高并发压测引擎：模拟 N 并发线程、M 个独立用户向同一热点目标突发点赞
     */
    public StressTestResult runStressTest(StressTestRequest req) {
        int total = req.totalRequests();
        int threads = req.concurrency();
        int uniqueUsers = req.uniqueUsers();
        String batchPrefix = "stress_" + System.currentTimeMillis() + "_u";

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(total);
        AtomicInteger effectiveChanges = new AtomicInteger(0);
        AtomicInteger idempotentSkips = new AtomicInteger(0);
        double[] latencies = new double[total];

        long wallStart = System.nanoTime();
        for (int i = 0; i < total; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    String uid = batchPrefix + (idx % uniqueUsers);
                    LikeActionResponse resp = toggleLike(
                            uid,
                            new LikeActionRequest(req.bizType(), req.targetId(), true),
                            true
                    );
                    latencies[idx] = resp.latencyMs();
                    if (resp.changed()) {
                        effectiveChanges.incrementAndGet();
                    } else {
                        idempotentSkips.incrementAndGet();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }

        long elapsedMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);
        Arrays.sort(latencies);
        double p95 = latencies[Math.min(total - 1, (int) (total * 0.95))];
        double p99 = latencies[Math.min(total - 1, (int) (total * 0.99))];
        double qps = (total * 1000.0) / elapsedMs;

        long finalCount = storageEngine.getCount(req.bizType(), req.targetId());
        return new StressTestResult(
                req.targetId(),
                total,
                uniqueUsers,
                threads,
                effectiveChanges.get(),
                idempotentSkips.get(),
                elapsedMs,
                round2(qps),
                round2(p95),
                round2(p99),
                finalCount,
                flushService.getPendingBufferSize()
        );
    }

    public SystemMetricsDto getSystemMetrics() {
        CacheStats stats = l1CountCache.stats();
        double hitRate = stats.requestCount() == 0 ? 100.0 : round2(stats.hitRate() * 100.0);

        long enqueued = flushService.getTotalEnqueuedOps();
        long batches = flushService.getTotalFlushBatches();
        double peakShavingRatio = (enqueued == 0 || batches == 0)
                ? 0.0
                : round2(Math.max(0.0, (1.0 - (double) batches / enqueued) * 100.0));

        return new SystemMetricsDto(
                storageEngine.engineName(),
                properties.getShardCount(),
                totalReadRequests.get(),
                totalWriteRequests.get(),
                rateLimiterService.getRejectedCount(),
                hitRate,
                l1CountCache.estimatedSize(),
                flushService.getPendingBufferSize(),
                enqueued,
                flushService.getTotalCoalescedOps(),
                batches,
                flushService.getTotalDbRecordsWritten(),
                peakShavingRatio,
                flushService.getRecentFlushLogs()
        );
    }

    public WriteBehindFlushService.FlushLogEntry triggerManualFlush() {
        return flushService.flushNow();
    }

    private String cacheKey(String bizType, long targetId) {
        return bizType + ":" + targetId;
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}

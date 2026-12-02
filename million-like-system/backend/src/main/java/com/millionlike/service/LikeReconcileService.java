package com.millionlike.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.millionlike.config.LikeEngineProperties;
import com.millionlike.domain.LikeCountEntity;
import com.millionlike.engine.LikeStorageEngine;
import com.millionlike.engine.WriteBehindFlushService;
import com.millionlike.repository.LikeCountRepository;
import com.millionlike.repository.LikeRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 点赞数据定时对账：
 * 1. 先刷盘，保证 DB 中已反映当前引擎计数；
 * 2. 每轮只抽取最近活跃的 N 个目标（可配置），避免百万内容下全表扫描；
 * 3. 以 DB 点赞明细 (status = 1) 的用户数分组计数，与存储引擎聚合计数比对；
 * 4. 引擎计数偏低说明关系集合/计数键丢失，按明细重建用户分片集合与计数基线；
 * 5. 引擎计数偏高（可能是刷盘后新写入）仅记录日志，避免误删有效数据。
 */
@Service
public class LikeReconcileService {

    private static final Logger log = LoggerFactory.getLogger(LikeReconcileService.class);
    private static final int REBUILD_PAGE_SIZE = 2000;

    private final LikeStorageEngine storageEngine;
    private final WriteBehindFlushService flushService;
    private final LikeCountRepository likeCountRepository;
    private final LikeRecordRepository likeRecordRepository;
    private final Cache<String, Long> l1CountCache;
    private final LikeEngineProperties properties;

    public LikeReconcileService(
            LikeStorageEngine storageEngine,
            WriteBehindFlushService flushService,
            LikeCountRepository likeCountRepository,
            LikeRecordRepository likeRecordRepository,
            Cache<String, Long> l1CountCache,
            LikeEngineProperties properties
    ) {
        this.storageEngine = storageEngine;
        this.flushService = flushService;
        this.likeCountRepository = likeCountRepository;
        this.likeRecordRepository = likeRecordRepository;
        this.l1CountCache = l1CountCache;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${like.engine.reconcile-interval-ms:60000}",
            initialDelayString = "${like.engine.reconcile-interval-ms:60000}"
    )
    public void scheduledReconcile() {
        try {
            reconcile();
        } catch (RuntimeException ex) {
            log.error("Like reconciliation failed", ex);
        }
    }

    public void reconcile() {
        flushService.flushNow();

        int batchSize = Math.max(10, properties.getReconcileBatchSize());
        // 只对账最近活跃的目标，保证单轮开销恒定；冷目标的计数在启动时由 DB 回填
        List<LikeCountEntity> targets = likeCountRepository
                .findAllByOrderByUpdatedAtDesc(PageRequest.of(0, batchSize));
        if (targets.isEmpty()) {
            return;
        }

        Map<String, Map<Long, Long>> dbCounts = loadDbLikedCounts(targets);
        List<DriftCandidate> candidates = new ArrayList<>();
        for (LikeCountEntity target : targets) {
            String bizType = target.getBizType();
            long targetId = target.getTargetId();
            long dbLikedCount = dbCounts.getOrDefault(bizType, Map.of()).getOrDefault(targetId, 0L);
            long engineCount = storageEngine.getCount(bizType, targetId);
            if (engineCount == dbLikedCount) {
                continue;
            }
            if (engineCount > dbLikedCount) {
                log.debug("Like count ahead of detail records, skip repair: biz={}, target={}, engine={}, db={}",
                        bizType, targetId, engineCount, dbLikedCount);
                continue;
            }
            candidates.add(new DriftCandidate(bizType, targetId));
        }
        if (candidates.isEmpty()) {
            return;
        }

        // 再刷一次盘，排除对账窗口内尚未落库的正常点赞/取消，避免把正常变更误判为丢数据
        flushService.flushNow();

        int repaired = 0;
        for (DriftCandidate candidate : candidates) {
            if (flushService.isTargetPending(candidate.bizType(), candidate.targetId())) {
                continue;
            }
            long dbLikedCount = likeRecordRepository.countLikedByBizTypeAndTargetId(
                    candidate.bizType(), candidate.targetId());
            long engineCount = storageEngine.getCount(candidate.bizType(), candidate.targetId());
            if (engineCount >= dbLikedCount) {
                continue;
            }
            repairTarget(candidate.bizType(), candidate.targetId(), dbLikedCount);
            repaired++;
        }
        if (repaired > 0) {
            log.warn("Like reconciliation repaired {} targets whose engine count was lower than DB detail", repaired);
        }
    }

    private Map<String, Map<Long, Long>> loadDbLikedCounts(List<LikeCountEntity> targets) {
        Map<String, List<Long>> targetIdsByBizType = new HashMap<>();
        for (LikeCountEntity target : targets) {
            targetIdsByBizType
                    .computeIfAbsent(target.getBizType(), k -> new ArrayList<>())
                    .add(target.getTargetId());
        }

        Map<String, Map<Long, Long>> result = new HashMap<>();
        for (Map.Entry<String, List<Long>> entry : targetIdsByBizType.entrySet()) {
            Map<Long, Long> counts = new HashMap<>();
            for (Object[] row : likeRecordRepository
                    .countLikedGroupedByBizTypeAndTargetIds(entry.getKey(), entry.getValue())) {
                counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
            result.put(entry.getKey(), counts);
        }
        return result;
    }

    private void repairTarget(String bizType, long targetId, long dbLikedCount) {
        log.warn("Repairing lost like data: biz={}, target={}, dbLiked={}", bizType, targetId, dbLikedCount);
        storageEngine.resetTarget(bizType, targetId);

        int page = 0;
        while (true) {
            List<String> userIds = likeRecordRepository.findLikedUserIds(
                    bizType, targetId, PageRequest.of(page, REBUILD_PAGE_SIZE));
            if (userIds.isEmpty()) {
                break;
            }
            storageEngine.restoreLikedUsers(bizType, targetId, userIds);
            if (userIds.size() < REBUILD_PAGE_SIZE) {
                break;
            }
            page++;
        }

        storageEngine.seedCount(bizType, targetId, dbLikedCount);
        l1CountCache.put(bizType + ":" + targetId, dbLikedCount);

        likeCountRepository.findByBizTypeAndTargetId(bizType, targetId).ifPresent(row -> {
            row.setLikeCount(dbLikedCount);
            row.setUpdatedAt(Instant.now());
            likeCountRepository.save(row);
        });
    }

    private record DriftCandidate(String bizType, long targetId) {
    }
}

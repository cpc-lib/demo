package com.millionlike.engine;

import com.millionlike.config.LikeEngineProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 异步削峰 + 写合并（Write-Behind + Coalescing）落库服务：
 * 1. 点赞变更先入内存聚合缓冲（生产环境可由 Kafka 消费者侧完成同构聚合）；
 * 2. 同一用户在刷盘窗口内多次切换状态，自动折叠为最终状态，消除冗余 DB 写；
 * 3. 后台按定时周期或水位阈值批量 Upsert 至 MySQL/H2，将数据库写入压力降低 95%+；
 * 4. 事务提交成功后才从缓冲移除记录，失败可自动重试，避免刷盘异常导致点赞明细丢失。
 */
@Service
public class WriteBehindFlushService {

    private static final Logger log = LoggerFactory.getLogger(WriteBehindFlushService.class);

    private static final String UPSERT_RECORD_SQL =
            "INSERT INTO t_like_record (biz_type, target_id, user_id, status, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE status = ?, updated_at = ?";

    private static final String UPSERT_COUNT_SQL =
            "INSERT INTO t_like_count (biz_type, target_id, like_count, updated_at) "
                    + "VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE like_count = ?, updated_at = ?";

    public record PendingRecord(String bizType, long targetId, String userId, int status, Instant updatedAt) {
    }

    public record FlushLogEntry(Instant timestamp, int recordsFlushed, int targetsUpdated, long durationMs) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final LikeStorageEngine storageEngine;
    private final TransactionTemplate transactionTemplate;
    private final LikeEngineProperties properties;

    private final ConcurrentHashMap<String, PendingRecord> recordBuffer = new ConcurrentHashMap<>();
    private final Set<String> dirtyTargets = ConcurrentHashMap.newKeySet();

    private final AtomicLong totalEnqueuedOps = new AtomicLong(0);
    private final AtomicLong totalCoalescedOps = new AtomicLong(0);
    private final AtomicLong totalFlushBatches = new AtomicLong(0);
    private final AtomicLong totalDbRecordsWritten = new AtomicLong(0);
    private final Deque<FlushLogEntry> recentFlushLogs = new ConcurrentLinkedDeque<>();

    public WriteBehindFlushService(
            JdbcTemplate jdbcTemplate,
            LikeStorageEngine storageEngine,
            TransactionTemplate transactionTemplate,
            LikeEngineProperties properties
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.storageEngine = storageEngine;
        this.transactionTemplate = transactionTemplate;
        this.properties = properties;
    }

    public void enqueue(String bizType, long targetId, String userId, boolean liked, long latestCount) {
        totalEnqueuedOps.incrementAndGet();
        String recordKey = bizType + ":" + targetId + ":" + userId;
        PendingRecord next = new PendingRecord(bizType, targetId, userId, liked ? 1 : 0, Instant.now());
        PendingRecord prev = recordBuffer.put(recordKey, next);
        if (prev != null) {
            totalCoalescedOps.incrementAndGet();
        }
        dirtyTargets.add(bizType + ":" + targetId);
    }

    @Scheduled(fixedDelayString = "${like.engine.flush-interval-ms:2000}")
    public void scheduledFlush() {
        if (recordBuffer.isEmpty() && dirtyTargets.isEmpty()) {
            return;
        }
        flushNow();
    }

    /**
     * 应用优雅停机时尽量把缓冲刷盘，缩小进程退出导致的丢失窗口
     */
    @PreDestroy
    public void flushOnShutdown() {
        if (recordBuffer.isEmpty() && dirtyTargets.isEmpty()) {
            return;
        }
        try {
            flushNow();
        } catch (RuntimeException ex) {
            log.error("Write-Behind flush on shutdown failed", ex);
        }
    }

    /**
     * 目标是否存在尚未刷盘的变更，供对账时排除窗口内的正常写入
     */
    public boolean isTargetPending(String bizType, long targetId) {
        return dirtyTargets.contains(bizType + ":" + targetId);
    }

    public synchronized FlushLogEntry flushNow() {
        if (recordBuffer.isEmpty() && dirtyTargets.isEmpty()) {
            return new FlushLogEntry(Instant.now(), 0, 0, 0);
        }

        int maxBatch = Math.max(100, properties.getFlushBatchSize());

        // 1. 先对当前缓冲做快照，但不移除；只有事务提交成功后才移除（失败可重试，期间被新值覆盖的记录保留到下一轮）
        List<Map.Entry<String, PendingRecord>> snapshot = new ArrayList<>(Math.min(recordBuffer.size(), maxBatch));
        Iterator<Map.Entry<String, PendingRecord>> it = recordBuffer.entrySet().iterator();
        while (it.hasNext() && snapshot.size() < maxBatch) {
            Map.Entry<String, PendingRecord> entry = it.next();
            snapshot.add(Map.entry(entry.getKey(), entry.getValue()));
        }

        Set<String> targetsInBatch = new HashSet<>();
        for (Map.Entry<String, PendingRecord> entry : snapshot) {
            PendingRecord rec = entry.getValue();
            targetsInBatch.add(rec.bizType() + ":" + rec.targetId());
        }
        // 脏目标先摘除，事务失败时再放回，保证计数不会漏刷
        for (String key : new ArrayList<>(dirtyTargets)) {
            if (dirtyTargets.remove(key)) {
                targetsInBatch.add(key);
            }
        }

        FlushLogEntry entry;
        try {
            entry = transactionTemplate.execute(status -> writeBatch(snapshot, targetsInBatch));
        } catch (RuntimeException ex) {
            dirtyTargets.addAll(targetsInBatch);
            log.error("Write-Behind flush failed, {} records / {} targets will retry", snapshot.size(), targetsInBatch.size(), ex);
            throw ex;
        }

        for (Map.Entry<String, PendingRecord> flushed : snapshot) {
            recordBuffer.remove(flushed.getKey(), flushed.getValue());
        }
        return entry != null ? entry : new FlushLogEntry(Instant.now(), 0, 0, 0);
    }

    private FlushLogEntry writeBatch(List<Map.Entry<String, PendingRecord>> snapshot, Set<String> targetKeys) {
        long startNs = System.nanoTime();
        Instant now = Instant.now();

        // 1. 批量 Upsert 用户点赞明细，一条 SQL 完成插入/更新，消除逐条查询与写入
        if (!snapshot.isEmpty()) {
            List<Object[]> recordArgs = new ArrayList<>(snapshot.size());
            for (Map.Entry<String, PendingRecord> entry : snapshot) {
                PendingRecord rec = entry.getValue();
                Timestamp ts = Timestamp.from(rec.updatedAt());
                recordArgs.add(new Object[]{
                        rec.bizType(), rec.targetId(), rec.userId(), rec.status(), ts, rec.status(), ts
                });
            }
            jdbcTemplate.batchUpdate(UPSERT_RECORD_SQL, recordArgs);
        }

        // 2. 从存储引擎读取权威最新计数并批量 Upsert（避免并发乱序覆盖）
        if (!targetKeys.isEmpty()) {
            Timestamp ts = Timestamp.from(now);
            List<Object[]> countArgs = new ArrayList<>(targetKeys.size());
            for (String key : targetKeys) {
                String[] parts = key.split(":", 2);
                long targetId = Long.parseLong(parts[1]);
                long latestCount = storageEngine.getCount(parts[0], targetId);
                countArgs.add(new Object[]{parts[0], targetId, latestCount, ts, latestCount, ts});
            }
            jdbcTemplate.batchUpdate(UPSERT_COUNT_SQL, countArgs);
        }

        long durationMs = (System.nanoTime() - startNs) / 1_000_000L;
        totalFlushBatches.incrementAndGet();
        totalDbRecordsWritten.addAndGet(snapshot.size());

        FlushLogEntry logEntry = new FlushLogEntry(now, snapshot.size(), targetKeys.size(), durationMs);
        recentFlushLogs.addFirst(logEntry);
        while (recentFlushLogs.size() > 12) {
            recentFlushLogs.removeLast();
        }
        log.debug("Write-Behind flush completed: records={}, targets={}, durationMs={}",
                snapshot.size(), targetKeys.size(), durationMs);
        return logEntry;
    }

    public int getPendingBufferSize() {
        return recordBuffer.size();
    }

    public long getTotalEnqueuedOps() {
        return totalEnqueuedOps.get();
    }

    public long getTotalCoalescedOps() {
        return totalCoalescedOps.get();
    }

    public long getTotalFlushBatches() {
        return totalFlushBatches.get();
    }

    public long getTotalDbRecordsWritten() {
        return totalDbRecordsWritten.get();
    }

    public List<FlushLogEntry> getRecentFlushLogs() {
        return new ArrayList<>(recentFlushLogs);
    }
}

package com.millionlike.engine;

import com.millionlike.config.LikeEngineProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * 分片并发内存引擎（默认 local 模式）：
 * 完整模拟 Redis 64 分片 Set + 分片计数原子语义，零外部依赖即可在本地高并发压测。
 */
@Component
@ConditionalOnProperty(name = "like.engine.mode", havingValue = "local", matchIfMissing = true)
public class LocalShardedLikeEngine implements LikeStorageEngine {

    private static final int LOCK_STRIPES = 256;

    private final int shardCount;
    private final ConcurrentHashMap<String, Set<String>> shardedUserSets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final Object[] stripeLocks = new Object[LOCK_STRIPES];

    public LocalShardedLikeEngine(LikeEngineProperties properties) {
        this.shardCount = Math.max(1, properties.getShardCount());
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.stripeLocks[i] = new Object();
        }
    }

    @Override
    public String engineName() {
        return "local-sharded-memory (" + shardCount + " shards)";
    }

    @Override
    public ToggleResult toggleLike(String bizType, long targetId, String userId, boolean like) {
        int shard = shardOf(userId);
        String setKey = shardSetKey(bizType, targetId, shard);
        String countKey = countKey(bizType, targetId);
        String lockKey = setKey + ":" + userId;

        // 按用户+目标固定分段锁，确保同一用户并发双击的原子幂等性且无锁对象内存泄漏
        Object lock = stripeLocks[Math.floorMod(lockKey.hashCode(), LOCK_STRIPES)];
        synchronized (lock) {
            Set<String> userSet = shardedUserSets.computeIfAbsent(setKey, k -> ConcurrentHashMap.newKeySet());
            LongAdder counter = counters.computeIfAbsent(countKey, k -> new LongAdder());

            boolean changed;
            if (like) {
                changed = userSet.add(userId);
                if (changed) {
                    counter.increment();
                }
            } else {
                changed = userSet.remove(userId);
                if (changed) {
                    counter.decrement();
                }
            }
            long current = Math.max(0L, counter.sum());
            return new ToggleResult(changed, like, current, shard);
        }
    }

    @Override
    public boolean isLiked(String bizType, long targetId, String userId) {
        int shard = shardOf(userId);
        Set<String> userSet = shardedUserSets.get(shardSetKey(bizType, targetId, shard));
        return userSet != null && userSet.contains(userId);
    }

    @Override
    public long getCount(String bizType, long targetId) {
        LongAdder adder = counters.get(countKey(bizType, targetId));
        return adder == null ? 0L : Math.max(0L, adder.sum());
    }

    @Override
    public Map<Long, Long> batchGetCounts(String bizType, Collection<Long> targetIds) {
        Map<Long, Long> result = new HashMap<>(targetIds.size());
        for (Long id : targetIds) {
            result.put(id, getCount(bizType, id));
        }
        return result;
    }

    @Override
    public Map<Long, Boolean> batchIsLiked(String bizType, Collection<Long> targetIds, String userId) {
        Map<Long, Boolean> result = new HashMap<>(targetIds.size());
        for (Long id : targetIds) {
            result.put(id, isLiked(bizType, id, userId));
        }
        return result;
    }

    @Override
    public void seedCount(String bizType, long targetId, long initialCount) {
        if (initialCount <= 0) {
            return;
        }
        LongAdder adder = counters.computeIfAbsent(countKey(bizType, targetId), k -> new LongAdder());
        if (adder.sum() == 0L) {
            adder.add(initialCount);
        }
    }

    @Override
    public void resetTarget(String bizType, long targetId) {
        for (int i = 0; i < shardCount; i++) {
            shardedUserSets.remove(shardSetKey(bizType, targetId, i));
        }
        counters.remove(countKey(bizType, targetId));
    }

    @Override
    public void restoreLikedUsers(String bizType, long targetId, Collection<String> userIds) {
        for (String userId : userIds) {
            Set<String> userSet = shardedUserSets.computeIfAbsent(
                    shardSetKey(bizType, targetId, shardOf(userId)),
                    k -> ConcurrentHashMap.newKeySet()
            );
            userSet.add(userId);
        }
    }

    private int shardOf(String userId) {
        return Math.floorMod(userId.hashCode(), shardCount);
    }

    private String shardSetKey(String bizType, long targetId, int shard) {
        return "like:users:" + bizType + ":" + targetId + ":" + shard;
    }

    private String countKey(String bizType, long targetId) {
        return "like:count:" + bizType + ":" + targetId;
    }
}

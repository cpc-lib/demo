package com.millionlike.engine;

import com.millionlike.config.LikeEngineProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 生产级 Redis 分片 + Lua 原子脚本引擎：
 * 1. 点赞关系按 userId 哈希分片 (默认 64 分片)，消除百万级点赞下的 BigKey / HotKey 问题；
 * 2. 计数拆为「存量基线 + 分片增量」，增量按 userId 哈希落到 16 个 Key，
 *    避免单条爆款内容的计数全部打到同一个 Key 形成 HotKey；
 * 3. 通过 Lua 脚本单次 RTT 原子完成「SISMEMBER 查重 + SADD/SREM + 分片增量 INCR/DECR」，杜绝并发竞态。
 */
@Component
@ConditionalOnProperty(name = "like.engine.mode", havingValue = "redis")
public class RedisLuaLikeEngine implements LikeStorageEngine {

    private final StringRedisTemplate redisTemplate;
    private final int shardCount;
    private final int countShardCount;
    private final DefaultRedisScript<List> toggleScript;

    public RedisLuaLikeEngine(StringRedisTemplate redisTemplate, LikeEngineProperties properties) {
        this.redisTemplate = redisTemplate;
        this.shardCount = Math.max(1, properties.getShardCount());
        this.countShardCount = Math.max(1, properties.getCountShardCount());
        this.toggleScript = new DefaultRedisScript<>();
        this.toggleScript.setLocation(new ClassPathResource("lua/like_toggle.lua"));
        this.toggleScript.setResultType(List.class);
    }

    @Override
    public String engineName() {
        return "redis-lua-sharded (" + shardCount + " shards, " + countShardCount + " count shards)";
    }

    @Override
    public ToggleResult toggleLike(String bizType, long targetId, String userId, boolean like) {
        int shard = shardOf(userId);
        int countShard = countShardOf(userId);
        // 所有 Key 共享 {bizType:targetId} hash tag，Cluster 下落在同一 slot，Lua 才能原子执行并一次聚合出总数
        List<String> keys = new ArrayList<>(countShardCount + 2);
        keys.add(shardSetKey(bizType, targetId, shard));
        keys.add(countKey(bizType, targetId));
        for (int i = 0; i < countShardCount; i++) {
            keys.add(deltaCountKey(bizType, targetId, i));
        }
        List<?> res = redisTemplate.execute(
                toggleScript, keys, userId, like ? "1" : "0", String.valueOf(countShard));
        if (res == null || res.size() < 3) {
            throw new IllegalStateException("Redis Lua script returned unexpected result");
        }
        boolean changed = ((Number) res.get(0)).longValue() == 1L;
        boolean liked = ((Number) res.get(1)).longValue() == 1L;
        long currentCount = Math.max(0L, ((Number) res.get(2)).longValue());
        return new ToggleResult(changed, liked, currentCount, shard);
    }

    @Override
    public boolean isLiked(String bizType, long targetId, String userId) {
        int shard = shardOf(userId);
        Boolean member = redisTemplate.opsForSet().isMember(shardSetKey(bizType, targetId, shard), userId);
        return Boolean.TRUE.equals(member);
    }

    @Override
    public long getCount(String bizType, long targetId) {
        List<String> keys = new ArrayList<>(countShardCount + 1);
        keys.add(countKey(bizType, targetId));
        for (int i = 0; i < countShardCount; i++) {
            keys.add(deltaCountKey(bizType, targetId, i));
        }
        return Math.max(0L, sumCounts(redisTemplate.opsForValue().multiGet(keys), 0, keys.size()));
    }

    @Override
    public Map<Long, Long> batchGetCounts(String bizType, Collection<Long> targetIds) {
        // 每个目标的 Base + 分片增量都在同一 slot，但不同目标跨 slot；
        // 因此按目标逐个 MGET，避免 Cluster 下跨 slot 批量读报错
        Map<Long, Long> result = new HashMap<>(targetIds.size());
        for (Long targetId : targetIds) {
            result.put(targetId, getCount(bizType, targetId));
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
        // 基线只写一次，增量由 Lua 脚本维护，重启/存量数据均不会重复计数
        redisTemplate.opsForValue().setIfAbsent(countKey(bizType, targetId), String.valueOf(initialCount));
    }

    @Override
    public void resetTarget(String bizType, long targetId) {
        List<String> keys = new ArrayList<>(shardCount + countShardCount + 1);
        for (int i = 0; i < shardCount; i++) {
            keys.add(shardSetKey(bizType, targetId, i));
        }
        keys.add(countKey(bizType, targetId));
        for (int i = 0; i < countShardCount; i++) {
            keys.add(deltaCountKey(bizType, targetId, i));
        }
        redisTemplate.delete(keys);
    }

    @Override
    public void restoreLikedUsers(String bizType, long targetId, Collection<String> userIds) {
        Map<Integer, List<String>> byShard = new HashMap<>();
        for (String userId : userIds) {
            byShard.computeIfAbsent(shardOf(userId), k -> new ArrayList<>()).add(userId);
        }
        for (Map.Entry<Integer, List<String>> entry : byShard.entrySet()) {
            redisTemplate.opsForSet().add(
                    shardSetKey(bizType, targetId, entry.getKey()),
                    entry.getValue().toArray(new String[0])
            );
        }
    }

    private long sumCounts(List<String> values, int offset, int length) {
        long total = 0L;
        for (int i = 0; i < length; i++) {
            int idx = offset + i;
            String raw = (values != null && idx < values.size()) ? values.get(idx) : null;
            if (raw != null) {
                total += Long.parseLong(raw);
            }
        }
        return total;
    }

    private int shardOf(String userId) {
        return Math.floorMod(userId.hashCode(), shardCount);
    }

    private int countShardOf(String userId) {
        return Math.floorMod(userId.hashCode(), countShardCount);
    }

    private String shardSetKey(String bizType, long targetId, int shard) {
        return "like:users:{" + bizType + ":" + targetId + "}:" + shard;
    }

    private String countKey(String bizType, long targetId) {
        return "like:count:{" + bizType + ":" + targetId + "}";
    }

    private String deltaCountKey(String bizType, long targetId, int countShard) {
        return "like:delta:{" + bizType + ":" + targetId + "}:" + countShard;
    }
}

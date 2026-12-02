package com.millionlike.engine;

import java.util.Collection;
import java.util.Map;

/**
 * 百万级点赞存储引擎抽象层：
 * 支持本地分片并发引擎 (local) 与 生产级 Redis 分片 + Lua 原子脚本引擎 (redis) 无缝切换
 */
public interface LikeStorageEngine {

    record ToggleResult(boolean changed, boolean liked, long currentCount, int shardIndex) {
    }

    String engineName();

    ToggleResult toggleLike(String bizType, long targetId, String userId, boolean like);

    boolean isLiked(String bizType, long targetId, String userId);

    long getCount(String bizType, long targetId);

    Map<Long, Long> batchGetCounts(String bizType, Collection<Long> targetIds);

    Map<Long, Boolean> batchIsLiked(String bizType, Collection<Long> targetIds, String userId);

    void seedCount(String bizType, long targetId, long initialCount);

    /**
     * 清空指定目标的点赞关系与计数，供对账修复时重建使用
     */
    void resetTarget(String bizType, long targetId);

    /**
     * 批量回填已点赞用户关系，供对账修复时重建使用
     */
    void restoreLikedUsers(String bizType, long targetId, Collection<String> userIds);
}

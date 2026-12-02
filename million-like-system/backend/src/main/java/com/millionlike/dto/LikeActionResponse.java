package com.millionlike.dto;

public record LikeActionResponse(
        String bizType,
        long targetId,
        String userId,
        boolean liked,
        boolean changed,
        long likeCount,
        int shardIndex,
        double latencyMs
) {
}

package com.millionlike.dto;

import java.time.Instant;

public record FeedItemDto(
        long id,
        String bizType,
        String title,
        String summary,
        String author,
        String tag,
        Instant createdAt,
        long likeCount,
        boolean liked,
        long persistedCount
) {
}

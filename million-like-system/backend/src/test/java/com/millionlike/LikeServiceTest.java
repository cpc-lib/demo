package com.millionlike;

import com.millionlike.dto.FeedItemDto;
import com.millionlike.dto.LikeActionRequest;
import com.millionlike.dto.LikeActionResponse;
import com.millionlike.dto.StressTestRequest;
import com.millionlike.dto.StressTestResult;
import com.millionlike.engine.WriteBehindFlushService;
import com.millionlike.service.LikeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class LikeServiceTest {

    @Autowired
    private LikeService likeService;

    @Test
    void toggleLikeShouldBeIdempotentAndFlushCleanly() {
        long targetId = 1L;

        LikeActionResponse first = likeService.toggleLike("junit_user_1", new LikeActionRequest("POST", targetId, true), true);
        assertThat(first.changed()).isTrue();
        assertThat(first.liked()).isTrue();

        // 重复点赞应保持幂等，计数不再增加
        LikeActionResponse duplicate = likeService.toggleLike("junit_user_1", new LikeActionRequest("POST", targetId, true), true);
        assertThat(duplicate.changed()).isFalse();
        assertThat(duplicate.likeCount()).isEqualTo(first.likeCount());

        // 取消点赞
        LikeActionResponse unlike = likeService.toggleLike("junit_user_1", new LikeActionRequest("POST", targetId, false), true);
        assertThat(unlike.changed()).isTrue();
        assertThat(unlike.liked()).isFalse();
        assertThat(unlike.likeCount()).isEqualTo(first.likeCount() - 1);

        // 手动触发 Write-Behind 刷盘
        likeService.triggerManualFlush();
        assertThat(likeService.getSystemMetrics().totalFlushBatches()).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void concurrentStressTestShouldDeduplicateExactUniqueUsersAndFlushConsistently() {
        StressTestResult result = likeService.runStressTest(
                new StressTestRequest("POST", 2L, 1200, 16, 650)
        );
        // 1200 次并发请求、650 个独立用户：严格只有 650 次有效变更，550 次幂等拦截
        assertThat(result.effectiveChanges()).isEqualTo(650);
        assertThat(result.idempotentSkips()).isEqualTo(550);
        assertThat(result.qps()).isGreaterThan(0);

        // 分批刷盘：每批都应准确上报 targetsUpdated >= 1，且最终落库计数与缓存一致
        while (likeService.getSystemMetrics().pendingBufferSize() > 0) {
            WriteBehindFlushService.FlushLogEntry log = likeService.triggerManualFlush();
            assertThat(log.recordsFlushed()).isGreaterThan(0);
            assertThat(log.targetsUpdated()).isGreaterThanOrEqualTo(1);
        }

        FeedItemDto item2 = likeService.getFeedWithLikeStatus("junit_checker").stream()
                .filter(it -> it.id() == 2L)
                .findFirst()
                .orElseThrow();
        assertThat(item2.persistedCount()).isEqualTo(item2.likeCount());
    }
}

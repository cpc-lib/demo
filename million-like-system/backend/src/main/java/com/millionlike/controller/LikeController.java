package com.millionlike.controller;

import com.millionlike.config.CurrentUserId;
import com.millionlike.dto.*;
import com.millionlike.engine.WriteBehindFlushService;
import com.millionlike.service.LikeService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class LikeController {

    private final LikeService likeService;
    private final boolean stressTestEnabled;

    public LikeController(LikeService likeService,
                          @Value("${like.stress-test.enabled:true}") boolean stressTestEnabled) {
        this.likeService = likeService;
        this.stressTestEnabled = stressTestEnabled;
    }

    @GetMapping("/feed")
    public List<FeedItemDto> getFeed(@CurrentUserId String userId) {
        return likeService.getFeedWithLikeStatus(userId);
    }

    @PostMapping("/likes/toggle")
    public LikeActionResponse toggleLike(@CurrentUserId String userId,
                                         @Valid @RequestBody LikeActionRequest request) {
        return likeService.toggleLike(userId, request, false);
    }

    @PreAuthorize("hasRole('OPS')")
    @PostMapping("/stress-test")
    public StressTestResult runStressTest(@Valid @RequestBody StressTestRequest request) {
        if (!stressTestEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "压测接口已关闭");
        }
        return likeService.runStressTest(request);
    }

    @GetMapping({"/system-status", "/metrics"})
    public SystemMetricsDto getMetrics() {
        return likeService.getSystemMetrics();
    }

    @PreAuthorize("hasRole('OPS')")
    @PostMapping({"/system-status/flush", "/metrics/flush"})
    public WriteBehindFlushService.FlushLogEntry manualFlush() {
        return likeService.triggerManualFlush();
    }
}

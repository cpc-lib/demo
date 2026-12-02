package com.millionlike.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record StressTestRequest(
        @NotBlank String bizType,
        @NotNull Long targetId,
        @Min(100) @Max(50000) int totalRequests,
        @Min(1) @Max(64) int concurrency,
        @Min(10) @Max(50000) int uniqueUsers
) {
}

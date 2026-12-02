package com.millionlike.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record LikeActionRequest(
        @NotBlank String bizType,
        @NotNull Long targetId,
        boolean like
) {
}

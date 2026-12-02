package com.millionlike.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(
        name = "t_like_count",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_biz_target",
                columnNames = {"biz_type", "target_id"}
        )
)
public class LikeCountEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "biz_type", nullable = false, length = 32)
    private String bizType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Column(name = "like_count", nullable = false)
    private long likeCount;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public LikeCountEntity() {
    }

    public LikeCountEntity(String bizType, Long targetId, long likeCount, Instant updatedAt) {
        this.bizType = bizType;
        this.targetId = targetId;
        this.likeCount = likeCount;
        this.updatedAt = updatedAt;
    }

    public Long getId() {
        return id;
    }

    public String getBizType() {
        return bizType;
    }

    public Long getTargetId() {
        return targetId;
    }

    public long getLikeCount() {
        return likeCount;
    }

    public void setLikeCount(long likeCount) {
        this.likeCount = likeCount;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}

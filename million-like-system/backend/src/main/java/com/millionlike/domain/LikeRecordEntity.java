package com.millionlike.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(
        name = "t_like_record",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_biz_target_user",
                columnNames = {"biz_type", "target_id", "user_id"}
        )
)
public class LikeRecordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "biz_type", nullable = false, length = 32)
    private String bizType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /**
     * 1 = 已点赞, 0 = 已取消
     */
    @Column(nullable = false)
    private int status;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public LikeRecordEntity() {
    }

    public LikeRecordEntity(String bizType, Long targetId, String userId, int status, Instant updatedAt) {
        this.bizType = bizType;
        this.targetId = targetId;
        this.userId = userId;
        this.status = status;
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

    public String getUserId() {
        return userId;
    }

    public int getStatus() {
        return status;
    }

    public void setStatus(int status) {
        this.status = status;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}

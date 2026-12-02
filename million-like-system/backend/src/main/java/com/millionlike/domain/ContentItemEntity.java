package com.millionlike.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "t_content_item")
public class ContentItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "biz_type", nullable = false, length = 32)
    private String bizType;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 500)
    private String summary;

    @Column(nullable = false, length = 64)
    private String author;

    @Column(nullable = false, length = 32)
    private String tag;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public ContentItemEntity() {
    }

    public ContentItemEntity(String bizType, String title, String summary, String author, String tag) {
        this.bizType = bizType;
        this.title = title;
        this.summary = summary;
        this.author = author;
        this.tag = tag;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getBizType() {
        return bizType;
    }

    public String getTitle() {
        return title;
    }

    public String getSummary() {
        return summary;
    }

    public String getAuthor() {
        return author;
    }

    public String getTag() {
        return tag;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

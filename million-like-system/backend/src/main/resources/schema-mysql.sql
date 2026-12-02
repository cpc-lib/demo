-- 生产级 MySQL 表结构设计 (支持按 target_id 哈希分 64/256 张表)
CREATE DATABASE IF NOT EXISTS million_like DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE million_like;

-- 1. 演示内容表
CREATE TABLE IF NOT EXISTS t_content_item (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    biz_type    VARCHAR(32)  NOT NULL COMMENT '业务类型: POST / VIDEO / COMMENT',
    title       VARCHAR(200) NOT NULL,
    summary     VARCHAR(500) NOT NULL,
    author      VARCHAR(64)  NOT NULL,
    tag         VARCHAR(32)  NOT NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_biz_created (biz_type, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='内容实体表';

-- 2. 点赞关系明细表 (生产按 target_id % 64 分表)
CREATE TABLE IF NOT EXISTS t_like_record (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    biz_type    VARCHAR(32)  NOT NULL COMMENT '业务类型',
    target_id   BIGINT       NOT NULL COMMENT '目标内容 ID',
    user_id     VARCHAR(64)  NOT NULL COMMENT '用户 ID',
    status      TINYINT      NOT NULL COMMENT '1=已点赞, 0=已取消',
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_biz_target_user (biz_type, target_id, user_id),
    KEY idx_user_biz_updated (user_id, biz_type, updated_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户点赞关系明细表';

-- 3. 点赞汇总计数表 (冷数据回源 + 离线对账基准表)
CREATE TABLE IF NOT EXISTS t_like_count (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    biz_type    VARCHAR(32)  NOT NULL,
    target_id   BIGINT       NOT NULL,
    like_count  BIGINT       NOT NULL DEFAULT 0,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_biz_target (biz_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='内容点赞汇总计数表';

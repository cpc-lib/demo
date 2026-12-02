package com.millionlike.config;

import com.millionlike.domain.ContentItemEntity;
import com.millionlike.domain.LikeCountEntity;
import com.millionlike.engine.LikeStorageEngine;
import com.millionlike.repository.ContentItemRepository;
import com.millionlike.repository.LikeCountRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 启动时初始化高并发演示内容与初始热点基数
 */
@Component
public class DataInitializer implements CommandLineRunner {

    private final ContentItemRepository contentRepository;
    private final LikeCountRepository likeCountRepository;
    private final LikeStorageEngine storageEngine;

    public DataInitializer(
            ContentItemRepository contentRepository,
            LikeCountRepository likeCountRepository,
            LikeStorageEngine storageEngine
    ) {
        this.contentRepository = contentRepository;
        this.likeCountRepository = likeCountRepository;
        this.storageEngine = storageEngine;
    }

    @Override
    public void run(String... args) {
        if (contentRepository.count() == 0) {
            List<ContentItemEntity> seeds = List.of(
                    new ContentItemEntity(
                            "POST",
                            "百万级热点事件：Redis 64 分片 + Lua 原子脚本实战复盘",
                            "通过将单条爆款内容的点赞集合按 userId 哈希拆分为 64 个分片 Set，结合 Lua 脚本单 RTT 完成查重、写入与计数，彻底消除 BigKey 与并发双击竞态。",
                            "架构组 · 林深",
                            "热点治理"
                    ),
                    new ContentItemEntity(
                            "POST",
                            "从 10W QPS 到 200 次 DB 写入：Write-Behind 写合并削峰设计",
                            "写请求落缓存后进入内存/MQ 聚合缓冲区，同一用户在刷盘周期内重复切换仅保留最终态，定时批量 Upsert 入库，削峰比可达 99%。",
                            "中间件 · 陈默",
                            "异步削峰"
                    ),
                    new ContentItemEntity(
                            "POST",
                            "前端 0ms 体感点赞：React 乐观更新与防抖意图合并",
                            "点击即反馈，连续狂点自动折叠为最终状态，若最终意图与服务端已确认状态一致则直接免发请求，异常或触发限流时平滑回滚。",
                            "前端体验 · 苏晚",
                            "前端交互"
                    ),
                    new ContentItemEntity(
                            "POST",
                            "Caffeine L1 本地缓存如何帮 Redis 抗住百万级 Feed 读流量",
                            "在应用节点引入 1.5s 短 TTL 的 Caffeine 本地计数缓存，将爆款内容的高频计数读取拦截在 JVM 堆内，显著降低 Redis 集群网卡与 CPU 压力。",
                            "性能工程 · 周远",
                            "多级缓存"
                    )
            );
            List<ContentItemEntity> saved = contentRepository.saveAll(seeds);
            long[] initialCounts = {1_024_880L, 486_320L, 128_950L, 64_210L};
            Instant now = Instant.now();
            for (int i = 0; i < saved.size(); i++) {
                ContentItemEntity item = saved.get(i);
                long base = initialCounts[i % initialCounts.length];
                likeCountRepository.save(new LikeCountEntity(item.getBizType(), item.getId(), base, now));
                storageEngine.seedCount(item.getBizType(), item.getId(), base);
            }
        } else {
            // 非空数据库重启时将持久化计数分页回源至缓存引擎，避免百万内容一次性加载
            int page = 0;
            while (true) {
                List<LikeCountEntity> counts = likeCountRepository
                        .findAll(PageRequest.of(page, 1000))
                        .getContent();
                for (LikeCountEntity count : counts) {
                    storageEngine.seedCount(count.getBizType(), count.getTargetId(), count.getLikeCount());
                }
                if (counts.size() < 1000) {
                    break;
                }
                page++;
            }
        }
    }
}

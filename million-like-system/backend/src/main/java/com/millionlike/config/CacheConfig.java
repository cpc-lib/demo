package com.millionlike.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class CacheConfig {

    /**
     * L1 本地热点计数缓存：抗住百万级读 QPS，避免热点内容打穿 Redis
     */
    @Bean
    public Cache<String, Long> likeCountL1Cache(LikeEngineProperties properties) {
        return Caffeine.newBuilder()
                .maximumSize(100_000)
                .expireAfterWrite(Duration.ofMillis(properties.getL1CacheTtlMs()))
                .recordStats()
                .build();
    }
}

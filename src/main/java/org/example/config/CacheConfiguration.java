package org.example.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.time.Duration;
import java.util.List;

@Configuration
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 1)
public class CacheConfiguration {

    public static final String FOODS_LIST_CACHE = "foods:list";
    public static final String FOODS_DETAIL_CACHE = "foods:detail";
    public static final String FOODS_SEARCH_CACHE = "foods:search";

    @Bean
    public CacheManager cacheManager(
            @Value("${app.cache.foods.ttl-seconds:30}") long ttlSeconds,
            @Value("${app.cache.foods.list-max-size:200}") long listMaxSize,
            @Value("${app.cache.foods.detail-max-size:2000}") long detailMaxSize,
            @Value("${app.cache.foods.search-max-size:2000}") long searchMaxSize) {
        Duration ttl = Duration.ofSeconds(Math.max(1, ttlSeconds));
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
                buildCache(FOODS_LIST_CACHE, ttl, listMaxSize),
                buildCache(FOODS_DETAIL_CACHE, ttl, detailMaxSize),
                buildCache(FOODS_SEARCH_CACHE, ttl, searchMaxSize)
        ));
        return manager;
    }

    private static CaffeineCache buildCache(String name, Duration ttl, long maxSize) {
        return new CaffeineCache(name, Caffeine.newBuilder()
                .expireAfterWrite(ttl)
                .maximumSize(Math.max(1, maxSize))
                .recordStats()
                .build());
    }
}

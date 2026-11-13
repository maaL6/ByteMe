package org.example.config;

import org.example.service.FoodService.FoodMenuChanged;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.event.TransactionalEventListener;

@Configuration(proxyBeanMethods = false)
@EnableCaching
class MenuCacheConfiguration {

    @Bean
    MenuCacheInvalidation menuCacheInvalidation(CacheManager caches) {
        return new MenuCacheInvalidation(caches);
    }

    record MenuCacheInvalidation(CacheManager caches) {

        @TransactionalEventListener
        public void invalidate(FoodMenuChanged event) {
            Cache details = caches.getCache("menuDetails");
            if (details != null) details.evictIfPresent(event.foodId());

            // A write may change the category or visibility, so clear every cached list.
            Cache lists = caches.getCache("menuLists");
            if (lists != null) lists.invalidate();
        }
    }
}

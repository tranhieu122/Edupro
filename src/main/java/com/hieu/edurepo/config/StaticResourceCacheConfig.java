package com.hieu.edurepo.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;

/**
 * Cấu hình HTTP Cache-Control tối ưu cho tài nguyên tĩnh (CSS, JS, ảnh, thư viện vendor).
 * Khi {@code spring.web.resources.cache.period=0} (profile dev), không ép cache để thuận tiện phát triển.
 */
@Configuration
public class StaticResourceCacheConfig implements WebMvcConfigurer {

    private final long defaultCacheSeconds;

    public StaticResourceCacheConfig(
            @Value("${spring.web.resources.cache.period:0}") long defaultCacheSeconds) {
        this.defaultCacheSeconds = Math.max(0L, defaultCacheSeconds);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (defaultCacheSeconds <= 0) {
            return;
        }
        CacheControl vendorCache = CacheControl.maxAge(Duration.ofDays(7)).cachePublic();
        CacheControl appAssetCache = CacheControl.maxAge(Duration.ofSeconds(defaultCacheSeconds))
                .cachePublic()
                .mustRevalidate();

        registry.addResourceHandler("/js/vendor/**")
                .addResourceLocations("classpath:/static/js/vendor/")
                .setCacheControl(vendorCache);
        registry.addResourceHandler("/images/**")
                .addResourceLocations("classpath:/static/images/")
                .setCacheControl(vendorCache);
        registry.addResourceHandler("/css/**", "/js/**")
                .addResourceLocations("classpath:/static/css/", "classpath:/static/js/")
                .setCacheControl(appAssetCache);
    }
}

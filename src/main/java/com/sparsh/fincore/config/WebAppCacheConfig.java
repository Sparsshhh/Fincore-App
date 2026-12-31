package com.sparsh.fincore.config;

import java.time.Duration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Decision 0053: browsers keep the web app's scripts, styles and fonts. Vite puts a hash of the content in each file
 * name, so a new build has new names and an old copy is never wrong. The page itself, which names those files, and every
 * API answer keep Spring Security's default: never stored.
 */
@Configuration
public class WebAppCacheConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}

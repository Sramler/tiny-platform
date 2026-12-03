package com.tiny.platform.boot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The single target runtime composition root.
 *
 * <p>Runtime composition is owned here; domain implementations live in the
 * feature modules assembled by this application.</p>
 */
@EnableAsync
@EnableScheduling
@SpringBootApplication(exclude = {
    DataRedisAutoConfiguration.class,
    DataRedisRepositoriesAutoConfiguration.class
})
@ComponentScan(
    basePackages = "com.tiny.platform",
    excludeFilters = {
        @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
        @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
    }
)
@EntityScan(basePackages = "com.tiny.platform")
@EnableJpaRepositories(
    basePackages = "com.tiny.platform",
    excludeFilters = @ComponentScan.Filter(
        type = FilterType.REGEX,
        pattern = "com\\.tiny\\.platform\\.infrastructure\\.scheduling\\.repository\\..*"
    )
)
public class TinyPlatformBootApplication {

    public static void main(String[] args) {
        SpringApplication.run(TinyPlatformBootApplication.class, args);
    }
}

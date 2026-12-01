package com.ayush.waypoint.config;

import com.ayush.waypoint.filter.RateLimitFilter;
import com.ayush.waypoint.service.DistributedBuckets;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class RateLimitConfig {

    /**
     * Redis-backed buckets shared across replicas. Absent when disabled with
     * {@code short-server.rate-limit.distributed=false}; the filters then use local buckets only.
     */
    @Bean(destroyMethod = "close")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "short-server.rate-limit.distributed", havingValue = "true", matchIfMissing = true)
    public DistributedBuckets distributedBuckets(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password) {
        RedisURI.Builder uri = RedisURI.builder().withHost(host).withPort(port);
        if (!password.isEmpty()) {
            uri.withPassword(password.toCharArray());
        }
        return new DistributedBuckets(RedisClient.create(uri.build()), Duration.ofMinutes(5));
    }

    /** Creating links and reading stats: strict. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> apiRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                         ObjectProvider<DistributedBuckets> distributed) {
        return register("api", config.getRateLimit().getApi(), 1, registry, distributed.getIfAvailable(), "/api/shorturl/*", "/api/owners/*");
    }

    /** Following short links: far more generous, but no longer unlimited. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> redirectRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                              ObjectProvider<DistributedBuckets> distributed) {
        return register("redirect", config.getRateLimit().getRedirect(), 2, registry, distributed.getIfAvailable(), "/r/*");
    }

    private static FilterRegistrationBean<RateLimitFilter> register(
            String name, ConfigProperty.Limit limit, int order, MeterRegistry registry, DistributedBuckets distributed, String... urlPatterns) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RateLimitFilter(name, limit.getCapacity(), limit.getWindow(), registry, distributed));
        registration.addUrlPatterns(urlPatterns);
        registration.setName(name + "RateLimitFilter");
        registration.setOrder(order);
        return registration;
    }
}

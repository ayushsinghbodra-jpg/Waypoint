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

import jakarta.servlet.http.HttpServletRequest;

import java.time.Duration;
import java.util.function.Predicate;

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
            @Value("${spring.data.redis.password:}") String password,
            MeterRegistry registry) {
        RedisURI.Builder uri = RedisURI.builder().withHost(host).withPort(port);
        if (!password.isEmpty()) {
            uri.withPassword(password.toCharArray());
        }
        return new DistributedBuckets(RedisClient.create(uri.build()), Duration.ofMinutes(5), registry);
    }

    private static boolean isRead(HttpServletRequest r) {
        return r.getMethod().equals("GET") || r.getMethod().equals("HEAD");
    }

    /** Changing things (create, edit, delete, register an owner): moderate. Login and registration are counted by the auth limiter instead. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> apiRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                         ObjectProvider<DistributedBuckets> distributed) {
        return register("api", config.getRateLimit().getApi(), 1, registry, distributed.getIfAvailable(),
                r -> !isRead(r) && !r.getRequestURI().startsWith("/api/auth/"), "/api/*");
    }

    /** Reading through the API (stats, the dashboard, QR codes): generous, because the website calls these constantly. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> readRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                          ObjectProvider<DistributedBuckets> distributed) {
        return register("read", config.getRateLimit().getRead(), 1, registry, distributed.getIfAvailable(),
                RateLimitConfig::isRead, "/api/*");
    }

    /** Logging in and registering: strict, to make password guessing slow. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> authRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                          ObjectProvider<DistributedBuckets> distributed) {
        return register("auth", config.getRateLimit().getAuth(), 1, registry, distributed.getIfAvailable(),
                r -> r.getMethod().equals("POST")
                        && (r.getRequestURI().equals("/api/auth/login") || r.getRequestURI().equals("/api/auth/register")),
                "/api/auth/*");
    }

    /** Following short links: far more generous, but no longer unlimited. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> redirectRateLimitFilter(ConfigProperty config, MeterRegistry registry,
                                                                              ObjectProvider<DistributedBuckets> distributed) {
        return register("redirect", config.getRateLimit().getRedirect(), 2, registry, distributed.getIfAvailable(), r -> true, "/r/*");
    }

    private static FilterRegistrationBean<RateLimitFilter> register(
            String name, ConfigProperty.Limit limit, int order, MeterRegistry registry, DistributedBuckets distributed,
            Predicate<HttpServletRequest> appliesTo, String... urlPatterns) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RateLimitFilter(name, limit.getCapacity(), limit.getWindow(), registry, distributed, appliesTo));
        registration.addUrlPatterns(urlPatterns);
        registration.setName(name + "RateLimitFilter");
        registration.setOrder(order);
        return registration;
    }
}

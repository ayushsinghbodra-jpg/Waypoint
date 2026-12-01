package com.ayush.waypoint.config;

import com.ayush.waypoint.filter.RateLimitFilter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimitConfig {

    /** Creating links and reading stats: strict. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> apiRateLimitFilter(ConfigProperty config, MeterRegistry registry) {
        return register("api", config.getRateLimit().getApi(), 1, registry, "/api/shorturl/*", "/api/owners/*");
    }

    /** Following short links: far more generous, but no longer unlimited. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> redirectRateLimitFilter(ConfigProperty config, MeterRegistry registry) {
        return register("redirect", config.getRateLimit().getRedirect(), 2, registry, "/r/*");
    }

    private static FilterRegistrationBean<RateLimitFilter> register(
            String name, ConfigProperty.Limit limit, int order, MeterRegistry registry, String... urlPatterns) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RateLimitFilter(name, limit.getCapacity(), limit.getWindow(), registry));
        registration.addUrlPatterns(urlPatterns);
        registration.setName(name + "RateLimitFilter");
        registration.setOrder(order);
        return registration;
    }
}

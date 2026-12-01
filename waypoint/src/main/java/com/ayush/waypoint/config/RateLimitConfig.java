package com.ayush.waypoint.config;

import com.ayush.waypoint.filter.RateLimitFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimitConfig {

    /** Creating links and reading stats: strict. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> apiRateLimitFilter(ConfigProperty config) {
        return register("apiRateLimitFilter", config.getRateLimit().getApi(), 1, "/api/shorturl/*");
    }

    /** Following short links: far more generous, but no longer unlimited. */
    @Bean
    public FilterRegistrationBean<RateLimitFilter> redirectRateLimitFilter(ConfigProperty config) {
        return register("redirectRateLimitFilter", config.getRateLimit().getRedirect(), 2, "/r/*");
    }

    private static FilterRegistrationBean<RateLimitFilter> register(
            String name, ConfigProperty.Limit limit, int order, String urlPattern) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RateLimitFilter(limit.getCapacity(), limit.getWindow()));
        registration.addUrlPatterns(urlPattern);
        registration.setName(name);
        registration.setOrder(order);
        return registration;
    }
}

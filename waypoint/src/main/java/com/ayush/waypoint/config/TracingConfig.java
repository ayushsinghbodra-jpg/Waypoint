package com.ayush.waypoint.config;

import io.micrometer.observation.ObservationPredicate;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

@Configuration
public class TracingConfig {

    /**
     * Prometheus scrapes /actuator/prometheus every few seconds and the orchestrator polls the
     * health probes constantly. Tracing those would bury the real traffic, so they are not observed
     * (this also keeps them out of the HTTP latency metrics, which is what you want for an SLO).
     */
    @Bean
    ObservationPredicate skipOperationalEndpoints() {
        return (name, context) -> {
            if (context instanceof ServerRequestObservationContext server) {
                HttpServletRequest request = server.getCarrier();
                return request == null || !request.getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }
}

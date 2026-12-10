package com.chaos.simulator.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets the dashboard call /api/** from another origin. ALLOWED_ORIGINS is a comma-separated
 * list (default "*"); patterns such as https://*.example.com are accepted. Set it to the real
 * frontend origin in production.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final SimulatorProperties properties;

    public WebConfig(SimulatorProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                // allowedOriginPatterns (unlike allowedOrigins) accepts "*" and wildcard subdomains.
                .allowedOriginPatterns(properties.cors().allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS");
    }
}

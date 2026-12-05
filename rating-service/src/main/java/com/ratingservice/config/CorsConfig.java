package com.ratingservice.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS is owned centrally by api-gateway. Keeping this class empty prevents a narrower
 * downstream allowlist from rejecting valid gateway origins (e.g. localhost:3001 / 5173)
 * with HTTP 403 Invalid CORS request.
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {
}

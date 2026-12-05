package com.paymentservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class ClockConfig {

    public static final ZoneId DEFAULT_BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * Application business clock. Explicitly pinned to the platform business zone
     * (default Asia/Ho_Chi_Minh) so Docker/UTC JVMs never skew LocalDateTime comparisons
     * against booking-service timestamps. Overridable in tests.
     */
    @Bean
    @ConditionalOnMissingBean
    public Clock clock(@Value("${app.business-zone:Asia/Ho_Chi_Minh}") String businessZone) {
        ZoneId zone = (businessZone == null || businessZone.isBlank())
                ? DEFAULT_BUSINESS_ZONE
                : ZoneId.of(businessZone.trim());
        return Clock.system(zone);
    }
}

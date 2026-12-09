package com.listingservice.configuration;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables @Scheduled jobs (ListingSuspensionExpiryJob). */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

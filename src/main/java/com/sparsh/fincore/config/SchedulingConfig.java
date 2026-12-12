package com.sparsh.fincore.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on @Scheduled. Wiring only; the only scheduled work is the nightly reconciliation job. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

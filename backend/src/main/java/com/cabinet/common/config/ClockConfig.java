package com.cabinet.common.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** All instants are UTC. Inject this Clock instead of calling Instant.now() so time is testable. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * The practice's timezone (default Africa/Tunis). Working hours are local times, so slot
     * generation (Phase 3) needs it. An invalid value fails startup here.
     */
    @Bean
    public ZoneId practiceZone(AppProperties props) {
        return ZoneId.of(props.timezone());
    }
}

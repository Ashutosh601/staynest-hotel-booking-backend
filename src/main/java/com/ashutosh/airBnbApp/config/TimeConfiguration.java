package com.ashutosh.airBnbApp.config;

import com.ashutosh.airBnbApp.service.BookingRules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;

@Configuration
public class TimeConfiguration {
    @Bean Clock applicationClock() { return Clock.systemUTC(); }
    @Bean BookingRules bookingRules(Clock clock) { return new BookingRules(clock); }
}

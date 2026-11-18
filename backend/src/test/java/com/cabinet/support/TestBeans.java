package com.cabinet.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test doubles shared by every {@link IntegrationTest} (one cached Spring context for all of them). Each one
 * implements the production interface (EmailSender, Clock, PhoneVerificationProvider) and wins as @Primary.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestBeans {

    @Bean
    @Primary
    public RecordingEmailSender recordingEmailSender() {
        return new RecordingEmailSender();
    }

    @Bean
    @Primary
    public MutableClock mutableClock() {
        return new MutableClock();
    }

    @Bean
    @Primary
    public StubPhoneVerificationProvider stubPhoneVerificationProvider() {
        return new StubPhoneVerificationProvider();
    }
}

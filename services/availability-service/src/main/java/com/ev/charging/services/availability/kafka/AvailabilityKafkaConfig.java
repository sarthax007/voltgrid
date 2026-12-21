package com.ev.charging.services.availability.kafka;

import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;

/**
 * Configures exponential retry and DLQ routing for {@code availability-service} consumers.
 */
@Configuration
public class AvailabilityKafkaConfig {

    @Bean
    public CommonErrorHandler availabilityKafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        return KafkaConsumerSupport.dlqErrorHandler(kafkaTemplate, 3, 100L, 2.0, 1000L);
    }
}

package com.ev.charging.services.payment.kafka;

import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduling for the payment outbox relay and configures DLQ error handling.
 */
@Configuration
@EnableScheduling
public class PaymentKafkaConfig {

    @Bean
    public CommonErrorHandler paymentKafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        return KafkaConsumerSupport.dlqErrorHandler(kafkaTemplate, 3, 100L, 2.0, 1000L);
    }
}

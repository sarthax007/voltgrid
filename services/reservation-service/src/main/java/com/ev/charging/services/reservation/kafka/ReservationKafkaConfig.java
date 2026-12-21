package com.ev.charging.services.reservation.kafka;

import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;

/**
 * Configures DLQ retry and dead-letter publishing for {@code reservation-service} Kafka listeners.
 */
@Configuration
public class ReservationKafkaConfig {

    @Bean
    public CommonErrorHandler reservationKafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        return KafkaConsumerSupport.dlqErrorHandler(kafkaTemplate, 3, 100L, 2.0, 1000L);
    }
}

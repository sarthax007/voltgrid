package com.ev.charging.services.station.kafka;

import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.UUID;

/**
 * Configures Kafka topic definitions, DLQ error handling, and unique per-instance consumer group ID
 * so every {@code station-service} replica invalidates its local L1 Caffeine cache.
 */
@Configuration
@EnableScheduling
public class StationKafkaConfig {

    @Bean
    public String stationCacheInvalidatorGroupId(
            @Value("${station.kafka.instance-group-id:}") String configuredGroupId) {
        if (configuredGroupId != null && !configuredGroupId.isBlank()) {
            return configuredGroupId;
        }
        return "station-cache-invalidator-" + UUID.randomUUID();
    }

    @Bean
    public CommonErrorHandler stationKafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        return KafkaConsumerSupport.dlqErrorHandler(kafkaTemplate, 3, 100L, 2.0, 1000L);
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring.kafka.admin", name = "auto-create", havingValue = "true")
    public KafkaAdmin.NewTopics voltgridCanonicalTopics() {
        NewTopic[] topics = KafkaTopics.allTopicsWithDlq().stream()
                .map(spec -> {
                    TopicBuilder builder = TopicBuilder.name(spec.name())
                            .partitions(spec.partitions())
                            .replicas(spec.replicationFactor());
                    if (spec.compacted()) {
                        builder.compact();
                    }
                    return builder.build();
                })
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(topics);
    }
}

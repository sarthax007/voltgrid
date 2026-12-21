package com.ev.charging.bff.sse;

import com.ev.charging.shared.kafka.KafkaTopics;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.List;

@Slf4j
@Configuration
public class BffKafkaConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.getContainerProperties().setShutdownTimeout(1000L);
        factory.setCommonErrorHandler(new DefaultErrorHandler(
                (record, ex) -> log.warn("Skipped malformed SSE stream message topic={}: {}",
                        record.topic(), ex.getMessage()),
                new FixedBackOff(0L, 0L)));
        return factory;
    }

    @Bean
    @ConditionalOnProperty(name = "spring.kafka.admin.auto-create", havingValue = "true")
    public KafkaAdmin.NewTopics bffSseTopics() {
        List<String> topics = List.of(
                KafkaTopics.CHARGER_STATUS_UPDATED,
                KafkaTopics.METER_VALUES,
                KafkaTopics.SESSION_STARTED,
                KafkaTopics.SESSION_COMPLETED);
        NewTopic[] built = topics.stream()
                .map(name -> TopicBuilder.name(name).partitions(1).replicas(1).build())
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(built);
    }
}

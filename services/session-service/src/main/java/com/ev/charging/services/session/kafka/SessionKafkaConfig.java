package com.ev.charging.services.session.kafka;

import com.ev.charging.services.session.service.SessionLifecycleService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;

@Configuration
public class SessionKafkaConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory,
            KafkaTemplate<String, String> kafkaTemplate) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.getContainerProperties().setShutdownTimeout(1000L);
        factory.setCommonErrorHandler(
                KafkaConsumerSupport.dlqErrorHandler(kafkaTemplate, 2, 100L, 2.0, 400L));
        return factory;
    }

    @Bean
    @ConditionalOnProperty(name = "spring.kafka.admin.auto-create", havingValue = "true")
    public KafkaAdmin.NewTopics sessionTopics() {
        List<String> topics = List.of(
                KafkaTopics.METER_VALUES,
                KafkaTopics.dlqTopic(KafkaTopics.METER_VALUES),
                KafkaTopics.CHARGER_STATUS_UPDATED,
                KafkaTopics.dlqTopic(KafkaTopics.CHARGER_STATUS_UPDATED),
                KafkaTopics.SESSION_STARTED,
                KafkaTopics.dlqTopic(KafkaTopics.SESSION_STARTED),
                KafkaTopics.SESSION_COMPLETED,
                KafkaTopics.dlqTopic(KafkaTopics.SESSION_COMPLETED),
                SessionLifecycleService.TOPIC_SESSION_FAILED,
                KafkaTopics.dlqTopic(SessionLifecycleService.TOPIC_SESSION_FAILED));
        NewTopic[] built = topics.stream()
                .map(name -> TopicBuilder.name(name).partitions(1).replicas(1).build())
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(built);
    }
}

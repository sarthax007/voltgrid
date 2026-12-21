package com.ev.charging.services.billing.kafka;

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
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.List;

@Configuration
@EnableScheduling
public class BillingKafkaConfig {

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
    public KafkaAdmin.NewTopics billingTopics() {
        List<String> topics = List.of(
                KafkaTopics.SESSION_COMPLETED,
                KafkaTopics.dlqTopic(KafkaTopics.SESSION_COMPLETED),
                KafkaTopics.BILLING_INVOICE_GENERATED,
                KafkaTopics.dlqTopic(KafkaTopics.BILLING_INVOICE_GENERATED),
                KafkaTopics.BILLING_SETTLED,
                KafkaTopics.dlqTopic(KafkaTopics.BILLING_SETTLED));
        NewTopic[] built = topics.stream()
                .map(name -> TopicBuilder.name(name).partitions(1).replicas(1).build())
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(built);
    }
}

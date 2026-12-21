package com.ev.charging.services.operatoradapter.kafka;

import com.ev.charging.shared.kafka.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

import java.util.List;

@Configuration
public class OperatorKafkaConfig {

    @Bean
    @ConditionalOnProperty(name = "spring.kafka.admin.auto-create", havingValue = "true")
    public KafkaAdmin.NewTopics operatorAdapterTopics() {
        List<String> topics = List.of(
                KafkaTopics.CHARGER_STATUS_UPDATED,
                KafkaTopics.dlqTopic(KafkaTopics.CHARGER_STATUS_UPDATED),
                KafkaTopics.METER_VALUES,
                KafkaTopics.dlqTopic(KafkaTopics.METER_VALUES),
                KafkaTopics.OPERATOR_COMMAND_FAILED,
                KafkaTopics.dlqTopic(KafkaTopics.OPERATOR_COMMAND_FAILED));
        NewTopic[] built = topics.stream()
                .map(name -> TopicBuilder.name(name).partitions(1).replicas(1).build())
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(built);
    }
}

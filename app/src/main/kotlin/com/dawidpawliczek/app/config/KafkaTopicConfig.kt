package com.dawidpawliczek.app.config

import com.dawidpawliczek.contracts.Topics
import org.apache.kafka.common.config.TopicConfig
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.config.TopicBuilder

@Configuration
class KafkaTopicConfig {
    @Bean
    fun commandsTopic() =
        TopicBuilder
            .name(Topics.COMMANDS)
            .partitions(1)
            .replicas(1)
            .build()

    @Bean
    fun marketEventsTopic() =
        TopicBuilder
            .name(Topics.EVENTS_MARKET)
            .partitions(1)
            .replicas(1)
            .config(TopicConfig.RETENTION_MS_CONFIG, UNLIMITED)
            .build()

    @Bean
    fun accountEventsTopic() =
        TopicBuilder
            .name(Topics.EVENTS_ACCOUNT)
            .partitions(1)
            .replicas(1)
            .config(TopicConfig.RETENTION_MS_CONFIG, UNLIMITED)
            .build()

    companion object {
        private const val UNLIMITED = "-1"
    }
}

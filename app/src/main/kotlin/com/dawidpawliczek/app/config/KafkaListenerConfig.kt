package com.dawidpawliczek.app.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.kafka.core.ConsumerFactory
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.util.backoff.FixedBackOff

@Configuration
class KafkaListenerConfig {
    @Bean(PROJECTION_LISTENER_CONTAINER_FACTORY)
    fun projectionListenerContainerFactory(
        configurer: ConcurrentKafkaListenerContainerFactoryConfigurer,
        consumerFactory: ConsumerFactory<Any, Any>,
        @Value("\${exchange.projection.retry-interval-ms}") retryIntervalMs: Long,
    ): ConcurrentKafkaListenerContainerFactory<Any, Any> {
        val factory = ConcurrentKafkaListenerContainerFactory<Any, Any>()
        configurer.configure(factory, consumerFactory)
        factory.setCommonErrorHandler(DefaultErrorHandler(FixedBackOff(retryIntervalMs, FixedBackOff.UNLIMITED_ATTEMPTS)))
        return factory
    }

    companion object {
        const val PROJECTION_LISTENER_CONTAINER_FACTORY = "projectionListenerContainerFactory"
    }
}

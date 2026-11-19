package com.ordercontrol.config;

import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "orders";
    public static final String ROUTING_KEY_ORDER_CREATED = "order.created";

    /** RabbitAdmin lo declara al abrir la conexión. Las colas las declara cada consumidor. */
    @Bean
    TopicExchange ordersExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }
}

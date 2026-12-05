package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.repository.OrderEventOutboxRepository;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "byteme.notifications", name = "enabled", havingValue = "true", matchIfMissing = true)
class OrderEventMessaging {

    @Bean
    TopicExchange orderEventExchange() {
        return new TopicExchange("byteme.order-events");
    }

    @Bean
    OrderEventRelay orderEventRelay(OrderEventOutboxRepository repository, ConfirmedRabbitPublisher publisher,
                                    TopicExchange orderEventExchange) {
        return new OrderEventRelay(repository, publisher, orderEventExchange);
    }

    @RequiredArgsConstructor
    static final class OrderEventRelay {

        private final OrderEventOutboxRepository repository;
        private final ConfirmedRabbitPublisher publisher;
        private final TopicExchange exchange;

        @Scheduled(fixedDelayString = "${byteme.order-events.outbox-delay-ms:${byteme.notifications.outbox-delay-ms:500}}")
        public void publish() {
            for (var entry : repository.pending()) {
                if (!publisher.publish(exchange.getName(), entry.routingKey(), entry.eventId(), entry.payload())) return;
                repository.removePublished(entry.sequenceId());
            }
        }
    }
}

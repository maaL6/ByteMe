package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.repository.CustomerNotificationRepository;
import org.example.service.CustomerNotificationService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "byteme.notifications", name = "enabled", havingValue = "true", matchIfMissing = true)
class CustomerNotificationMessaging {

    private static final String EXCHANGE = "byteme.order-events";
    private static final String QUEUE = "byteme.customer-notifications";
    private static final String DEAD_LETTER_QUEUE = "byteme.customer-notifications.dead";

    @Bean
    Declarables customerNotificationTopology() {
        var exchange = new TopicExchange(EXCHANGE);
        var inbox = QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_LETTER_QUEUE).build();
        return new Declarables(exchange, inbox, QueueBuilder.durable(DEAD_LETTER_QUEUE).build(),
                BindingBuilder.bind(inbox).to(exchange).with("orders.status.*"),
                BindingBuilder.bind(inbox).to(exchange).with("flash-sale.result.*"));
    }

    @Bean
    OrderEventRelay orderEventRelay(CustomerNotificationRepository repository, ConfirmedRabbitPublisher publisher) {
        return new OrderEventRelay(repository, publisher);
    }

    @Bean
    InboxWorker customerInboxWorker(CustomerNotificationRepository repository, CustomerNotificationService service) {
        return new InboxWorker(repository, service);
    }

    @RequiredArgsConstructor
    static final class OrderEventRelay {

        private final CustomerNotificationRepository repository;
        private final ConfirmedRabbitPublisher publisher;

        @Scheduled(fixedDelayString = "${byteme.notifications.outbox-delay-ms:500}")
        public void publish() {
            for (var entry : repository.pending()) {
                if (!publisher.publish(EXCHANGE, entry.routingKey(), entry.eventId(), entry.payload())) return;
                repository.removePublished(entry.sequenceId());
            }
        }
    }

    @RequiredArgsConstructor
    static final class InboxWorker {

        private final CustomerNotificationRepository repository;
        private final CustomerNotificationService service;

        @RabbitListener(id = "customerNotifications", queues = QUEUE)
        public void consume(String payload) {
            service.receive(repository.decode(payload));
        }
    }
}

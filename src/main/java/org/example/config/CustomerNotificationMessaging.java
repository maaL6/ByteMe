package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.platform.messaging.OrderEventJson;
import org.example.service.CustomerNotificationService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "byteme.notifications", name = "enabled", havingValue = "true", matchIfMissing = true)
class CustomerNotificationMessaging {

    private static final String QUEUE = "byteme.customer-notifications";
    private static final String DEAD_LETTER_QUEUE = "byteme.customer-notifications.dead";

    @Bean
    Declarables customerNotificationTopology(TopicExchange orderEventExchange) {
        var inbox = QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_LETTER_QUEUE).build();
        return new Declarables(inbox, QueueBuilder.durable(DEAD_LETTER_QUEUE).build(),
                BindingBuilder.bind(inbox).to(orderEventExchange).with("orders.status.*"),
                BindingBuilder.bind(inbox).to(orderEventExchange).with("flash-sale.result.*"));
    }

    @Bean
    InboxWorker customerInboxWorker(OrderEventJson json, CustomerNotificationService service) {
        return new InboxWorker(json, service);
    }

    @RequiredArgsConstructor
    static final class InboxWorker {

        private final OrderEventJson json;
        private final CustomerNotificationService service;

        @RabbitListener(id = "customerNotifications", queues = QUEUE)
        public void consume(String payload) {
            service.receive(json.read(payload));
        }
    }
}

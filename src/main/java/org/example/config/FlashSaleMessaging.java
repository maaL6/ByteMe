package org.example.config;

import org.example.repository.FlashSaleRepository;
import org.example.service.FlashSaleService;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "byteme.flash-sale", name = "messaging-enabled", havingValue = "true", matchIfMissing = true)
class FlashSaleMessaging {

    private static final String QUEUE = "byteme.flash-sale.orders";
    private static final String DEAD_LETTER_QUEUE = "byteme.flash-sale.orders.dead";

    @Bean
    Declarables flashSaleQueues() {
        return new Declarables(
                QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_LETTER_QUEUE).build(),
                QueueBuilder.durable(DEAD_LETTER_QUEUE).build());
    }

    @Bean
    OutboxRelay flashSaleOutboxRelay(FlashSaleRepository repository, ConfirmedRabbitPublisher publisher) {
        return new OutboxRelay(repository, publisher);
    }

    @Bean
    Worker flashSaleWorker(FlashSaleService sales) {
        return new Worker(sales);
    }

    static final class OutboxRelay {
        private final FlashSaleRepository repository;
        private final ConfirmedRabbitPublisher publisher;

        OutboxRelay(FlashSaleRepository repository, ConfirmedRabbitPublisher publisher) {
            this.repository = repository;
            this.publisher = publisher;
        }

        @Scheduled(fixedDelayString = "${byteme.flash-sale.outbox-delay-ms:500}")
        public void publish() {
            for (var entry : repository.pendingMessages()) {
                String requestId = entry.requestId().toString();
                if (!publisher.publish("", QUEUE, requestId, requestId)) return;
                repository.removePublishedMessage(entry.sequenceId());
            }
        }
    }

    static final class Worker {
        private final FlashSaleService sales;

        Worker(FlashSaleService sales) {
            this.sales = sales;
        }

        @RabbitListener(queues = QUEUE)
        public void consume(String requestId) {
            sales.process(UUID.fromString(requestId));
        }
    }
}

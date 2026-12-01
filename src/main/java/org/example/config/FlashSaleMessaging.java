package org.example.config;

import org.example.repository.FlashSaleRepository;
import org.example.service.FlashSaleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
    OutboxRelay flashSaleOutboxRelay(FlashSaleRepository repository, RabbitTemplate rabbit) {
        return new OutboxRelay(repository, rabbit);
    }

    @Bean
    Worker flashSaleWorker(FlashSaleService sales) {
        return new Worker(sales);
    }

    static final class OutboxRelay {
        private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
        private final FlashSaleRepository repository;
        private final RabbitTemplate rabbit;

        OutboxRelay(FlashSaleRepository repository, RabbitTemplate rabbit) {
            this.repository = repository;
            this.rabbit = rabbit;
        }

        @Scheduled(fixedDelayString = "${byteme.flash-sale.outbox-delay-ms:500}")
        public void publish() {
            for (var entry : repository.pendingMessages()) {
                CorrelationData correlation = new CorrelationData();
                try {
                    rabbit.convertAndSend("", QUEUE, entry.requestId().toString(), message -> {
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setMessageId(entry.requestId().toString());
                        return message;
                    }, correlation);
                    var confirmation = correlation.getFuture().get(3, TimeUnit.SECONDS);
                    if (!confirmation.isAck() || correlation.getReturned() != null) {
                        log.warn("Flash sale request {} was not routed or confirmed. Retaining outbox entry.", entry.requestId());
                        return;
                    }
                    repository.removePublishedMessage(entry.sequenceId());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (AmqpException | ExecutionException | TimeoutException failure) {
                    log.warn("Flash sale outbox will retry request {}: {}", entry.requestId(), failure.getMessage());
                    return;
                }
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

package org.example.config;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
class ConfirmedRabbitPublisher {

    private static final Logger log = LoggerFactory.getLogger(ConfirmedRabbitPublisher.class);

    private final RabbitTemplate rabbit;

    boolean publish(String exchange, String routingKey, String id, String payload) {
        CorrelationData correlation = new CorrelationData();
        try {
            rabbit.convertAndSend(exchange, routingKey, payload, message -> {
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                message.getMessageProperties().setMessageId(id);
                return message;
            }, correlation);
            var confirmation = correlation.getFuture().get(3, TimeUnit.SECONDS);
            if (confirmation.isAck() && correlation.getReturned() == null) return true;
            log.warn("RabbitMQ did not confirm or route message {} to {}. Keeping its outbox entry.", id, routingKey);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (AmqpException | ExecutionException | TimeoutException failure) {
            log.warn("RabbitMQ outbox will retry message {}: {}", id, failure.getMessage());
        }
        return false;
    }
}

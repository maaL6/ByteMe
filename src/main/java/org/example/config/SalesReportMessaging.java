package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
import org.example.entity.OrderStatus;
import org.example.platform.messaging.OrderEventJson;
import org.example.service.SalesReportService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "byteme.sales-report", name = "enabled", havingValue = "true", matchIfMissing = true)
class SalesReportMessaging {

    private static final String QUEUE = "byteme.sales-report";
    private static final String DEAD_LETTER_QUEUE = "byteme.sales-report.dead";

    @Bean
    Declarables salesReportTopology(TopicExchange orderEventExchange) {
        var reportQueue = QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_LETTER_QUEUE).build();
        return new Declarables(reportQueue, QueueBuilder.durable(DEAD_LETTER_QUEUE).build(),
                BindingBuilder.bind(reportQueue).to(orderEventExchange).with(OrderEvent.COMPLETED_ROUTING_KEY));
    }

    @Bean
    SalesReportWorker salesReportWorker(OrderEventJson json, SalesReportService reports) {
        return new SalesReportWorker(json, reports);
    }

    @RequiredArgsConstructor
    static final class SalesReportWorker {

        private final OrderEventJson json;
        private final SalesReportService reports;

        @RabbitListener(id = "salesReport", queues = QUEUE)
        public void consume(String payload) {
            var event = json.read(payload);
            if (event.type() != OrderEvent.Type.ORDER_STATUS_CHANGED || event.orderStatus() != OrderStatus.COMPLETED
                    || event.orderId() == null) {
                throw new IllegalArgumentException("Sales report requires an order completion event");
            }
            reports.projectCompletedOrder(event.orderId());
        }
    }
}

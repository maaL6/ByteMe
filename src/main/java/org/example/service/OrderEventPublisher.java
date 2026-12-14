package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
import org.example.entity.OrderStatus;
import org.example.repository.OrderEventOutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderEventPublisher {

    private final OrderEventOutboxRepository outbox;
    private final Clock clock;

    @Value("${byteme.notifications.enabled:true}")
    private boolean notificationsEnabled;

    @Value("${byteme.sales-report.enabled:true}")
    private boolean salesReportEnabled;

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStatusChange(long customerId, long orderId, OrderStatus status, Instant occurredAt) {
        if (!notificationsEnabled && !(salesReportEnabled && status == OrderStatus.COMPLETED)) return;
        // An order can reach each status at most once.
        var id = eventId("orders:" + orderId + ":" + status);
        outbox.enqueue(new OrderEvent(id, OrderEvent.Type.ORDER_STATUS_CHANGED, customerId, orderId,
                null, status, null, occurredAt));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFlashSaleResult(long customerId, UUID requestId, Long orderId, String reason) {
        if (!notificationsEnabled) return;
        var type = reason == null ? OrderEvent.Type.FLASH_SALE_SUCCEEDED : OrderEvent.Type.FLASH_SALE_REJECTED;
        outbox.enqueue(new OrderEvent(eventId("flash-sale:" + requestId), type, customerId, orderId,
                requestId, null, reason, clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    private static UUID eventId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}

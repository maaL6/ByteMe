package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.dto.CustomerNotificationDto;
import org.example.dto.OrderEvent;
import org.example.entity.OrderStatus;
import org.example.repository.CustomerNotificationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerNotificationService {

    private final CustomerNotificationRepository notifications;
    private final Clock clock;

    @Value("${byteme.notifications.enabled:true}")
    private boolean enabled;

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStatusChange(long customerId, long orderId, OrderStatus status, Instant occurredAt) {
        if (!enabled) return;
        // An order can reach each status at most once.
        var id = eventId("orders:" + orderId + ":" + status);
        notifications.enqueue(new OrderEvent(id, OrderEvent.Type.ORDER_STATUS_CHANGED, customerId, orderId,
                null, status, null, occurredAt));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFlashSaleResult(long customerId, UUID requestId, Long orderId, String reason) {
        if (!enabled) return;
        var type = reason == null ? OrderEvent.Type.FLASH_SALE_SUCCEEDED : OrderEvent.Type.FLASH_SALE_REJECTED;
        notifications.enqueue(new OrderEvent(eventId("flash-sale:" + requestId), type, customerId, orderId,
                requestId, null, reason, now()));
    }

    @Transactional
    public void receive(OrderEvent event) {
        notifications.saveIfNew(event);
    }

    @Transactional(readOnly = true)
    public List<CustomerNotificationDto> list(long customerId, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size) {
            throw BusinessException.invalid("VALIDATION_ERROR", "page >= 0; size từ 1 đến 100.");
        }
        return notifications.findPage(customerId, page * size, size).stream().map(entry -> {
            OrderEvent event = entry.event();
            return new CustomerNotificationDto(event.id(), event.type(), event.orderId(), event.flashSaleRequestId(),
                    event.orderStatus(), event.rejectionCode(), event.occurredAt(), entry.readAt(), message(event));
        }).toList();
    }

    @Transactional
    public void markRead(long customerId, UUID id) {
        if (!notifications.markRead(customerId, id, now())) {
            throw BusinessException.notFound("NOTIFICATION_NOT_FOUND", "Không tìm thấy thông báo.");
        }
    }

    private static String message(OrderEvent event) {
        return switch (event.type()) {
            case FLASH_SALE_SUCCEEDED -> "Bạn đã mua thành công suất Flash Sale. Mã đơn #" + event.orderId() + ".";
            case FLASH_SALE_REJECTED -> "SOLD_OUT".equals(event.rejectionCode())
                    ? "Flash Sale đã hết suất."
                    : "Món Flash Sale hiện không còn sẵn để đặt.";
            case ORDER_STATUS_CHANGED -> "Đơn #" + event.orderId() + " " + switch (event.orderStatus()) {
                case PENDING -> "đang chờ xác nhận.";
                case CONFIRMED -> "đã được xác nhận.";
                case PROCESSING -> "đang được chuẩn bị.";
                case SHIPPING -> "đang được giao.";
                case COMPLETED -> "đã hoàn tất.";
                case CANCELLED -> "đã được hủy.";
            };
        };
    }

    private static UUID eventId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}

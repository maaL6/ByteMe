package org.example.dto;

import org.example.entity.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record OrderEvent(UUID id, Type type, long customerId, Long orderId, UUID flashSaleRequestId,
                         OrderStatus orderStatus, String rejectionCode, Instant occurredAt) {

    public static final String COMPLETED_ROUTING_KEY = "orders.status.completed";

    public String routingKey() {
        return type == Type.ORDER_STATUS_CHANGED && orderStatus == OrderStatus.COMPLETED
                ? COMPLETED_ROUTING_KEY : type.routingKey;
    }

    public enum Type {
        ORDER_STATUS_CHANGED("orders.status.changed"),
        FLASH_SALE_SUCCEEDED("flash-sale.result.succeeded"),
        FLASH_SALE_REJECTED("flash-sale.result.rejected");

        private final String routingKey;

        Type(String routingKey) {
            this.routingKey = routingKey;
        }
    }
}

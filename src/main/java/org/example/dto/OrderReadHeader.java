package org.example.dto;

import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;

import java.time.Instant;
import java.util.List;

public record OrderReadHeader(Long id, Long userId, OrderType orderType, OrderStatus status,
        String tableNumber, String recipientName, String shippingPhone, String shippingAddress,
        PaymentMethod paymentMethod, String note, Long confirmedBy, Instant confirmedAt,
        Instant cancelledAt, Instant completedAt, Instant createdAt, Instant updatedAt) {

    public OrderDto toDto(List<OrderItemDto> items) {
        return new OrderDto(id, userId, orderType, status, tableNumber, recipientName, shippingPhone,
                shippingAddress, paymentMethod, note, confirmedBy, confirmedAt, cancelledAt, completedAt,
                createdAt, updatedAt, items, OrderDto.totalFor(items));
    }
}

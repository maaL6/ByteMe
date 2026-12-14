package org.example.dto;

import org.example.entity.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record CustomerNotificationDto(UUID id, OrderEvent.Type type, Long orderId, UUID flashSaleRequestId,
                                      OrderStatus orderStatus, String rejectionCode, Instant occurredAt,
                                      Instant readAt, String message) {
}

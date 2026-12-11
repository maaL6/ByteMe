package org.example.dto;

import java.time.Instant;
import java.util.UUID;

public record FlashSaleOrderResult(UUID id, UUID saleId, Instant receivedAt, Status status, Long orderId,
        String rejectionCode) {
    public enum Status { PENDING, SUCCEEDED, REJECTED }
}

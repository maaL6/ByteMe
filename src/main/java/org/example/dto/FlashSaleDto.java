package org.example.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FlashSaleDto(UUID id, long foodId, BigDecimal salePrice, int quota, int remaining,
        Instant startsAt, Instant endsAt) {
}

package org.example.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;

public record FlashSaleSpec(
        @NotNull @Positive Long foodId,
        @NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal salePrice,
        @NotNull @Positive Integer quota,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt) {
}

package org.example.dto;

import java.math.BigDecimal;

public record OrderReadItem(Long orderId, Long foodId, String foodName, BigDecimal unitPrice, Integer quantity) {

    public OrderItemDto toDto() {
        return OrderItemDto.fromSnapshot(foodId, foodName, unitPrice, quantity);
    }
}

package org.example.dto;

import org.example.entity.OrderItem;

import java.math.BigDecimal;

public record OrderItemDto(Long foodId, String foodName, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {
    public static OrderItemDto fromEntity(OrderItem item) {
        return fromSnapshot(item.getFoodId(), item.getFoodName(), item.getUnitPrice(), item.getQuantity());
    }

    static OrderItemDto fromSnapshot(Long foodId, String foodName, BigDecimal unitPrice, int quantity) {
        return new OrderItemDto(foodId, foodName, unitPrice, quantity,
                unitPrice.multiply(BigDecimal.valueOf(quantity)));
    }
}

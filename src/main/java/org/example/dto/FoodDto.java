package org.example.dto;

import org.example.entity.Food;

import java.math.BigDecimal;

public record FoodDto(Long id, Long categoryId, String name, String description, BigDecimal price,
        String imageUrl, Integer stockQuantity, String status, Long version) {

    public FoodDto(Long id, Long categoryId, String name, String description, BigDecimal price,
            String imageUrl, Integer stockQuantity, String status) {
        this(id, categoryId, name, description, price, imageUrl, stockQuantity, status, null);
    }

    public static FoodDto fromEntity(Food food) {
        return new FoodDto(food.getId(), food.getCategoryId(), food.getName(), food.getDescription(),
                food.getPrice(), food.getImageUrl(), food.getStockQuantity(), food.getStatus(), food.getVersion());
    }
}

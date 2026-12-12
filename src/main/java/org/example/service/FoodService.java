package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.dto.FoodDto;
import org.example.dto.FoodRequest;
import org.example.entity.Food;
import org.example.repository.CategoryRepository;
import org.example.repository.FoodRepository;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FoodService {

    private static final String ACTIVE = "ACTIVE";

    private final FoodRepository foodRepository;
    private final CategoryRepository categoryRepository;

    @Cacheable(cacheNames = "foods:list", key = "#categoryId == null ? 'all' : 'cat:' + #categoryId")
    @Transactional(readOnly = true)
    public List<FoodDto> getActiveFoods(Long categoryId) {
        if (categoryId != null) requireCategory(categoryId);
        return foodRepository.findActive(categoryId).stream().map(FoodDto::fromEntity).toList();
    }

    @Cacheable(cacheNames = "foods:detail", key = "#id", condition = "#id != null")
    @Transactional(readOnly = true)
    public FoodDto getFoodById(Long id) {
        Food food = findFood(id);
        if (!ACTIVE.equals(food.getStatus())) {
            throw foodNotFound();
        }
        return FoodDto.fromEntity(food);
    }

    @Cacheable(
            cacheNames = "foods:search",
            condition = "#keyword != null && !#keyword.trim().isEmpty() && #keyword.trim().length() <= 100",
            key = "T(java.util.List).of(#keyword.trim().toLowerCase(T(java.util.Locale).ROOT), #categoryId != null ? #categoryId : 'ALL')"
    )
    @Transactional(readOnly = true)
    public List<FoodDto> searchFoods(String keyword, Long categoryId) {
        if (keyword == null || keyword.trim().isEmpty() || keyword.trim().length() > 100) {
            throw BusinessException.invalid("VALIDATION_ERROR", "Từ khóa phải có từ 1 đến 100 ký tự.");
        }

        if (categoryId != null) requireCategory(categoryId);
        return foodRepository.searchActive(escapeLike(keyword.trim()), categoryId).stream()
                .map(FoodDto::fromEntity).toList();
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = "foods:list", allEntries = true),
            @CacheEvict(cacheNames = "foods:search", allEntries = true)
    })
    @Transactional
    public FoodDto createFood(FoodRequest request) {
        requireCategory(request.categoryId());

        String name = request.name().trim();
        if (foodRepository.existsByName(name)) {
            throw duplicateName();
        }

        Food food = Food.builder()
                .categoryId(request.categoryId())
                .name(name)
                .description(request.description())
                .price(request.price())
                .imageUrl(request.imageUrl())
                .stockQuantity(request.stockQuantity() != null ? request.stockQuantity() : 0)
                .status(request.status() != null ? request.status() : ACTIVE)
                .build();
        return FoodDto.fromEntity(foodRepository.save(food));
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = "foods:list", allEntries = true),
            @CacheEvict(cacheNames = "foods:search", allEntries = true),
            @CacheEvict(cacheNames = "foods:detail", key = "#id", condition = "#id != null")
    })
    @Transactional
    public FoodDto updateFood(Long id, FoodRequest request) {
        Food food = findFood(id);
        requireCategory(request.categoryId());

        String name = request.name().trim();
        if (foodRepository.existsByNameAndIdNot(name, id)) {
            throw duplicateName();
        }

        food.setCategoryId(request.categoryId());
        food.setName(name);
        food.setDescription(request.description());
        food.setPrice(request.price());
        food.setImageUrl(request.imageUrl());
        if (request.stockQuantity() != null) food.setStockQuantity(request.stockQuantity());
        if (request.status() != null) food.setStatus(request.status());
        return FoodDto.fromEntity(food);
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = "foods:list", allEntries = true),
            @CacheEvict(cacheNames = "foods:search", allEntries = true),
            @CacheEvict(cacheNames = "foods:detail", key = "#id", condition = "#id != null")
    })
    @Transactional
    public void deleteFood(Long id) {
        findFood(id).setStatus("INACTIVE");
    }


    @Transactional(readOnly = true)
    public FoodDto getAvailableFood(long id) {
        Food food = findFood(id);
        requireActive(food);
        return FoodDto.fromEntity(food);
    }

    @Transactional(readOnly = true)
    public Map<Long, FoodDto> findByIds(Collection<Long> ids) {
        return foodRepository.findAllById(ids).stream()
                .map(FoodDto::fromEntity)
                .collect(Collectors.toMap(FoodDto::id, Function.identity()));
    }


    @Transactional
    public FoodDto reserveStock(long id, int quantity) {
        Food food = findFood(id);
        requireActive(food);
        if (food.getStockQuantity() < quantity) {
            throw BusinessException.conflict("INSUFFICIENT_STOCK", "Món \"" + food.getName() + "\" không đủ tồn kho.");
        }
        food.setStockQuantity(food.getStockQuantity() - quantity);
        return FoodDto.fromEntity(food);
    }

    @Transactional
    public void releaseStock(long id, int quantity) {
        Food food = findFood(id);
        food.setStockQuantity(food.getStockQuantity() + quantity);
    }

    private Food findFood(long id) {
        return foodRepository.findById(id).orElseThrow(FoodService::foodNotFound);
    }

    private void requireCategory(Long categoryId) {
        if (!categoryRepository.existsById(categoryId)) {
            throw BusinessException.notFound("CATEGORY_NOT_FOUND", "Không tìm thấy danh mục.");
        }
    }

    private static void requireActive(Food food) {
        if (!ACTIVE.equals(food.getStatus())) {
            throw BusinessException.conflict("FOOD_UNAVAILABLE", "Món \"" + food.getName() + "\" đã ngừng bán.");
        }
    }

    private static BusinessException foodNotFound() {
        return BusinessException.notFound("FOOD_NOT_FOUND", "Không tìm thấy món ăn.");
    }

    private static BusinessException duplicateName() {
        return BusinessException.conflict("FOOD_NAME_CONFLICT", "Tên món ăn đã tồn tại trong thực đơn.");
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}

package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.dto.FoodDto;
import org.example.dto.FoodRequest;
import org.example.entity.Food;
import org.example.repository.CategoryRepository;
import org.example.repository.FoodRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FoodService {

    private static final String ACTIVE = "ACTIVE";

    private final FoodRepository foodRepository;
    private final CategoryRepository categoryRepository;

    @Transactional(readOnly = true)
    public List<FoodDto> getActiveFoods(Long categoryId) {
        if (categoryId != null) requireCategory(categoryId);
        return foodRepository.findActive(categoryId).stream().map(FoodDto::fromEntity).toList();
    }

    @Transactional(readOnly = true)
    public FoodDto getFoodById(Long id) {
        Food food = findFood(id);
        if (!ACTIVE.equals(food.getStatus())) {
            throw foodNotFound();
        }
        return FoodDto.fromEntity(food);
    }

    @Transactional(readOnly = true)
    public FoodDto getFoodByIdForAdmin(Long id) {
        return FoodDto.fromEntity(findFood(id));
    }

    @Transactional(readOnly = true)
    public List<FoodDto> searchFoods(String keyword, Long categoryId) {
        if (keyword == null || keyword.trim().isEmpty() || keyword.trim().length() > 100) {
            throw BusinessException.invalid("VALIDATION_ERROR", "Từ khóa phải có từ 1 đến 100 ký tự.");
        }

        if (categoryId != null) requireCategory(categoryId);
        return foodRepository.searchActive(escapeLike(keyword.trim()), categoryId).stream()
                .map(FoodDto::fromEntity).toList();
    }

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
        return FoodDto.fromEntity(foodRepository.saveChanges(food));
    }

    @Transactional
    public FoodDto updateFood(Long id, FoodRequest request) {
        return updateFood(id, request, null);
    }

    @Transactional
    public FoodDto updateFood(Long id, FoodRequest request, Long ifMatchVersion) {
        if (request.expectedVersion() != null && ifMatchVersion != null
                && !Objects.equals(request.expectedVersion(), ifMatchVersion)) {
            throw BusinessException.invalid("VALIDATION_ERROR",
                    "expectedVersion và header If-Match không khớp.");
        }
        Long effectiveVersion = ifMatchVersion != null ? ifMatchVersion : request.expectedVersion();

        Food food = findFoodForUpdate(id);
        if (effectiveVersion == null) {
            throw BusinessException.preconditionRequired("VERSION_PRECONDITION_REQUIRED",
                    "Cần cung cấp expectedVersion hoặc header If-Match khi cập nhật món ăn.");
        }
        if (!Objects.equals(food.getVersion(), effectiveVersion)) {
            throw BusinessException.conflict("CONCURRENCY_CONFLICT",
                    "Món ăn đã được cập nhật bởi giao dịch khác, vui lòng tải lại và thử lại.");
        }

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
        return FoodDto.fromEntity(foodRepository.saveChanges(food));
    }

    @Transactional
    public FoodDto deleteFood(Long id) {
        return deleteFood(id, null);
    }

    @Transactional
    public FoodDto deleteFood(Long id, Long ifMatchVersion) {
        Food food = findFoodForUpdate(id);
        if (ifMatchVersion != null && !Objects.equals(food.getVersion(), ifMatchVersion)) {
            throw BusinessException.conflict("CONCURRENCY_CONFLICT",
                    "Món ăn đã được cập nhật bởi giao dịch khác, vui lòng tải lại và thử lại.");
        }
        food.setStatus("INACTIVE");
        return FoodDto.fromEntity(foodRepository.saveChanges(food));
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
        int updated = foodRepository.decrementStockAtomic(id, quantity);
        if (updated == 1) {
            return FoodDto.fromEntity(findFood(id));
        }
        Food food = findFoodForUpdate(id);
        requireActive(food);
        throw BusinessException.conflict("INSUFFICIENT_STOCK", "Món \"" + food.getName() + "\" không đủ tồn kho.");
    }

    @Transactional
    public void releaseStock(long id, int quantity) {
        int updated = foodRepository.incrementStockAtomic(id, quantity);
        if (updated == 0) {
            throw foodNotFound();
        }
    }

    private Food findFood(long id) {
        return foodRepository.findById(id).orElseThrow(FoodService::foodNotFound);
    }

    private Food findFoodForUpdate(long id) {
        return foodRepository.findByIdForUpdate(id).orElseThrow(FoodService::foodNotFound);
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

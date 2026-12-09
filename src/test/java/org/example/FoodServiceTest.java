package org.example;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.example.common.BusinessException;
import org.example.dto.FoodRequest;
import org.example.entity.Food;
import org.example.repository.CategoryRepository;
import org.example.repository.FoodRepository;
import org.example.service.FoodService;
import org.junit.jupiter.api.Test;

class FoodServiceTest {
    private final FoodRepository foods = mock(FoodRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final FoodService service = new FoodService(foods, categories);

    private static FoodRequest request(String name) {
        return request(1L, name);
    }

    private static FoodRequest request(long categoryId, String name) {
        return new FoodRequest(categoryId, name, null, new BigDecimal("50000"), null, null, null);
    }

    private static Food food(long id, int stock, String status) {
        return Food.builder().id(id).categoryId(1L).name("Phở").price(new BigDecimal("40000.00"))
                .stockQuantity(stock).status(status).version(0L).build();
    }

    private static void assertError(BusinessException.Type type, String code, org.junit.jupiter.api.function.Executable action) {
        var error = assertThrows(BusinessException.class, action);
        assertEquals(type, error.type());
        assertEquals(code, error.code());
    }

    @Test void updateWithoutStockOrStatusKeepsCurrentValues() {
        var food = food(7, 25, "INACTIVE");
        when(foods.findByIdForUpdate(7L)).thenReturn(Optional.of(food));
        when(foods.saveChanges(any())).thenAnswer(call -> call.getArgument(0));
        when(categories.existsById(1L)).thenReturn(true);

        var result = service.updateFood(7L, request("Phở bò"), 0L);

        assertEquals(25, result.stockQuantity());
        assertEquals("INACTIVE", result.status());
        assertEquals(new BigDecimal("50000"), result.price());
        assertEquals("Phở bò", food.getName());
    }

    @Test void updateChecksFoodCategoryAndNameOfOtherFoods() {
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.updateFood(7L, request("Phở"), 0L));
        when(foods.findByIdForUpdate(7L)).thenReturn(Optional.of(food(7, 25, "ACTIVE")));
        when(foods.saveChanges(any())).thenAnswer(call -> call.getArgument(0));
        assertError(BusinessException.Type.NOT_FOUND, "CATEGORY_NOT_FOUND", () -> service.updateFood(7L, request(2L, "Phở"), 0L));
        when(categories.existsById(1L)).thenReturn(true);
        when(foods.existsByNameAndIdNot("Phở Gà", 7L)).thenReturn(true);
        assertError(BusinessException.Type.CONFLICT, "FOOD_NAME_CONFLICT", () -> service.updateFood(7L, request(" Phở Gà "), 0L));
        assertEquals("Phở", service.updateFood(7L, request("Phở"), 0L).name());
    }

    @Test void deleteOnlyStopsSelling() {
        var food = food(7, 25, "ACTIVE");
        when(foods.findByIdForUpdate(7L)).thenReturn(Optional.of(food));
        when(foods.saveChanges(any())).thenAnswer(call -> call.getArgument(0));
        var deleted = service.deleteFood(7L);
        assertEquals("INACTIVE", food.getStatus());
        assertEquals("INACTIVE", deleted.status());
        assertEquals(0L, deleted.version());
        verify(foods, never()).delete(any());
        verify(foods).saveChanges(food);
    }

    @Test void adminReadsInactiveFoodWhilePublicRejectsItAndDeleteRespectsIfMatch() {
        var inactive = food(8, 5, "INACTIVE");
        inactive.setVersion(4L);
        when(foods.findById(8L)).thenReturn(Optional.of(inactive));
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.getFoodById(8L));
        var adminDto = service.getFoodByIdForAdmin(8L);
        assertEquals("INACTIVE", adminDto.status());
        assertEquals(4L, adminDto.version());
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.getFoodByIdForAdmin(99L));

        when(foods.findByIdForUpdate(8L)).thenReturn(Optional.of(inactive));
        assertError(BusinessException.Type.CONFLICT, "CONCURRENCY_CONFLICT", () -> service.deleteFood(8L, 3L));
    }

    @Test void createUsesDefaultsAndChecksNameAcrossWholeMenu() {
        when(categories.existsById(1L)).thenReturn(true);
        when(foods.saveChanges(any())).thenAnswer(call -> call.getArgument(0));

        var created = service.createFood(request("  Cơm Gà "));
        assertEquals("Cơm Gà", created.name());
        assertEquals(0, created.stockQuantity());
        assertEquals("ACTIVE", created.status());
        verify(foods).existsByName("Cơm Gà");

        when(foods.existsByName("CƠM GÀ")).thenReturn(true);
        assertError(BusinessException.Type.CONFLICT, "FOOD_NAME_CONFLICT", () -> service.createFood(request("CƠM GÀ")));
    }

    @Test void missingCategoryOrFoodIsNotFound() {
        assertError(BusinessException.Type.NOT_FOUND, "CATEGORY_NOT_FOUND", () -> service.createFood(request("Phở")));
        assertError(BusinessException.Type.NOT_FOUND, "CATEGORY_NOT_FOUND", () -> service.getActiveFoods(9L));
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.getFoodById(9L));
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.deleteFood(9L));
        when(foods.findById(8L)).thenReturn(Optional.of(food(8, 3, "INACTIVE")));
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.getFoodById(8L));
    }

    @Test void searchEscapesLikeWildcardsAndRejectsBadKeywords() {
        service.searchFoods(" 50%_off! ", null);
        verify(foods).searchActive("50!%!_off!!", null);
        for (String keyword : new String[]{null, " ", "x".repeat(101)}) {
            assertError(BusinessException.Type.INVALID, "VALIDATION_ERROR", () -> service.searchFoods(keyword, null));
        }
    }

    @Test void cartCanOnlyAddExistingActiveFood() {
        when(foods.findById(1L)).thenReturn(Optional.of(food(1, 0, "ACTIVE")));
        when(foods.findById(2L)).thenReturn(Optional.of(food(2, 5, "INACTIVE")));
        assertEquals(1L, service.getAvailableFood(1).id());
        assertError(BusinessException.Type.CONFLICT, "FOOD_UNAVAILABLE", () -> service.getAvailableFood(2));
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.getAvailableFood(3));
    }

    @Test void findByIdsReturnsDisplayInfoKeyedById() {
        when(foods.findAllById(List.of(1L, 2L))).thenReturn(List.of(food(1, 5, "ACTIVE"), food(2, 0, "INACTIVE")));
        var result = service.findByIds(List.of(1L, 2L));
        assertEquals(2, result.size());
        assertEquals("INACTIVE", result.get(2L).status());
    }

    @Test void reserveStockChecksAndDecrements() {
        when(foods.decrementStockAtomic(1L, 5)).thenReturn(1);
        when(foods.findById(1L)).thenReturn(Optional.of(food(1, 0, "ACTIVE")));
        var snapshot = service.reserveStock(1, 5);
        assertEquals(0, snapshot.stockQuantity());
        assertEquals("Phở", snapshot.name());
        assertEquals(new BigDecimal("40000.00"), snapshot.price());
        verify(foods).decrementStockAtomic(1L, 5);

        when(foods.decrementStockAtomic(1L, 1)).thenReturn(0);
        when(foods.findByIdForUpdate(1L)).thenReturn(Optional.of(food(1, 0, "ACTIVE")));
        assertError(BusinessException.Type.CONFLICT, "INSUFFICIENT_STOCK", () -> service.reserveStock(1, 1));

        when(foods.decrementStockAtomic(2L, 1)).thenReturn(0);
        when(foods.findByIdForUpdate(2L)).thenReturn(Optional.of(food(2, 5, "INACTIVE")));
        assertError(BusinessException.Type.CONFLICT, "FOOD_UNAVAILABLE", () -> service.reserveStock(2, 1));

        when(foods.decrementStockAtomic(3L, 1)).thenReturn(0);
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.reserveStock(3, 1));
    }

    @Test void checkoutErrorsNameTheFood() {
        when(foods.decrementStockAtomic(1L, 1)).thenReturn(0);
        when(foods.decrementStockAtomic(2L, 1)).thenReturn(0);
        when(foods.findByIdForUpdate(1L)).thenReturn(Optional.of(food(1, 0, "ACTIVE")));
        when(foods.findByIdForUpdate(2L)).thenReturn(Optional.of(food(2, 5, "INACTIVE")));
        assertEquals("Món \"Phở\" không đủ tồn kho.",
                assertThrows(BusinessException.class, () -> service.reserveStock(1, 1)).getMessage());
        assertEquals("Món \"Phở\" đã ngừng bán.",
                assertThrows(BusinessException.class, () -> service.reserveStock(2, 1)).getMessage());
    }

    @Test void releaseStockRestoresEvenForInactiveFood() {
        when(foods.incrementStockAtomic(2L, 3)).thenReturn(1);
        service.releaseStock(2, 3);
        verify(foods).incrementStockAtomic(2L, 3);

        when(foods.incrementStockAtomic(3L, 1)).thenReturn(0);
        assertError(BusinessException.Type.NOT_FOUND, "FOOD_NOT_FOUND", () -> service.releaseStock(3, 1));
    }

    @Test void updateStockEnforcesVersionPreconditionAndDetectsStaleVersion() {
        var existing = Food.builder().id(7L).categoryId(1L).name("Phở").price(new BigDecimal("40000.00"))
                .stockQuantity(15).status("ACTIVE").version(2L).build();
        when(foods.findByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(foods.saveChanges(any())).thenAnswer(call -> call.getArgument(0));
        when(categories.existsById(1L)).thenReturn(true);

        var withStockNoVersion = new FoodRequest(1L, "Phở", null, new BigDecimal("50000"), null, 20, "ACTIVE", null);
        assertError(BusinessException.Type.PRECONDITION_REQUIRED, "VERSION_PRECONDITION_REQUIRED",
                () -> service.updateFood(7L, withStockNoVersion, null));

        var metadataNoVersion = request("Phở");
        assertError(BusinessException.Type.PRECONDITION_REQUIRED, "VERSION_PRECONDITION_REQUIRED",
                () -> service.updateFood(7L, metadataNoVersion, null));
        assertError(BusinessException.Type.PRECONDITION_REQUIRED, "VERSION_PRECONDITION_REQUIRED",
                () -> service.updateFood(7L, metadataNoVersion));

        var withStaleBodyVersion = new FoodRequest(1L, "Phở", null, new BigDecimal("50000"), null, 20, "ACTIVE", 1L);
        assertError(BusinessException.Type.CONFLICT, "CONCURRENCY_CONFLICT",
                () -> service.updateFood(7L, withStaleBodyVersion, null));

        var metadataWithStaleIfMatch = request("Phở");
        assertError(BusinessException.Type.CONFLICT, "CONCURRENCY_CONFLICT",
                () -> service.updateFood(7L, metadataWithStaleIfMatch, 1L));

        var mismatchedHeaders = new FoodRequest(1L, "Phở", null, new BigDecimal("50000"), null, 20, "ACTIVE", 2L);
        assertError(BusinessException.Type.INVALID, "VALIDATION_ERROR",
                () -> service.updateFood(7L, mismatchedHeaders, 3L));

        var matchingBodyVersion = new FoodRequest(1L, "Phở", null, new BigDecimal("50000"), null, 20, "ACTIVE", 2L);
        var updated = service.updateFood(7L, matchingBodyVersion, null);
        assertEquals(20, updated.stockQuantity());

        var matchingIfMatch = new FoodRequest(1L, "Phở", null, new BigDecimal("50000"), null, 25, "ACTIVE", null);
        var updatedViaHeader = service.updateFood(7L, matchingIfMatch, 2L);
        assertEquals(25, updatedViaHeader.stockQuantity());
    }
}

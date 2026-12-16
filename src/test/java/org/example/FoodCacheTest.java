package org.example;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.example.common.BusinessException;
import org.example.config.CacheConfiguration;
import org.example.dto.CreateOrderRequest;
import org.example.dto.FoodRequest;
import org.example.entity.Cart;
import org.example.entity.CartItem;
import org.example.entity.Food;
import org.example.entity.Order;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.repository.CategoryRepository;
import org.example.repository.FoodRepository;
import org.example.repository.OrderRepository;
import org.example.service.CartService;
import org.example.service.FoodService;
import org.example.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(classes = {CacheConfiguration.class, FoodService.class, OrderService.class})
class FoodCacheTest {

    @Autowired FoodService foodService;
    @Autowired OrderService orderService;
    @Autowired CacheManager cacheManager;

    @MockitoBean FoodRepository foodRepository;
    @MockitoBean CategoryRepository categoryRepository;
    @MockitoBean OrderRepository orderRepository;
    @MockitoBean CartService cartService;
    @MockitoBean Clock clock;

    @BeforeEach
    void resetCaches() {
        cacheManager.getCacheNames().forEach(name -> {
            var cache = cacheManager.getCache(name);
            if (cache != null) cache.clear();
        });
        when(clock.instant()).thenReturn(Instant.parse("2026-10-07T00:00:00Z"));
    }

    private static Food food(long id, String name, int stock, String status) {
        return Food.builder()
                .id(id)
                .categoryId(1L)
                .name(name)
                .description("Mô tả " + name)
                .price(new BigDecimal("50000.00"))
                .stockQuantity(stock)
                .status(status)
                .build();
    }

    private static FoodRequest request(String name) {
        return new FoodRequest(1L, name, "Mô tả mới", new BigDecimal("55000.00"), null, 10, "ACTIVE");
    }

    @Test
    void secondReadHitsCacheWithoutTouchingRepository() {
        var pho = food(1L, "Phở bò", 20, "ACTIVE");
        when(categoryRepository.existsById(1L)).thenReturn(true);
        when(foodRepository.findActive(null)).thenReturn(List.of(pho));
        when(foodRepository.findActive(1L)).thenReturn(List.of(pho));
        when(foodRepository.findById(1L)).thenReturn(Optional.of(pho));
        when(foodRepository.searchActive("Phở", null)).thenReturn(List.of(pho));

        assertEquals(1, foodService.getActiveFoods(null).size());
        assertEquals(1, foodService.getActiveFoods(null).size());
        verify(foodRepository, times(1)).findActive(null);

        assertEquals(1, foodService.getActiveFoods(1L).size());
        assertEquals(1, foodService.getActiveFoods(1L).size());
        verify(foodRepository, times(1)).findActive(1L);
        verify(categoryRepository, times(1)).existsById(1L);

        assertEquals("Phở bò", foodService.getFoodById(1L).name());
        assertEquals("Phở bò", foodService.getFoodById(1L).name());
        verify(foodRepository, times(1)).findById(1L);

        assertEquals(1, foodService.searchFoods(" Phở ", null).size());
        assertEquals(1, foodService.searchFoods("phở", null).size());
        verify(foodRepository, times(1)).searchActive("Phở", null);
        verify(foodRepository, never()).searchActive("phở", null);
    }

    @Test
    void adminMutationsEvictMenuDetailAndSearchCaches() {
        var pho = food(1L, "Phở bò", 20, "ACTIVE");
        when(categoryRepository.existsById(1L)).thenReturn(true);
        when(foodRepository.findActive(null)).thenReturn(List.of(pho));
        when(foodRepository.findById(1L)).thenReturn(Optional.of(pho));
        when(foodRepository.searchActive("phở", null)).thenReturn(List.of(pho));
        when(foodRepository.save(any())).thenAnswer(inv -> {
            Food saved = inv.getArgument(0);
            saved.setId(2L);
            return saved;
        });

        // Warm caches
        foodService.getActiveFoods(null);
        foodService.getFoodById(1L);
        foodService.searchFoods("phở", null);

        // createFood evicts list & search
        foodService.createFood(request("Bún chả"));
        foodService.getActiveFoods(null);
        foodService.searchFoods("phở", null);
        verify(foodRepository, times(2)).findActive(null);
        verify(foodRepository, times(2)).searchActive("phở", null);

        // Detail cache for id=1 wasn't evicted by createFood yet, still cached
        foodService.getFoodById(1L);
        verify(foodRepository, times(1)).findById(1L);

        // updateFood evicts list, search, and detail(1)
        foodService.updateFood(1L, request("Phở bò đặc biệt"));
        foodService.getActiveFoods(null);
        foodService.searchFoods("phở", null);
        foodService.getFoodById(1L);
        verify(foodRepository, times(3)).findActive(null);
        verify(foodRepository, times(3)).searchActive("phở", null);
        // findById(1L): once for initial getFoodById, once inside updateFood, once after cache eviction
        verify(foodRepository, times(3)).findById(1L);

        // deleteFood evicts list, search, and detail(1)
        foodService.deleteFood(1L);
        foodService.getActiveFoods(null);
        foodService.searchFoods("phở", null);
        assertThrows(BusinessException.class, () -> foodService.getFoodById(1L));
        verify(foodRepository, times(4)).findActive(null);
        verify(foodRepository, times(4)).searchActive("phở", null);
        verify(foodRepository, times(5)).findById(1L);
    }

    @Test
    void checkoutAndStockOperationsNeverReadFromCache() {
        var pho = food(1L, "Phở bò", 10, "ACTIVE");
        var afterCheckout = food(1L, "Phở bò", 8, "ACTIVE");
        var afterReservation = food(1L, "Phở bò", 5, "ACTIVE");
        when(foodRepository.findById(1L)).thenReturn(Optional.of(pho), Optional.of(pho),
                Optional.of(afterCheckout), Optional.of(afterCheckout), Optional.of(afterReservation));
        when(foodRepository.reserveStock(1L, 2)).thenReturn(1);
        when(foodRepository.reserveStock(1L, 3)).thenReturn(1);
        when(foodRepository.findActive(null)).thenReturn(List.of(pho));
        var checkoutCart = Cart.builder().userId(4L).build();
        checkoutCart.getItems().add(CartItem.builder()
                .cart(checkoutCart).foodId(1L).quantity(2).build());
        when(cartService.getCartForCheckoutWithLock(4L)).thenReturn(checkoutCart);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(99L);
            return o;
        });

        // Warm menu & detail caches
        assertEquals(10, foodService.getFoodById(1L).stockQuantity());
        assertEquals(1, foodService.getActiveFoods(null).size());
        verify(foodRepository, times(1)).findById(1L);

        // Checkout must still call foodRepository.findById directly and decrement stock
        var order = orderService.create(4L, new CreateOrderRequest(
                OrderType.DINE_IN, "B01", null, null, null, PaymentMethod.CASH, null));

        assertEquals(99L, order.id());
        assertEquals(2, order.items().get(0).quantity());
        verify(foodRepository).reserveStock(1L, 2);
        verify(foodRepository, times(3)).findById(1L);

        // Calling reserveStock directly again also hits repository directly
        assertEquals(5, foodService.reserveStock(1L, 3).stockQuantity());
        verify(foodRepository).reserveStock(1L, 3);
        verify(foodRepository, times(5)).findById(1L);
    }

    @Test
    void invalidSearchKeywordIsNotCachedAndDoesNotFailSpel() {
        assertThrows(BusinessException.class, () -> foodService.searchFoods(null, null));
        assertThrows(BusinessException.class, () -> foodService.searchFoods("   ", null));
        assertThrows(BusinessException.class, () -> foodService.searchFoods("a".repeat(101), null));
        verifyNoInteractions(foodRepository);

        var searchCache = assertInstanceOf(
                CaffeineCache.class, cacheManager.getCache(CacheConfiguration.FOODS_SEARCH_CACHE));
        assertTrue(searchCache.getNativeCache().asMap().isEmpty());
    }
}

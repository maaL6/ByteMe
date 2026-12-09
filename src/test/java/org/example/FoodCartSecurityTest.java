package org.example;

import java.math.BigDecimal;
import java.time.Instant;
import org.example.controller.CartController;
import org.example.dto.FoodDto;
import org.example.service.CartService;
import org.example.common.BusinessException;
import org.example.config.SecurityConfiguration;
import org.example.controller.FoodController;
import org.example.service.FoodService;
import org.example.platform.security.LoginRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({FoodController.class, CartController.class})
@ActiveProfiles("test")
@Import(SecurityConfiguration.class)
class FoodCartSecurityTest {
    @Autowired MockMvc http;
    @MockitoBean FoodService foods;
    @MockitoBean CartService cart;
    @MockitoBean JwtDecoder decoder;
    @MockitoBean LoginRateLimiter limiter;

    @BeforeEach void tokens() {
        for (String role : new String[]{"CUSTOMER", "EMPLOYEE", "ADMIN"}) {
            token(role, "4", role);
        }
    }

    private void token(String value, String subject, String role) {
        when(decoder.decode(value)).thenReturn(Jwt.withTokenValue(value).header("alg", "RS256")
                .subject(subject).claim("role", role).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300)).build());
    }

    @Test void publicMenuWorksWithoutTokenButFoodWritesRequireAuthentication() throws Exception {
        http.perform(get("/api/foods")).andExpect(status().isOk());
        http.perform(post("/api/foods").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        http.perform(put("/api/foods/1").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        http.perform(delete("/api/foods/1")).andExpect(status().isUnauthorized());
        verify(foods).getActiveFoods(null);
    }

    @Test void onlyAdminCanWriteFoods() throws Exception {
        String body = "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"stockQuantity\":10}";
        for (String role : new String[]{"CUSTOMER", "EMPLOYEE"}) {
            http.perform(post("/api/foods").header("Authorization", "Bearer " + role)
                    .contentType("application/json").content(body)).andExpect(status().isForbidden());
            http.perform(put("/api/foods/1").header("Authorization", "Bearer " + role)
                    .contentType("application/json").content(body)).andExpect(status().isForbidden());
            http.perform(delete("/api/foods/1").header("Authorization", "Bearer " + role))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(foods);
        http.perform(delete("/api/foods/1").header("Authorization", "Bearer ADMIN"))
                .andExpect(status().isNoContent());
        verify(foods).deleteFood(1L);
    }

    @Test void cartUsesJwtOwnerAndIgnoresSpoofedOwnerHeader() throws Exception {
        http.perform(get("/api/cart").header("X-User-Id", "4")).andExpect(status().isUnauthorized());
        http.perform(get("/api/cart").header("Authorization", "Bearer CUSTOMER")
                .header("X-User-Id", "5")).andExpect(status().isOk());
        verify(cart).getCart(4L);
    }

    @Test void onlyCustomersCanUseAnyCartEndpoint() throws Exception {
        for (String role : new String[]{"EMPLOYEE", "ADMIN"}) {
            http.perform(get("/api/cart").header("Authorization", "Bearer " + role)).andExpect(status().isForbidden());
            http.perform(post("/api/cart/items").header("Authorization", "Bearer " + role)
                    .contentType("application/json").content("{\"foodId\":1,\"quantity\":1}"))
                    .andExpect(status().isForbidden());
            http.perform(put("/api/cart/items/1").header("Authorization", "Bearer " + role)
                    .contentType("application/json").content("{\"quantity\":1}"))
                    .andExpect(status().isForbidden());
            http.perform(delete("/api/cart/items/1").header("Authorization", "Bearer " + role))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(cart);
    }

    @Test void invalidQuantitiesAndFoodIdsNeverReachCartService() throws Exception {
        for (String body : new String[]{"{\"foodId\":0,\"quantity\":1}", "{\"foodId\":1,\"quantity\":0}",
                "{\"foodId\":1,\"quantity\":1.5}"}) {
            http.perform(post("/api/cart/items").header("Authorization", "Bearer CUSTOMER")
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(cart);
    }

    @Test void foodInputBeyondColumnLimitsIs400AndNeverReachesService() throws Exception {
        for (String body : new String[]{
                "{\"categoryId\":1,\"name\":\"" + "x".repeat(151) + "\",\"price\":50000}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"imageUrl\":\"" + "u".repeat(2049) + "\"}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":12345678901234}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000.123}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":0}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"stockQuantity\":1.5}",
                "{\"categoryId\":0,\"name\":\"Pho\",\"price\":50000}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"description\":\"" + "d".repeat(16001) + "\"}"}) {
            http.perform(post("/api/foods").header("Authorization", "Bearer ADMIN")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(foods);
    }

    @Test void invalidPriceStockOrStatusIs400AndNeverReachesService() throws Exception {
        for (String body : new String[]{
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":-1000}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"stockQuantity\":-1}",
                "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"status\":\"DELETED\"}",
                "{\"categoryId\":1,\"name\":\"   \",\"price\":50000}"}) {
            http.perform(post("/api/foods").header("Authorization", "Bearer ADMIN")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(foods);
    }

    @Test void uniqueViolationIs409ConflictWithoutLeakingSqlDetails() throws Exception {
        when(cart.addToCart(org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new java.sql.SQLException("Duplicate entry 'secret@example.com' for key 'uq_users_email'", "23000", 1062)));
        http.perform(post("/api/cart/items").header("Authorization", "Bearer CUSTOMER")
                        .contentType("application/json").content("{\"foodId\":1,\"quantity\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("Dữ liệu trùng hoặc vi phạm ràng buộc."));
    }

    @Test void foodAndCartErrorsUseTheSharedErrorBody() throws Exception {
        when(foods.getFoodById(999L)).thenThrow(BusinessException.notFound("FOOD_NOT_FOUND", "Không tìm thấy món ăn."));
        http.perform(get("/api/foods/999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOOD_NOT_FOUND")).andExpect(jsonPath("$.path").value("/api/foods/999"))
                .andExpect(jsonPath("$.message").value("Không tìm thấy món ăn."));
        http.perform(get("/api/foods/search")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        http.perform(post("/api/cart/items").header("Authorization", "Bearer CUSTOMER")
                .contentType("application/json").content("{\"foodId\":0,\"quantity\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("foodId"));
    }

    @Test void foodEtagIfMatchAndPreconditionResponsesWorkAsContracted() throws Exception {
        FoodDto dto = new FoodDto(1L, 1L, "Pho", null, new BigDecimal("50000"), null, 10, "ACTIVE", 3L);
        when(foods.getFoodById(1L)).thenReturn(dto);
        when(foods.createFood(any())).thenReturn(dto);
        when(foods.updateFood(eq(1L), any(), eq(3L))).thenReturn(dto);

        http.perform(get("/api/foods/1"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"3\""))
                .andExpect(jsonPath("$.version").value(3));

        String body = "{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"stockQuantity\":10}";
        http.perform(post("/api/foods").header("Authorization", "Bearer ADMIN")
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"3\""));

        for (String validIfMatch : new String[]{"\"3\"", "W/\"3\"", "3"}) {
            http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                            .header("If-Match", validIfMatch)
                            .contentType("application/json").content(body))
                    .andExpect(status().isOk())
                    .andExpect(header().string("ETag", "\"3\""));
        }

        for (String invalidIfMatch : new String[]{"abc", "-1", ""}) {
            http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                            .header("If-Match", invalidIfMatch)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }

        http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                        .contentType("application/json")
                        .content("{\"categoryId\":1,\"name\":\"Pho\",\"price\":50000,\"expectedVersion\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        when(foods.updateFood(eq(1L), any(), eq(null)))
                .thenThrow(BusinessException.preconditionRequired("VERSION_PRECONDITION_REQUIRED", "Missing version"));
        http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                        .contentType("application/json").content(body))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("VERSION_PRECONDITION_REQUIRED"));

        when(foods.updateFood(eq(1L), any(), eq(2L)))
                .thenThrow(BusinessException.conflict("CONCURRENCY_CONFLICT", "Stale version"));
        http.perform(put("/api/foods/1").header("Authorization", "Bearer ADMIN")
                        .header("If-Match", "\"2\"")
                        .contentType("application/json").content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENCY_CONFLICT"));
    }

    @Test void adminCanReadInactiveFoodWithEtagAndDeleteSupportsEtagAndIfMatch() throws Exception {
        FoodDto inactiveDto = new FoodDto(2L, 1L, "Bun Bo", null, new BigDecimal("55000"), null, 0, "INACTIVE", 4L);
        when(foods.getFoodByIdForAdmin(2L)).thenReturn(inactiveDto);
        when(foods.getFoodById(2L)).thenThrow(BusinessException.notFound("FOOD_NOT_FOUND", "Không tìm thấy món ăn."));

        http.perform(get("/api/foods/2").header("Authorization", "Bearer ADMIN"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"4\""))
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.version").value(4));

        http.perform(get("/api/foods/2")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOOD_NOT_FOUND"));
        http.perform(get("/api/foods/2").header("Authorization", "Bearer CUSTOMER")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOOD_NOT_FOUND"));
        http.perform(get("/api/foods/2").header("Authorization", "Bearer EMPLOYEE")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOOD_NOT_FOUND"));
        when(decoder.decode("invalid-jwt")).thenThrow(new org.springframework.security.oauth2.jwt.BadJwtException("invalid"));
        http.perform(get("/api/foods/2").header("Authorization", "Bearer invalid-jwt")).andExpect(status().isUnauthorized());

        when(foods.deleteFood(2L, 4L)).thenReturn(new FoodDto(2L, 1L, "Bun Bo", null, new BigDecimal("55000"), null, 0, "INACTIVE", 5L));
        http.perform(delete("/api/foods/2").header("Authorization", "Bearer ADMIN")
                        .header("If-Match", "\"4\""))
                .andExpect(status().isNoContent())
                .andExpect(header().string("ETag", "\"5\""));
        verify(foods).deleteFood(2L, 4L);

        http.perform(delete("/api/foods/2").header("Authorization", "Bearer ADMIN")
                        .header("If-Match", "bad-etag"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        when(foods.deleteFood(2L, 3L)).thenThrow(BusinessException.conflict("CONCURRENCY_CONFLICT", "Stale"));
        http.perform(delete("/api/foods/2").header("Authorization", "Bearer ADMIN")
                        .header("If-Match", "\"3\""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENCY_CONFLICT"));
    }
}

package org.example.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.dto.FoodDto;
import org.example.dto.FoodRequest;
import org.example.service.FoodService;
import org.example.shared.api.AuthenticatedUser;
import org.example.shared.api.Role;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/foods")
@RequiredArgsConstructor
public class FoodController {

    private final FoodService foodService;

    @GetMapping
    public ResponseEntity<List<FoodDto>> getFoods(@RequestParam(required = false) Long categoryId) {
        return ResponseEntity.ok(foodService.getActiveFoods(categoryId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<FoodDto> getFoodById(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        boolean isAdmin = user != null && user.role() == Role.ADMIN;
        FoodDto dto = isAdmin ? foodService.getFoodByIdForAdmin(id) : foodService.getFoodById(id);
        return withEtag(ResponseEntity.ok(), dto);
    }

    @GetMapping("/search")
    public ResponseEntity<List<FoodDto>> searchFoods(
            @RequestParam String q,
            @RequestParam(required = false) Long categoryId) {
        return ResponseEntity.ok(foodService.searchFoods(q, categoryId));
    }

    @PostMapping
    public ResponseEntity<FoodDto> createFood(@Valid @RequestBody FoodRequest request) {
        return withEtag(ResponseEntity.status(HttpStatus.CREATED), foodService.createFood(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<FoodDto> updateFood(
            @PathVariable Long id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody FoodRequest request) {
        Long ifMatchVersion = parseIfMatchVersion(ifMatch);
        return withEtag(ResponseEntity.ok(), foodService.updateFood(id, request, ifMatchVersion));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteFood(
            @PathVariable Long id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        Long ifMatchVersion = parseIfMatchVersion(ifMatch);
        FoodDto deleted = ifMatchVersion == null
                ? foodService.deleteFood(id)
                : foodService.deleteFood(id, ifMatchVersion);
        ResponseEntity.HeadersBuilder<?> response = ResponseEntity.noContent();
        applyEtag(response, deleted);
        return response.build();
    }

    private static ResponseEntity<FoodDto> withEtag(ResponseEntity.BodyBuilder builder, FoodDto dto) {
        applyEtag(builder, dto);
        return builder.body(dto);
    }

    private static void applyEtag(ResponseEntity.HeadersBuilder<?> builder, FoodDto dto) {
        if (dto != null && dto.version() != null) {
            builder.eTag("\"" + dto.version() + "\"");
        }
    }

    private static Long parseIfMatchVersion(String ifMatch) {
        if (ifMatch == null) {
            return null;
        }
        String raw = ifMatch.trim();
        if (raw.startsWith("W/")) {
            raw = raw.substring(2).trim();
        }
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1).trim();
        }
        if (raw.isEmpty()) {
            throw BusinessException.invalid("VALIDATION_ERROR", "Header If-Match không hợp lệ.");
        }
        try {
            long version = Long.parseLong(raw);
            if (version < 0) {
                throw BusinessException.invalid("VALIDATION_ERROR", "Header If-Match không được âm.");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw BusinessException.invalid("VALIDATION_ERROR", "Header If-Match không hợp lệ.");
        }
    }
}

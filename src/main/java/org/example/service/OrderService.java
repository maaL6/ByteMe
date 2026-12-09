package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.dto.FoodDto;
import org.example.dto.CreateOrderRequest;
import org.example.dto.OrderDto;
import org.example.dto.OrderPage;
import org.example.entity.*;
import org.example.repository.OrderRepository;
import org.example.shared.api.Role;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OrderService {
    // Default queue excludes finished orders.
    private static final List<OrderStatus> EMPLOYEE_QUEUE =
            List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.PROCESSING, OrderStatus.SHIPPING);

    private final OrderRepository orders;
    private final CartService cartService;
    private final FoodService foodService;
    private final Clock clock;

    // Checkout runs atomically.
    @Transactional
    public OrderDto create(long customerId, CreateOrderRequest request) {
        CreateOrderRequest input = applyOrderTypeRules(request);
        Map<Long, Integer> cart = cartService.getItemsForCheckout(customerId);
        if (cart.isEmpty()) throw BusinessException.invalid("EMPTY_CART", "Giỏ hàng đang rỗng.");

        Instant now = now();
        Order order = Order.builder()
                .userId(customerId)
                .orderType(input.orderType())
                .status(OrderStatus.PENDING)
                .tableNumber(input.tableNumber())
                .recipientName(input.recipientName())
                .shippingPhone(input.shippingPhone())
                .shippingAddress(input.shippingAddress())
                .paymentMethod(input.paymentMethod())
                .note(input.note())
                .createdAt(now)
                .updatedAt(now)
                .build();
        // Reserve stock in deterministic foodId ASC order to prevent AB-BA lock cycles.
        Map<Long, FoodDto> reservedByFoodId = new HashMap<>(cart.size() * 2);
        cart.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> reservedByFoodId.put(
                        entry.getKey(),
                        foodService.reserveStock(entry.getKey(), entry.getValue())));
        // Snapshot items in cart insertion order.
        cart.forEach((foodId, quantity) -> {
            FoodDto food = reservedByFoodId.get(foodId);
            order.getItems().add(OrderItem.builder()
                    .order(order)
                    .foodId(foodId)
                    .foodName(food.name())
                    .unitPrice(food.price())
                    .quantity(quantity)
                    .build());
        });
        Order saved = orders.save(order);
        // Clear the cart after saving.
        cartService.clearCart(customerId);
        return OrderDto.fromEntity(saved);
    }

    @Transactional(readOnly = true)
    public OrderPage list(long userId, Role role, OrderStatus status, OrderType type, int page, int size) {
        // Check page bounds and prevent offset overflow.
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size) {
            throw BusinessException.invalid("VALIDATION_ERROR", "page >= 0; size từ 1 đến 100.");
        }
        List<OrderStatus> statuses;
        if (status != null) statuses = List.of(status);
        else if (role == Role.EMPLOYEE) statuses = EMPLOYEE_QUEUE;
        else statuses = List.of(OrderStatus.values());
        // Customers only see their own orders.
        Long ownerId = role == Role.CUSTOMER ? userId : null;

        List<OrderDto> content = orders.findPage(ownerId, statuses, type, page, size).stream()
                .map(OrderDto::fromEntity).toList();
        return new OrderPage(content, page, size, orders.countMatching(ownerId, statuses, type));
    }

    @Transactional(readOnly = true)
    public OrderDto get(long userId, Role role, long orderId) {
        Order order = orders.findById(orderId).orElseThrow(OrderService::orderNotFound);
        if (role == Role.CUSTOMER) requireOwner(order, userId);
        return OrderDto.fromEntity(order);
    }

    @Transactional
    public OrderDto cancel(long customerId, long orderId) {
        Order order = orders.findById(orderId).orElseThrow(OrderService::orderNotFound);
        requireOwner(order, customerId);
        // Customers can cancel pending orders only.
        if (order.getStatus() != OrderStatus.PENDING) throw invalidTransition();
        long expectedVersion = order.getVersion() != null ? order.getVersion() : 0L;
        Instant now = now();
        int updated = orders.cancelOrderAtomic(orderId, List.of(OrderStatus.PENDING), expectedVersion, now);
        if (updated != 1) throw invalidTransition();
        releaseOrderStockSorted(order);
        return toUpdatedDto(order, OrderStatus.CANCELLED, customerId, now);
    }

    @Transactional
    public OrderDto confirm(long employeeId, long orderId) {
        return updateStatus(employeeId, orderId, OrderStatus.CONFIRMED);
    }

    @Transactional
    public OrderDto updateStatus(long employeeId, long orderId, OrderStatus next) {
        if (next == OrderStatus.PENDING)
            throw BusinessException.invalid("VALIDATION_ERROR", "Không thể chuyển đơn về PENDING.");
        Order order = orders.findById(orderId).orElseThrow(OrderService::orderNotFound);
        if (!canMove(order, next)) throw invalidTransition();
        long expectedVersion = order.getVersion() != null ? order.getVersion() : 0L;
        Instant now = now();
        int updated = switch (next) {
            case CANCELLED -> orders.cancelOrderAtomic(
                    orderId,
                    List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.PROCESSING),
                    expectedVersion,
                    now);
            case CONFIRMED -> orders.confirmOrderAtomic(orderId, employeeId, expectedVersion, now);
            case PROCESSING, SHIPPING, COMPLETED -> orders.advanceStatusAtomic(
                    orderId,
                    order.getStatus(),
                    next,
                    expectedVersion,
                    now,
                    next == OrderStatus.COMPLETED ? now : null);
            case PENDING -> 0;
        };
        if (updated != 1) throw invalidTransition();
        if (next == OrderStatus.CANCELLED) {
            releaseOrderStockSorted(order);
        }
        return toUpdatedDto(order, next, employeeId, now);
    }

    // Allowed transitions depend on order type.
    private static boolean canMove(Order order, OrderStatus next) {
        return switch (order.getStatus()) {
            case PENDING -> next == OrderStatus.CONFIRMED || next == OrderStatus.CANCELLED;
            case CONFIRMED -> next == OrderStatus.PROCESSING || next == OrderStatus.CANCELLED;
            case PROCESSING -> next == OrderStatus.CANCELLED
                    || (order.getOrderType() == OrderType.DINE_IN && next == OrderStatus.COMPLETED)
                    || (order.getOrderType() == OrderType.DELIVERY && next == OrderStatus.SHIPPING);
            case SHIPPING -> next == OrderStatus.COMPLETED;
            case COMPLETED, CANCELLED -> false;
        };
    }

    private void releaseOrderStockSorted(Order order) {
        order.getItems().stream()
                .sorted(Comparator.comparing(OrderItem::getFoodId))
                .forEach(item -> foodService.releaseStock(item.getFoodId(), item.getQuantity()));
    }

    private static OrderDto toUpdatedDto(Order order, OrderStatus next, long actorId, Instant now) {
        return OrderDto.fromEntity(order).withTransition(
                next,
                next == OrderStatus.CONFIRMED ? Long.valueOf(actorId) : order.getConfirmedBy(),
                next == OrderStatus.CONFIRMED ? now : order.getConfirmedAt(),
                next == OrderStatus.CANCELLED ? now : order.getCancelledAt(),
                next == OrderStatus.COMPLETED ? now : order.getCompletedAt(),
                now);
    }

    // Validate fields for each order type.
    private static CreateOrderRequest applyOrderTypeRules(CreateOrderRequest input) {
        String note = trimToNull(input.note());
        if (input.orderType() == OrderType.DINE_IN) {
            if (input.recipientName() != null || input.shippingPhone() != null || input.shippingAddress() != null
                    || input.paymentMethod() == PaymentMethod.COD)
                throw BusinessException.invalid("VALIDATION_ERROR", "DINE_IN không nhận thông tin giao hàng hoặc thanh toán COD.");
            return new CreateOrderRequest(input.orderType(), required(input.tableNumber(), "tableNumber"),
                    null, null, null, input.paymentMethod(), note);
        }
        if (input.tableNumber() != null || input.paymentMethod() == PaymentMethod.CASH)
            throw BusinessException.invalid("VALIDATION_ERROR", "DELIVERY không nhận tableNumber hoặc thanh toán CASH.");
        return new CreateOrderRequest(input.orderType(), null, required(input.recipientName(), "recipientName"),
                required(input.shippingPhone(), "shippingPhone"),
                required(input.shippingAddress(), "shippingAddress"), input.paymentMethod(), note);
    }

    private static String required(String value, String field) {
        String result = trimToNull(value);
        if (result == null) throw BusinessException.invalid("VALIDATION_ERROR", field + " là bắt buộc với loại đơn này.");
        return result;
    }

    // Treat blank text as missing.
    private static String trimToNull(String value) {
        String result = value == null ? null : value.trim();
        return result == null || result.isEmpty() ? null : result;
    }

    private static void requireOwner(Order order, long customerId) {
        if (!order.getUserId().equals(customerId))
            throw BusinessException.forbidden("FORBIDDEN", "Đơn hàng không thuộc khách hàng hiện tại.");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static BusinessException orderNotFound() {
        return BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng.");
    }

    private static BusinessException invalidTransition() {
        return BusinessException.conflict("INVALID_ORDER_TRANSITION", "Không thể chuyển trạng thái đơn hàng.");
    }
}

package org.example.repository;

import org.example.entity.OrderStatus;

import java.time.Instant;
import java.util.Collection;

/**
 * Custom conditional atomic order state transitions with L1-safe single-entity synchronization.
 */
public interface OrderRepositoryCustom {
    int cancelOrderAtomic(long orderId, Collection<OrderStatus> allowedStatuses, long expectedVersion, Instant cancelledAt);

    int confirmOrderAtomic(long orderId, long employeeId, long expectedVersion, Instant now);

    int advanceStatusAtomic(long orderId, OrderStatus expectedStatus, OrderStatus nextStatus, long expectedVersion, Instant now, Instant completedAt);
}

package org.example.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.example.entity.Order;
import org.example.entity.OrderStatus;

import java.time.Instant;
import java.util.Collection;

/**
 * Custom conditional atomic Order state transition updates using JPQL bulk updates
 * and targeted single-entity L1 cache refresh instead of {@code em.clear()}.
 */
public class OrderRepositoryImpl implements OrderRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public int cancelOrderAtomic(long orderId, Collection<OrderStatus> allowedStatuses, long expectedVersion, Instant cancelledAt) {
        if (allowedStatuses == null || allowedStatuses.isEmpty()) {
            return 0;
        }
        entityManager.flush();
        int updated = entityManager.createQuery("""
                update Order o
                set o.status = :cancelledStatus,
                    o.cancelledAt = :now,
                    o.version = o.version + 1L,
                    o.updatedAt = :now
                where o.id = :id
                  and o.status in :allowed
                  and o.version = :expectedVersion
                """)
                .setParameter("cancelledStatus", OrderStatus.CANCELLED)
                .setParameter("now", cancelledAt)
                .setParameter("id", orderId)
                .setParameter("allowed", allowedStatuses)
                .setParameter("expectedVersion", expectedVersion)
                .executeUpdate();
        if (updated > 0) {
            PersistenceContextSync.refreshIfManaged(entityManager, Order.class, orderId);
        }
        return updated;
    }

    @Override
    public int confirmOrderAtomic(long orderId, long employeeId, long expectedVersion, Instant now) {
        entityManager.flush();
        int updated = entityManager.createQuery("""
                update Order o
                set o.status = :confirmedStatus,
                    o.confirmedBy = :empId,
                    o.confirmedAt = :now,
                    o.version = o.version + 1L,
                    o.updatedAt = :now
                where o.id = :id
                  and o.status = :pendingStatus
                  and o.version = :expectedVersion
                """)
                .setParameter("confirmedStatus", OrderStatus.CONFIRMED)
                .setParameter("empId", employeeId)
                .setParameter("now", now)
                .setParameter("id", orderId)
                .setParameter("pendingStatus", OrderStatus.PENDING)
                .setParameter("expectedVersion", expectedVersion)
                .executeUpdate();
        if (updated > 0) {
            PersistenceContextSync.refreshIfManaged(entityManager, Order.class, orderId);
        }
        return updated;
    }

    @Override
    public int advanceStatusAtomic(long orderId, OrderStatus expectedStatus, OrderStatus nextStatus, long expectedVersion, Instant now, Instant completedAt) {
        entityManager.flush();
        String completedClause = completedAt != null ? ",\n                    o.completedAt = :completedAt" : "";
        var query = entityManager.createQuery("""
                update Order o
                set o.status = :next%s,
                    o.version = o.version + 1L,
                    o.updatedAt = :now
                where o.id = :id
                  and o.status = :expected
                  and o.version = :expectedVersion
                """.formatted(completedClause))
                .setParameter("next", nextStatus)
                .setParameter("now", now)
                .setParameter("id", orderId)
                .setParameter("expected", expectedStatus)
                .setParameter("expectedVersion", expectedVersion);
        if (completedAt != null) {
            query.setParameter("completedAt", completedAt);
        }
        int updated = query.executeUpdate();
        if (updated > 0) {
            PersistenceContextSync.refreshIfManaged(entityManager, Order.class, orderId);
        }
        return updated;
    }
}

package org.example.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.example.entity.Food;

/**
 * Custom atomic Food repository operations using direct SQL updates and
 * targeted single-entity L1 cache refresh instead of {@code em.clear()}.
 */
public class FoodRepositoryImpl implements FoodRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public int decrementStockAtomic(long id, int quantity) {
        if (quantity <= 0) {
            return 0;
        }
        entityManager.flush();
        int updated = entityManager.createNativeQuery("""
                UPDATE foods
                SET stock_quantity = stock_quantity - :qty,
                    version = version + 1,
                    updated_at = UTC_TIMESTAMP(6)
                WHERE id = :id
                  AND status = 'ACTIVE'
                  AND stock_quantity >= :qty
                """)
                .setParameter("qty", quantity)
                .setParameter("id", id)
                .executeUpdate();
        PersistenceContextSync.refreshIfManaged(entityManager, Food.class, id);
        return updated;
    }

    @Override
    public int incrementStockAtomic(long id, int quantity) {
        if (quantity <= 0) {
            return 0;
        }
        entityManager.flush();
        int updated = entityManager.createNativeQuery("""
                UPDATE foods
                SET stock_quantity = stock_quantity + :qty,
                    version = version + 1,
                    updated_at = UTC_TIMESTAMP(6)
                WHERE id = :id
                """)
                .setParameter("qty", quantity)
                .setParameter("id", id)
                .executeUpdate();
        if (updated > 0) {
            PersistenceContextSync.refreshIfManaged(entityManager, Food.class, id);
        }
        return updated;
    }
}

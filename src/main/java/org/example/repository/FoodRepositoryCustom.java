package org.example.repository;

/**
 * Custom atomic stock mutations with L1-safe single-entity synchronization.
 */
public interface FoodRepositoryCustom {
    int decrementStockAtomic(long id, int quantity);

    int incrementStockAtomic(long id, int quantity);
}

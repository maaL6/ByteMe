package org.example.repository;

import jakarta.persistence.LockModeType;
import org.example.entity.Cart;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CartRepository extends JpaRepository<Cart, Long> {
    Optional<Cart> findByUserId(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cart c where c.userId = :userId")
    Optional<Cart> findByUserIdWithLock(@Param("userId") Long userId);

    default void saveChanges(Cart cart) {
        saveAndFlush(cart);
    }
}

package org.example.repository;

import org.example.entity.Cart;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;

public interface CartRepository extends JpaRepository<Cart, Long> {
    Optional<Cart> findByUserId(Long userId);

    @Query("select c from Cart c left join fetch c.items where c.userId = :userId")
    Optional<Cart> findWithItemsByUserId(Long userId);

    default void saveChanges(Cart cart) {
        saveAndFlush(cart);
    }
}

package org.example.repository;

import jakarta.persistence.LockModeType;
import org.example.entity.Cart;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;

public interface CartRepository extends JpaRepository<Cart, Long> {
    // Lock hàng giỏ (SELECT ... FOR UPDATE) để thêm món và checkout cùng người dùng được tuần tự hóa:
    // món thêm vào không bị mất giữa hai tác thao tác đồng thời.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cart c where c.userId = :userId")
    Optional<Cart> findByUserIdForUpdate(Long userId);

    // Lấy giỏ kèm mục (tránh N+1) nhưng không khóa: dùng cho xem giỏ chỉ đọc.
    @Query("""
            select c from Cart c
            left join fetch c.items
            where c.userId = :userId""")
    Optional<Cart> findByUserId(Long userId);

    default void saveChanges(Cart cart) {
        saveAndFlush(cart);
    }
}

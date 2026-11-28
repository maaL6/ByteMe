package org.example.repository;

import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.example.entity.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {
    // Null owner or type disables that filter.
    String FILTER = """
            from Order o
            where (:userId is null or o.userId = :userId)
              and (:type is null or o.orderType = :type)
              and o.status in :statuses
            """;

    @Query("select o " + FILTER + " order by o.createdAt desc, o.id desc")
    List<Order> search(Long userId, Collection<OrderStatus> statuses, OrderType type, Pageable pageable);

    @Query("select count(o) " + FILTER)
    long countMatching(Long userId, Collection<OrderStatus> statuses, OrderType type);

    // Visit one index range per active status. Match the collation of orders.status.
    @Query(value = """
            select count(*)
            from json_table(:activeStatuses, '$[*]' columns (
                status varchar(20) character set utf8mb4 collate utf8mb4_0900_as_cs path '$'
            )) active
            straight_join orders o on o.status = active.status
            where (:type is null or o.order_type = :type)
            """, nativeQuery = true)
    long countEmployeeQueue(String activeStatuses, String type);

    default List<Order> findPage(Long userId, Collection<OrderStatus> statuses, OrderType type, int page, int size) {
        return search(userId, statuses, type, PageRequest.of(page, size));
    }
}

package org.example.repository;

import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.example.entity.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public interface OrderRepository extends JpaRepository<Order, Long>, OrderRepositoryCustom {
    // Null owner or type disables that filter.
    String FILTER = """
            from Order o
            where (:userId is null or o.userId = :userId)
              and (:type is null or o.orderType = :type)
              and o.status in :statuses
            """;

    @Query("select o.id " + FILTER + " order by o.createdAt desc, o.id desc")
    List<Long> findPageIds(Long userId, Collection<OrderStatus> statuses, OrderType type, Pageable pageable);

    @Query("select distinct o from Order o left join fetch o.items where o.id in :ids order by o.createdAt desc, o.id desc")
    List<Order> findAllWithItemsByIds(@Param("ids") Collection<Long> ids);

    @Query("select count(o) " + FILTER)
    long countMatching(Long userId, Collection<OrderStatus> statuses, OrderType type);

    default List<Order> findPage(Long userId, Collection<OrderStatus> statuses, OrderType type, int page, int size) {
        if (statuses == null || statuses.isEmpty()) {
            return List.of();
        }
        List<Long> ids = findPageIds(userId, statuses, type, PageRequest.of(page, size));
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Order> fetched = findAllWithItemsByIds(ids);
        Map<Long, Order> byId = new HashMap<>(fetched.size() * 2);
        for (Order order : fetched) {
            byId.put(order.getId(), order);
        }
        List<Order> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Order order = byId.get(id);
            if (order != null) {
                ordered.add(order);
            }
        }
        return ordered;
    }
}

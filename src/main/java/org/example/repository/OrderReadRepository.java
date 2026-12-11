package org.example.repository;

import org.example.dto.OrderReadHeader;
import org.example.dto.OrderReadItem;
import org.example.entity.Order;
import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface OrderReadRepository extends Repository<Order, Long> {

    @Query("""
            select new org.example.dto.OrderReadHeader(o.id, o.userId, o.orderType, o.status,
                o.tableNumber, o.recipientName, o.shippingPhone, o.shippingAddress, o.paymentMethod,
                o.note, o.confirmedBy, o.confirmedAt, o.cancelledAt, o.completedAt, o.createdAt, o.updatedAt)
            """ + OrderRepository.FILTER + " order by o.createdAt desc, o.id desc")
    List<OrderReadHeader> searchHeaders(Long userId, Collection<OrderStatus> statuses, OrderType type,
            Pageable pageable);

    default List<OrderReadHeader> findHeaders(Long userId, Collection<OrderStatus> statuses, OrderType type,
            int page, int size) {
        return searchHeaders(userId, statuses, type, PageRequest.of(page, size));
    }

    @Query("""
            select new org.example.dto.OrderReadItem(i.order.id, i.foodId, i.foodName, i.unitPrice, i.quantity)
            from OrderItem i
            where i.order.id in :orderIds
            order by i.order.id, i.id
            """)
    List<OrderReadItem> findItems(List<Long> orderIds);
}

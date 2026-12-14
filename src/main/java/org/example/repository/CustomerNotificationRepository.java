package org.example.repository;

import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
import org.example.platform.messaging.OrderEventJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CustomerNotificationRepository {

    public record InboxEntry(OrderEvent event, Instant readAt) {}

    private final JdbcTemplate jdbc;
    private final OrderEventJson json;

    public void saveIfNew(OrderEvent event) {
        jdbc.update("""
                INSERT INTO customer_notifications (event_id, user_id, payload, occurred_at) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE event_id = customer_notifications.event_id
                """, event.id().toString(), event.customerId(), json.write(event), utc(event.occurredAt()));
    }

    public List<InboxEntry> findPage(long customerId, int offset, int size) {
        return jdbc.query("""
                SELECT payload, read_at FROM customer_notifications WHERE user_id = ?
                ORDER BY occurred_at DESC, event_id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> {
            var readAt = rs.getObject("read_at", LocalDateTime.class);
            return new InboxEntry(json.read(rs.getString("payload")), readAt == null ? null : readAt.toInstant(ZoneOffset.UTC));
        }, customerId, size, offset);
    }

    public boolean markRead(long customerId, UUID id, Instant now) {
        String eventId = id.toString();
        int updated = jdbc.update("""
                UPDATE customer_notifications SET read_at = ? WHERE user_id = ? AND event_id = ? AND read_at IS NULL
                """, utc(now), customerId, eventId);
        return updated > 0 || Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM customer_notifications WHERE user_id = ? AND event_id = ?)
                """, Boolean.class, customerId, eventId));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

package org.example.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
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

    public record OutboxEntry(long sequenceId, String eventId, String routingKey, String payload) {}
    public record InboxEntry(OrderEvent event, Instant readAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public void enqueue(OrderEvent event) {
        jdbc.update("""
                INSERT INTO order_event_outbox (event_id, routing_key, payload) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE event_id = order_event_outbox.event_id
                """, event.id().toString(), event.type().routingKey(), encode(event));
    }

    public List<OutboxEntry> pending() {
        return jdbc.query("""
                SELECT sequence_id, event_id, routing_key, payload FROM order_event_outbox
                ORDER BY sequence_id LIMIT 100
                """, (rs, row) -> new OutboxEntry(rs.getLong("sequence_id"), rs.getString("event_id"),
                rs.getString("routing_key"), rs.getString("payload")));
    }

    public void removePublished(long sequenceId) {
        jdbc.update("DELETE FROM order_event_outbox WHERE sequence_id = ?", sequenceId);
    }

    public void saveIfNew(OrderEvent event) {
        jdbc.update("""
                INSERT INTO customer_notifications (event_id, user_id, payload, occurred_at) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE event_id = customer_notifications.event_id
                """, event.id().toString(), event.customerId(), encode(event), utc(event.occurredAt()));
    }

    public List<InboxEntry> findPage(long customerId, int offset, int size) {
        return jdbc.query("""
                SELECT payload, read_at FROM customer_notifications WHERE user_id = ?
                ORDER BY occurred_at DESC, event_id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> {
            var readAt = rs.getObject("read_at", LocalDateTime.class);
            return new InboxEntry(decode(rs.getString("payload")), readAt == null ? null : readAt.toInstant(ZoneOffset.UTC));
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

    public OrderEvent decode(String payload) {
        try {
            return json.readValue(payload, OrderEvent.class);
        } catch (JsonProcessingException invalid) {
            throw new IllegalArgumentException("Invalid order event payload", invalid);
        }
    }

    private String encode(OrderEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException invalid) {
            throw new IllegalArgumentException("Cannot serialize order event", invalid);
        }
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

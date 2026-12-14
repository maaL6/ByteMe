package org.example.repository;

import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
import org.example.platform.messaging.OrderEventJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class OrderEventOutboxRepository {

    public record OutboxEntry(long sequenceId, String eventId, String routingKey, String payload) {}

    private final JdbcTemplate jdbc;
    private final OrderEventJson json;

    public void enqueue(OrderEvent event) {
        jdbc.update("""
                INSERT INTO order_event_outbox (event_id, routing_key, payload) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE event_id = order_event_outbox.event_id
                """, event.id().toString(), event.routingKey(), json.write(event));
    }

    public List<OutboxEntry> pending() {
        return jdbc.query("""
                SELECT sequence_id, event_id, routing_key, payload FROM order_event_outbox
                ORDER BY sequence_id LIMIT 100
                """, (rs, row) -> new OutboxEntry(rs.getLong("sequence_id"), rs.getString("event_id"),
                rs.getString("routing_key"), rs.getString("payload")));
    }

    @Transactional
    public void removePublished(long sequenceId) {
        jdbc.update("DELETE FROM order_event_outbox WHERE sequence_id = ?", sequenceId);
    }
}

package org.example.platform.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.example.dto.OrderEvent;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OrderEventJson {

    private final ObjectMapper json;

    public OrderEvent read(String payload) {
        try {
            return json.readValue(payload, OrderEvent.class);
        } catch (JsonProcessingException invalid) {
            throw new IllegalArgumentException("Invalid order event payload", invalid);
        }
    }

    public String write(OrderEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException invalid) {
            throw new IllegalArgumentException("Cannot serialize order event", invalid);
        }
    }
}

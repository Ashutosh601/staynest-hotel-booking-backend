package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.OutboxEvent;
import com.ashutosh.airBnbApp.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OutboxService {
    private final OutboxEventRepository events;
    private final ObjectMapper mapper;

    public OutboxEvent record(String aggregateType, Object aggregateId, String eventType, Object payload) {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType(aggregateType);
        event.setAggregateId(String.valueOf(aggregateId));
        event.setEventType(eventType);
        try {
            event.setPayload(mapper.writeValueAsString(payload));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Outbox payload is not serializable", exception);
        }
        return events.save(event);
    }
}

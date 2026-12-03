package com.infotact.shadowbase.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Day 16: Kafka Consumer listening to Debezium CDC events on mockserver.sample_shop.customers.
 * Captures incoming change events in a bounded buffer and tracks consumption telemetry
 * ahead of dynamic SQL replay execution.
 */
@Service
@Slf4j
public class CdcReplayConsumer {

    private static final int MAX_RECENT_EVENTS = 50;
    public static final String CUSTOMERS_TOPIC = "mockserver.sample_shop.customers";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicLong totalConsumedEvents = new AtomicLong(0);
    private final Deque<Map<String, Object>> recentEvents = new ConcurrentLinkedDeque<>();

    @KafkaListener(
            topics = CUSTOMERS_TOPIC,
            groupId = "${spring.kafka.consumer.group-id:shadowbase-replay-group}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeCustomerEvent(ConsumerRecord<String, String> record) {
        if (record == null) {
            return;
        }

        String rawValue = record.value();
        if (rawValue == null || rawValue.isBlank()) {
            log.debug("Received tombstone/empty CDC record on topic [{}] offset [{}]",
                    record.topic(), record.offset());
            return;
        }

        long count = totalConsumedEvents.incrementAndGet();
        Map<String, Object> summary = extractEventSummary(record, rawValue);
        recentEvents.addFirst(summary);
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.pollLast();
        }

        log.info("CDC Consumer [#{}]: Topic [{}], Partition [{}], Offset [{}], Op [{}]",
                count, record.topic(), record.partition(), record.offset(), summary.get("op"));
    }

    private Map<String, Object> extractEventSummary(ConsumerRecord<String, String> record, String rawValue) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("topic", record.topic());
        entry.put("partition", record.partition());
        entry.put("offset", record.offset());
        entry.put("ts_ms", record.timestamp() > 0 ? record.timestamp() : System.currentTimeMillis());

        try {
            JsonNode root = objectMapper.readTree(rawValue);
            JsonNode payload = root.has("payload") ? root.get("payload") : root;

            String op = payload.has("op") ? payload.get("op").asText("unknown") : "unknown";
            String table = payload.path("source").path("table").asText("customers");

            entry.put("op", op);
            entry.put("table", table);
            if (payload.has("after") && !payload.get("after").isNull()) {
                entry.put("after", objectMapper.convertValue(payload.get("after"), Map.class));
            } else {
                entry.put("after", Map.of());
            }
        } catch (Exception ex) {
            log.warn("Non-JSON CDC payload at offset [{}]: {}", record.offset(), ex.getMessage());
            entry.put("op", "raw");
            entry.put("table", "customers");
            entry.put("after", Map.of("raw", rawValue));
        }
        return entry;
    }

    public long getTotalConsumedEvents() {
        return totalConsumedEvents.get();
    }

    public List<Map<String, Object>> getRecentEvents() {
        return new ArrayList<>(recentEvents);
    }

    public void resetStats() {
        totalConsumedEvents.set(0);
        recentEvents.clear();
    }
}

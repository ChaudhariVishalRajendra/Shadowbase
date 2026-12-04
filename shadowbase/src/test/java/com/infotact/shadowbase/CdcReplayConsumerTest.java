package com.infotact.shadowbase;

import com.infotact.shadowbase.service.CdcEventDeserializer;
import com.infotact.shadowbase.service.CdcReplayConsumer;
import com.infotact.shadowbase.service.DynamicSqlGeneratorService;
import com.infotact.shadowbase.service.ReplayStreamService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CdcReplayConsumerTest {

    private CdcReplayConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new CdcReplayConsumer(
                new CdcEventDeserializer(),
                new DynamicSqlGeneratorService(),
                new ReplayStreamService(),
                null
        );
    }

    @Test
    @DisplayName("Consume valid Debezium envelope JSON, store parsed fields, and synthesize SQL")
    void testConsumeDebeziumCustomerEvent() {
        String debeziumPayload = """
                {
                  "payload": {
                    "op": "c",
                    "source": { "table": "customers" },
                    "after": { "id": 42, "first_name": "Kavya", "email": "kavya@example.com" }
                  }
                }
                """;

        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 10L, "42", debeziumPayload
        );
        consumer.consumeCustomerEvent(record);

        assertEquals(1L, consumer.getTotalConsumedEvents());
        List<Map<String, Object>> events = consumer.getRecentEvents();
        assertEquals(1, events.size());
        assertEquals("c", events.get(0).get("op"));
        assertEquals("customers", events.get(0).get("table"));
        assertEquals(
                "INSERT INTO customers (id, first_name, email) VALUES (42, 'Kavya', 'kavya@example.com');",
                events.get(0).get("generatedSql")
        );
    }

    @Test
    @DisplayName("Ignore null or blank tombstone records safely")
    void testIgnoreTombstoneRecord() {
        consumer.consumeCustomerEvent(new ConsumerRecord<>(CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 1L, "1", null));
        consumer.consumeCustomerEvent(new ConsumerRecord<>(CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 2L, "2", "   "));
        consumer.consumeCustomerEvent(null);

        assertEquals(0L, consumer.getTotalConsumedEvents());
        assertTrue(consumer.getRecentEvents().isEmpty());
    }
}

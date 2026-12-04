package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.service.CdcEventDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CdcEventDeserializerTest {

    private final CdcEventDeserializer deserializer = new CdcEventDeserializer();

    @Test
    @DisplayName("Extract after payload fields from Debezium envelope INSERT event")
    void testDeserializeCreateEventWithEnvelope() {
        String json = """
                {
                  "payload": {
                    "before": null,
                    "after": {
                      "id": 105,
                      "first_name": "Rohan",
                      "last_name": "Reddy",
                      "email": "rohan.reddy@example.com"
                    },
                    "source": { "table": "customers" },
                    "op": "c",
                    "ts_ms": 1733220000000
                  }
                }
                """;

        Optional<CdcRowEvent> result = deserializer.deserialize(json, "mockserver.sample_shop.customers", 0, 12L, 0L);
        assertTrue(result.isPresent());
        CdcRowEvent event = result.get();
        assertTrue(event.isCreateOrSnapshot());
        assertEquals("customers", event.getTable());
        assertEquals(1733220000000L, event.getTimestampMs());
        assertTrue(event.getBeforeFields().isEmpty());
        assertEquals(4, event.getAfterFields().size());
        assertEquals("Rohan", event.getAfterFields().get("first_name"));
        assertEquals("rohan.reddy@example.com", event.getAfterFields().get("email"));
    }

    @Test
    @DisplayName("Extract both before and after fields from UPDATE event without payload wrapper")
    void testDeserializeUnwrappedUpdateEvent() {
        String json = """
                {
                  "before": { "id": 1, "email": "old@example.com" },
                  "after": { "id": 1, "email": "new@example.com" },
                  "op": "u"
                }
                """;

        Optional<CdcRowEvent> result = deserializer.deserialize(json, "mockserver.sample_shop.customers", 0, 15L, 1733220005000L);
        assertTrue(result.isPresent());
        CdcRowEvent event = result.get();
        assertTrue(event.isUpdate());
        assertEquals("customers", event.getTable());
        assertEquals("old@example.com", event.getBeforeFields().get("email"));
        assertEquals("new@example.com", event.getAfterFields().get("email"));
    }

    @Test
    @DisplayName("Handle DELETE event where after is null and return empty for malformed JSON")
    void testDeserializeDeleteAndMalformed() {
        String deleteJson = """
                {
                  "payload": {
                    "before": { "id": 9, "first_name": "Aditya" },
                    "after": null,
                    "source": { "table": "customers" },
                    "op": "d"
                  }
                }
                """;

        Optional<CdcRowEvent> deleted = deserializer.deserialize(deleteJson);
        assertTrue(deleted.isPresent());
        assertTrue(deleted.get().isDelete());
        assertEquals(9, deleted.get().getBeforeFields().get("id"));
        assertTrue(deleted.get().getAfterFields().isEmpty());

        assertTrue(deserializer.deserialize("{bad-json").isEmpty());
        assertTrue(deserializer.deserialize("  ").isEmpty());
    }
}
